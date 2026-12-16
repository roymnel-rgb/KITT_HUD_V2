package com.kitt.hud.engine.ar

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.os.SystemClock
import android.view.Surface
import java.io.File
import java.nio.ByteBuffer

/** Pure maths for the recorded size, kept JVM-testable. */
object ArRecordSize {
    /** Scales the on-screen view size so the long edge is at most [maxLong]; both sides even. */
    fun fit(viewW: Int, viewH: Int, maxLong: Int = 1920): Pair<Int, Int> {
        val w0 = viewW.coerceAtLeast(2)
        val h0 = viewH.coerceAtLeast(2)
        val scale = minOf(1.0, maxLong.toDouble() / maxOf(w0, h0))
        fun even(v: Double) = (v.toInt() and 1.inv()).coerceAtLeast(2)
        return even(w0 * scale) to even(h0 * scale)
    }

    fun bitrate(w: Int, h: Int): Int = (w.toLong() * h * 4).coerceIn(4_000_000L, 12_000_000L).toInt()
}

/**
 * Thread-safe handle the UI uses to ask the AR renderer for a recording. The renderer polls it
 * every frame (on its GL thread) so no cross-thread GL calls are ever needed.
 */
class ArVideoRecorderController {
    class Request(val file: File, val withAudio: Boolean)

    @Volatile internal var pending: Request? = null
    @Volatile internal var stopRequested = false
    @Volatile var isRecording = false
        internal set
    /** Last failure text (null when the last segment saved fine). */
    @Volatile var lastError: String? = null
        internal set
    @Volatile var segmentsSaved = 0
        internal set

    fun start(file: File, withAudio: Boolean) {
        lastError = null
        stopRequested = false
        pending = Request(file, withAudio)
    }

    fun stop() {
        pending = null
        stopRequested = true
    }
}

/** Collects encoded samples from the video and audio encoders into one MP4. */
internal class MuxSink(file: File, private var expectAudio: Boolean) {
    private val muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    private var vTrack = -1
    private var aTrack = -1
    private var started = false
    private var released = false
    private class Queued(val video: Boolean, val data: ByteArray, val info: MediaCodec.BufferInfo)
    private val queue = ArrayList<Queued>()
    @Volatile var videoSamples = 0
        private set

    @Synchronized fun addFormat(video: Boolean, fmt: MediaFormat) {
        if (video) vTrack = muxer.addTrack(fmt) else aTrack = muxer.addTrack(fmt)
        maybeStart()
    }

    @Synchronized fun dropAudio() {
        expectAudio = false
        maybeStart()
    }

    private fun maybeStart() {
        if (started || vTrack < 0 || (expectAudio && aTrack < 0)) return
        muxer.start()
        started = true
        queue.forEach { q -> muxer.writeSampleData(if (q.video) vTrack else aTrack, ByteBuffer.wrap(q.data), q.info) }
        queue.clear()
    }

