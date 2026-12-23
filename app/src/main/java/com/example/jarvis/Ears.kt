package com.example.jarvis

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.util.Locale

/** Turns speech into text. Use from the main thread only. */
class Ears(
    context: Context,
    private val onHeard: (String) -> Unit,
    private val onFailed: (message: String, fatal: Boolean) -> Unit,
) : RecognitionListener {

    private val recognizer: SpeechRecognizer? =
        if (SpeechRecognizer.isRecognitionAvailable(context)) {
            SpeechRecognizer.createSpeechRecognizer(context).also { it.setRecognitionListener(this) }
        } else {
            null
        }

    /** Returns false if this phone has no speech recognition service. */
    fun start(): Boolean {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            // For another language use, for example, "hi-IN" here.
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
        recognizer?.startListening(intent)
        return recognizer != null
    }

    /** Stop listening and process what was said so far. */
    fun finish() { recognizer?.stopListening() }

    fun cancel() { recognizer?.cancel() }

    fun release() { recognizer?.destroy() }

    override fun onResults(results: Bundle?) {
        val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            ?.firstOrNull().orEmpty()
        if (text.isBlank()) onFailed("I didn't catch that.", false) else onHeard(text)
    }

    override fun onError(error: Int) {
        // Silence and a busy recognizer are normal in a hands-free chat; keep listening.
        val fatal = when (error) {
            SpeechRecognizer.ERROR_NO_MATCH,
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> false
            else -> true
        }
        val message = when (error) {
            SpeechRecognizer.ERROR_NO_MATCH,
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "I didn't catch that."
            SpeechRecognizer.ERROR_NETWORK,
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Speech recognition needs an internet connection."
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is missing."
            else -> "Speech recognition failed (code $error)."
        }
        onFailed(message, fatal)
    }

    override fun onReadyForSpeech(params: Bundle?) = Unit
    override fun onBeginningOfSpeech() = Unit
    override fun onRmsChanged(rmsdB: Float) = Unit
    override fun onBufferReceived(buffer: ByteArray?) = Unit
    override fun onEndOfSpeech() = Unit
    override fun onPartialResults(partialResults: Bundle?) = Unit
    override fun onEvent(eventType: Int, params: Bundle?) = Unit
}
