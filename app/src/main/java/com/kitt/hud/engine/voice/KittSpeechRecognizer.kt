package com.kitt.hud.engine.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.kitt.hud.data.model.CockpitDestination
import java.util.Locale

sealed interface VoiceCommandAction {
    data class Navigate(val destination: CockpitDestination) : VoiceCommandAction
    data object ToggleGaugeMode : VoiceCommandAction
    data object SetMph : VoiceCommandAction
    data object SetKmh : VoiceCommandAction
    data object MuteVoice : VoiceCommandAction
    data object UnmuteVoice : VoiceCommandAction
    data object ToggleRecording : VoiceCommandAction
    data object RequestStatusReport : VoiceCommandAction
    data object ConnectObd : VoiceCommandAction
    data class Unknown(val rawText: String) : VoiceCommandAction
}

object VoiceCommandParser {
    fun parse(spoken: String): VoiceCommandAction {
        val text = spoken.trim().lowercase(Locale.US)
        return when {
            text.contains("drive") || text.contains("dashboard") || text.contains("home") ->
                VoiceCommandAction.Navigate(CockpitDestination.DRIVE)
            text.contains("vision") || text.contains("lane") || text.contains("camera") || text.contains("ar") ||
                text.contains("navigation") || text.contains("route") || text.contains("map") || text.contains("nav") ->
                VoiceCommandAction.Navigate(CockpitDestination.AR_NAVIGATION)
            text.contains("obd") || text.contains("scanner") || text.contains("link") ->
                if (text.contains("connect")) VoiceCommandAction.ConnectObd
                else VoiceCommandAction.Navigate(CockpitDestination.LINK)
            text.contains("economy") || text.contains("fuel") || text.contains("gas") ->
                VoiceCommandAction.Navigate(CockpitDestination.ECONOMY)
            text.contains("record") || text.contains("dashcam") ->
                VoiceCommandAction.ToggleRecording
            text.contains("memory") || text.contains("journey") || text.contains("history") ->
                VoiceCommandAction.Navigate(CockpitDestination.MEMORY)
            text.contains("watch") || text.contains("health") || text.contains("diagnostic") ->
                VoiceCommandAction.Navigate(CockpitDestination.WATCH)
            text.contains("setting") || text.contains("config") ->
                VoiceCommandAction.Navigate(CockpitDestination.SETTINGS)
            text.contains("analogue") || text.contains("analog") || text.contains("digital") || text.contains("gauge") ->
                VoiceCommandAction.ToggleGaugeMode
            text.contains("kilometer") || text.contains("kmh") || text.contains("metric") ->
                VoiceCommandAction.SetKmh
            text.contains("mile") || text.contains("mph") ->
                VoiceCommandAction.SetMph
            text.contains("unmute") || text.contains("voice on") ->
                VoiceCommandAction.UnmuteVoice
            text.contains("mute") || text.contains("silence") || text.contains("quiet") ->
                VoiceCommandAction.MuteVoice
            text.contains("status") || text.contains("report") || text.contains("check") ->
                VoiceCommandAction.RequestStatusReport
            else -> VoiceCommandAction.Unknown(spoken)
        }
    }
}

class KittSpeechRecognizer(
    private val context: Context,
    private val onListeningChanged: (Boolean, Float, String?) -> Unit,
    private val onCommandRecognized: (VoiceCommandAction, String) -> Unit
) {
    private var recognizer: SpeechRecognizer? = null

    fun isAvailable(): Boolean = SpeechRecognizer.isRecognitionAvailable(context)

    fun startListening() {
        if (!isAvailable()) {
            onListeningChanged(false, 0f, "Speech recognition unavailable on device")
            return
        }
        stopListening()
        val sr = SpeechRecognizer.createSpeechRecognizer(context)
        recognizer = sr
        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                onListeningChanged(true, 0.25f, "Listening...")
            }

            override fun onBeginningOfSpeech() {
                onListeningChanged(true, 0.55f, null)
            }

            override fun onRmsChanged(rmsdB: Float) {
                val norm = ((rmsdB + 2f) / 12f).coerceIn(0.15f, 1.0f)
                onListeningChanged(true, norm, null)
            }

            override fun onBufferReceived(buffer: ByteArray?) = Unit

            override fun onEndOfSpeech() {
                onListeningChanged(false, 0f, null)
            }

            override fun onError(error: Int) {
                onListeningChanged(false, 0f, "Voice standby (code $error)")
            }

            override fun onResults(results: Bundle?) {
                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val best = matches?.firstOrNull().orEmpty()
                onListeningChanged(false, 0f, best)
                if (best.isNotBlank()) {
                    onCommandRecognized(VoiceCommandParser.parse(best), best)
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val partial = partialResults
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                if (!partial.isNullOrBlank()) {
                    onListeningChanged(true, 0.7f, partial)
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.US)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
        }
        sr.startListening(intent)
    }

    fun stopListening() {
        runCatching {
            recognizer?.stopListening()
            recognizer?.destroy()
        }
        recognizer = null
        onListeningChanged(false, 0f, null)
    }
}