    @Synchronized fun write(video: Boolean, buf: ByteBuffer, info: MediaCodec.BufferInfo) {
        if (released || info.size <= 0 || (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) return
        if (!video && aTrack < 0 && !expectAudio) return
        buf.position(info.offset)
        buf.limit(info.offset + info.size)
        if (video) videoSamples++
        if (started) {
            muxer.writeSampleData(if (video) vTrack else aTrack, buf, info)
        } else {
            val copy = ByteArray(info.size)
            buf.get(copy)
            val i = MediaCodec.BufferInfo().apply { set(0, info.size, info.presentationTimeUs, info.flags) }
            queue.add(Queued(video, copy, i))
        }
    }

    @Synchronized fun finish() {
        if (released) return
        released = true
        runCatching { if (started) muxer.stop() }
        runCatching { muxer.release() }
    }
}

/**
 * One MP4 segment recorded from ARCore's own camera frames. Everything touching EGL runs on the
 * renderer's GL thread, except [finish] which only needs the display handle.
 */
internal class ArEncoder(
    private val file: File,
    withAudio: Boolean,
    viewW: Int,
    viewH: Int
) {
    private val size = ArRecordSize.fit(viewW, viewH)
    val width get() = size.first
    val height get() = size.second

    private val baseNs = SystemClock.elapsedRealtimeNanos()
    private val codec: MediaCodec
    private val inputSurface: Surface
    private val bufferInfo = MediaCodec.BufferInfo()
    private val sink: MuxSink

    private val display: EGLDisplay = EGL14.eglGetCurrentDisplay()
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var lastFrameTs = 0L
    private var finished = false

    private var audioThread: Thread? = null
    @Volatile private var audioStop = false

    init {
        val fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, ArRecordSize.bitrate(width, height))
            setInteger(MediaFormat.KEY_FRAME_RATE, 30)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        try {
            codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            inputSurface = codec.createInputSurface()
            codec.start()
        } catch (e: Exception) {
            runCatching { codec.release() }
            throw e
        }
        val audio = if (withAudio) openAudio() else null
        sink = try {
            MuxSink(file, expectAudio = audio != null)
        } catch (e: Exception) {
            runCatching { codec.stop() }; runCatching { codec.release() }
            audio?.first?.let { runCatching { it.release() } }
            audio?.second?.let { runCatching { it.release() } }
            throw e
        }
        try {
            createEglSurface()
        } catch (e: Exception) {
            runCatching { codec.stop() }; runCatching { codec.release() }
            sink.finish()
            audio?.first?.let { runCatching { it.release() } }
            audio?.second?.let { runCatching { it.release() } }
            throw e
        }
        if (audio != null) startAudio(audio.first, audio.second)
    }

    private fun createEglSurface() {
        val ctx: EGLContext = EGL14.eglGetCurrentContext()
        val cfgId = IntArray(1)
        EGL14.eglQueryContext(display, ctx, EGL14.EGL_CONFIG_ID, cfgId, 0)
        val attribs = intArrayOf(EGL14.EGL_NONE)
        fun tryConfig(cfg: EGLConfig?): EGLSurface? {
            cfg ?: return null
            val s = EGL14.eglCreateWindowSurface(display, cfg, inputSurface, attribs, 0)
            return if (s != null && s != EGL14.EGL_NO_SURFACE) s else null
        }
        val configs = arrayOfNulls<EGLConfig>(1)
        val n = IntArray(1)
        // 1) the same config as the screen context, which is always context-compatible.
        var surf: EGLSurface? = null
        if (EGL14.eglChooseConfig(display, intArrayOf(EGL14.EGL_CONFIG_ID, cfgId[0], EGL14.EGL_NONE), 0, configs, 0, 1, n, 0) && n[0] > 0) {
            surf = tryConfig(configs[0])
        }
        // 2) a recordable RGBA8888 ES2 config.
        if (surf == null) {
            val want = intArrayOf(
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL_RECORDABLE_ANDROID, 1, EGL14.EGL_NONE
            )
            if (EGL14.eglChooseConfig(display, want, 0, configs, 0, 1, n, 0) && n[0] > 0) surf = tryConfig(configs[0])
        }
        eglSurface = surf ?: throw IllegalStateException("no EGL surface for the encoder")
    }

