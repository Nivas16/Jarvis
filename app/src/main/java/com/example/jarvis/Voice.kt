package com.example.jarvis

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener

/** Reads replies aloud. [onFinished] runs on the main thread when speech ends or fails. */
class Voice(context: Context, private val onFinished: () -> Unit) {

    private val main = Handler(Looper.getMainLooper())
    private var ready = false
    private val tts = TextToSpeech(context) { status -> ready = status == TextToSpeech.SUCCESS }

    init {
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit
            override fun onDone(utteranceId: String?) { main.post(onFinished) }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) { main.post(onFinished) }
        })
    }

    fun say(text: String) {
        val spoken = text.take(TextToSpeech.getMaxSpeechInputLength() - 1)
        val queued = ready &&
            tts.speak(spoken, TextToSpeech.QUEUE_FLUSH, null, "reply") == TextToSpeech.SUCCESS
        if (!queued) main.post(onFinished)
    }

    fun stop() { tts.stop() }

    fun release() { tts.shutdown() }
}
