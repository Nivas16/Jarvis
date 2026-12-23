package com.example.jarvis

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * Listens in the background for "Hey Jarvis". On hearing it, opens the app and starts a
 * conversation. It runs as a foreground service with a permanent notification, which Android
 * requires for using the microphone in the background.
 *
 * The wake word is matched from the phone's own speech recognition. It is simple and uses
 * battery; a tougher offline wake word (openWakeWord) could replace this later.
 */
class WakeService : Service() {

    private val main = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var listening = false
    private var paused = false

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        startForeground(NOTE_ID, notification())
        if (SpeechRecognizer.isRecognitionAvailable(this)) {
            recognizer = SpeechRecognizer.createSpeechRecognizer(this)
                .also { it.setRecognitionListener(listener) }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // The app pauses us while it is on screen, so only one recognizer uses the mic at a time.
        if (intent?.action == ACTION_PAUSE) {
            paused = true
            stopListening()
        } else {
            paused = false
            startListening()
        }
        return START_STICKY
    }

    private fun startListening() {
        if (paused || listening || recognizer == null) return
        listening = true
        recognizer!!.startListening(
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        )
    }

    private fun stopListening() {
        listening = false
        recognizer?.cancel()
    }

    private fun relistenSoon() {
        listening = false
        if (!paused) main.postDelayed({ startListening() }, RESTART_MS)
    }

    /** Returns true and opens the app if the wake word was heard. */
    private fun heard(bundle: Bundle?): Boolean {
        val said = bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            ?.joinToString(" ")?.lowercase().orEmpty()
        if (TRIGGERS.none { it in said }) return false
        stopListening()
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                )
                .putExtra(MainActivity.EXTRA_WAKE, true)
        )
        return true
    }

    private val listener = object : RecognitionListener {
        override fun onPartialResults(partialResults: Bundle?) { heard(partialResults) }
        override fun onResults(results: Bundle?) { if (!heard(results)) relistenSoon() }
        override fun onError(error: Int) { relistenSoon() }
        override fun onReadyForSpeech(params: Bundle?) = Unit
        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    private fun createChannel() {
        val channel = NotificationChannel(CHANNEL, "Listening for Hey Jarvis", NotificationManager.IMPORTANCE_LOW)
        channel.setShowBadge(false)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun notification(): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL)
            .setContentTitle("Jarvis is listening")
            .setContentText("Say \"Hey Jarvis\". Tap to open.")
            .setSmallIcon(R.drawable.ic_jarvis)
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        recognizer?.destroy()
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    companion object {
        const val ACTION_PAUSE = "pause"
        const val ACTION_RESUME = "resume"
        private const val CHANNEL = "jarvis_wake"
        private const val NOTE_ID = 1
        private const val RESTART_MS = 500L
        private val TRIGGERS = listOf("hey jarvis", "jarvis", "ok jarvis", "jarvish", "hey jarvish")
    }
}