    private fun openAudio(): Pair<AudioRecord, MediaCodec>? {
        var rec: AudioRecord? = null
        var enc: MediaCodec? = null
        return try {
            val rate = 44100
            val minBuf = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            if (minBuf <= 0) return null
            rec = AudioRecord(MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf * 2, 16384))
            if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); return null }
            val af = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, 1).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, 96_000)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
            }
            enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            enc.configure(af, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            enc.start()
            rec to enc
        } catch (e: Exception) {
            runCatching { rec?.release() }
            runCatching { enc?.release() }
            null
        }
    }

    private fun startAudio(rec: AudioRecord, enc: MediaCodec) {
        audioThread = Thread({
            val info = MediaCodec.BufferInfo()
            val pcm = ByteArray(4096)
            var eosSent = false
            try {
                rec.startRecording()
                fun drain(): Boolean {
                    while (true) {
                        val idx = enc.dequeueOutputBuffer(info, 0)
                        when {
                            idx == MediaCodec.INFO_TRY_AGAIN_LATER -> return false
                            idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> sink.addFormat(false, enc.outputFormat)
                            idx >= 0 -> {
                                val b = enc.getOutputBuffer(idx)
                                if (b != null) sink.write(false, b, info)
                                enc.releaseOutputBuffer(idx, false)
                                if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return true
                            }
                        }
                    }
                }
                var done = false
                while (!done) {
                    if (!audioStop) {
                        val n = rec.read(pcm, 0, pcm.size)
                        if (n > 0) {
                            val nowNs = SystemClock.elapsedRealtimeNanos()
                            val durNs = n / 2L * 1_000_000_000L / 44100L
                            val ptsUs = ((nowNs - durNs - baseNs) / 1000L).coerceAtLeast(0L)
                            val i = enc.dequeueInputBuffer(10_000)
                            if (i >= 0) {
                                val ib = enc.getInputBuffer(i)!!
                                ib.clear(); ib.put(pcm, 0, n)
                                enc.queueInputBuffer(i, 0, n, ptsUs, 0)
                            }
                        }
                    } else if (!eosSent) {
                        val i = enc.dequeueInputBuffer(50_000)
                        if (i >= 0) {
                            val ptsUs = ((SystemClock.elapsedRealtimeNanos() - baseNs) / 1000L).coerceAtLeast(0L)
                            enc.queueInputBuffer(i, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            eosSent = true
                        }
                    }
                    done = drain() && eosSent
                    if (audioStop && !eosSent) Thread.sleep(5)
                }
            } catch (e: Exception) {
                sink.dropAudio()
            } finally {
                runCatching { rec.stop() }; runCatching { rec.release() }
                runCatching { enc.stop() }; runCatching { enc.release() }
            }
        }, "ar-rec-audio").also { it.start() }
    }

    /** GL thread only. [draw] renders the camera quad into whatever surface is current. */
    fun drawFrame(frameTimestamp: Long, draw: () -> Unit) {
        if (finished || frameTimestamp == 0L || frameTimestamp == lastFrameTs) return
        lastFrameTs = frameTimestamp
        val prevDisplay = display
        val prevDraw = EGL14.eglGetCurrentSurface(EGL14.EGL_DRAW)
        val prevRead = EGL14.eglGetCurrentSurface(EGL14.EGL_READ)
        val ctx = EGL14.eglGetCurrentContext()
        if (!EGL14.eglMakeCurrent(prevDisplay, eglSurface, eglSurface, ctx)) return
        try {
            android.opengl.GLES20.glViewport(0, 0, width, height)
            draw()
            EGLExt.eglPresentationTimeANDROID(display, eglSurface, SystemClock.elapsedRealtimeNanos() - baseNs)
            EGL14.eglSwapBuffers(display, eglSurface)
        } finally {
            EGL14.eglMakeCurrent(prevDisplay, prevDraw, prevRead, ctx)
        }
        drainVideo(false)
    }

    private fun drainVideo(untilEos: Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 3000
        while (true) {
            val idx = codec.dequeueOutputBuffer(bufferInfo, if (untilEos) 20_000 else 0)
            when {
                idx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!untilEos || SystemClock.elapsedRealtime() > deadline) return
                }
                idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> sink.addFormat(true, codec.outputFormat)
                idx >= 0 -> {
                    val b = codec.getOutputBuffer(idx)
                    if (b != null) sink.write(true, b, bufferInfo)
                    codec.releaseOutputBuffer(idx, false)
                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return
                }
            }
        }
    }

    /** Safe from any thread once the GL thread has stopped drawing. Returns an error text or null. */
    @Synchronized fun finish(): String? {
        if (finished) return null
        finished = true
        var error: String? = null
        audioStop = true
        try {
            codec.signalEndOfInputStream()
            drainVideo(true)
        } catch (e: Exception) {
            error = "encoder: ${e.javaClass.simpleName} ${e.message ?: ""}".trim()
        }
        audioThread?.let { runCatching { it.join(2500) } }
        runCatching { codec.stop() }
        runCatching { codec.release() }
        runCatching { inputSurface.release() }
        if (eglSurface != EGL14.EGL_NO_SURFACE) runCatching { EGL14.eglDestroySurface(display, eglSurface) }
        val frames = sink.videoSamples
        sink.finish()
        if (frames == 0) {
            runCatching { file.delete() }
            return error ?: "no video frames recorded"
        }
        return error
    }

    companion object {
        private const val EGL_RECORDABLE_ANDROID = 0x3142
    }
}
