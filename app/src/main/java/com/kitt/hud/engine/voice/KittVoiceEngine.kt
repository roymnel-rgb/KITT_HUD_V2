package com.kitt.hud.engine.voice

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.kitt.hud.data.model.CockpitSettings
import com.kitt.hud.data.model.VoiceState
import com.kitt.hud.data.model.VoiceVerbosity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.sin

class KittVoiceEngine(context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var textToSpeech: TextToSpeech? = null
    private var modulatorJob: Job? = null
    private val lastAnnouncementMap = ConcurrentHashMap<String, Long>()

    private val _voiceState = MutableStateFlow(VoiceState())
    val voiceState: StateFlow<VoiceState> = _voiceState.asStateFlow()

    init {
        textToSpeech = TextToSpeech(context.applicationContext) { initCode ->
            if (initCode == TextToSpeech.SUCCESS) {
                textToSpeech?.language = Locale.US
                textToSpeech?.setPitch(0.88f)
                textToSpeech?.setSpeechRate(0.95f)
                textToSpeech?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        beginModulatorAnimation()
                    }

                    override fun onDone(utteranceId: String?) {
                        endModulatorAnimation()
                    }

                    @Deprecated("Deprecated in Android API")
                    override fun onError(utteranceId: String?) {
                        endModulatorAnimation()
                    }

                    override fun onError(utteranceId: String?, errorCode: Int) {
                        endModulatorAnimation()
                    }
                })
                _voiceState.update { it.copy(isTtsReady = true) }
            }
        }
    }

    fun speakAnnouncement(
        eventKey: String,
        spokenText: String,
        settings: CockpitSettings,
        critical: Boolean = false,
        ignoreCooldown: Boolean = false
    ) {
        if (settings.voiceMuted) return
        if (settings.voiceVerbosity == VoiceVerbosity.CRITICAL_ONLY && !critical && !ignoreCooldown) {
            return
        }

        val currentMs = System.currentTimeMillis()
        val minIntervalMs = settings.announcementCooldownSec * 1000L
        val previousMs = lastAnnouncementMap[eventKey] ?: 0L
        if (!ignoreCooldown && (currentMs - previousMs) < minIntervalMs) {
            return
        }
        lastAnnouncementMap[eventKey] = currentMs

        _voiceState.update { it.copy(lastAnnouncement = spokenText) }

        val engine = textToSpeech ?: return
        if (!_voiceState.value.isTtsReady) return

        val audioParams = Bundle().apply {
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, settings.voiceVolume.coerceIn(0f, 1f))
        }
        engine.speak(spokenText, TextToSpeech.QUEUE_ADD, audioParams, UUID.randomUUID().toString())
    }

    fun updateListeningStatus(active: Boolean, rmsLevel: Float = 0f, transcript: String? = null) {
        _voiceState.update { prev ->
            prev.copy(
                isListening = active,
                amplitude = when {
                    active -> rmsLevel.coerceIn(0f, 1f)
                    prev.isSpeaking -> prev.amplitude
                    else -> 0f
                },
                lastCommandTranscript = transcript ?: prev.lastCommandTranscript
            )
        }
    }

    private fun beginModulatorAnimation() {
        modulatorJob?.cancel()
        _voiceState.update { it.copy(isSpeaking = true, amplitude = 0.6f) }
        modulatorJob = scope.launch {
            var angle = 0.0
            while (isActive) {
                val level = (0.54 + 0.30 * sin(angle) + 0.16 * sin(angle * 2.6 + 0.7)).toFloat()
                _voiceState.update { it.copy(isSpeaking = true, amplitude = level.coerceIn(0.16f, 1.0f)) }
                angle += 0.52
                delay(55L)
            }
        }
    }

    private fun endModulatorAnimation() {
        modulatorJob?.cancel()
        modulatorJob = null
        _voiceState.update { it.copy(isSpeaking = false, amplitude = 0f) }
    }

    fun release() {
        endModulatorAnimation()
        runCatching {
            textToSpeech?.stop()
            textToSpeech?.shutdown()
        }
        textToSpeech = null
    }
}
