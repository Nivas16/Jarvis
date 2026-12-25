package com.example.jarvis

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import org.vosk.android.StorageService
import java.io.IOException

/**
 * Listens in the background for "Hey Jarvis" using the offline Vosk engine. Vosk records its
 * own audio, so unlike the phone's built-in recognizer it keeps working while you are in
 * another app. It runs as a foreground service with a permanent notification, which Android
 * requires for using the microphone in the background.
 *
 * The app pauses this service while it is on screen, so only one thing uses the mic at a time.
 */
class WakeService : Service(), RecognitionListener {

    private var model: Model? = null
    private var speech: SpeechService? = null
    private var paused = false

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        startForeground(NOTE_ID, notification("Starting…"))
        // Copy the bundled model out of the APK on first run, then begin listening.
        StorageService.unpack(
            this, MODEL_ASSET, MODEL_DIR,
            { ready: Model -> model = ready; if (!paused) startListening() },
            { error: IOException -> updateNotification("Wake word model missing (${error.message})") }
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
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
        if (paused || speech != null) return
        val ready = model ?: return
        // A tiny grammar of just the wake phrases makes detection fast and accurate.
        val recognizer = Recognizer(ready, SAMPLE_RATE, GRAMMAR)
        speech = SpeechService(recognizer, SAMPLE_RATE).also { it.startListening(this) }
        updateNotification("Say \"Hey Jarvis\"")
    }

    private fun stopListening() {
        speech?.stop()
        speech = null
    }

    /** Opens the app and starts a conversation when the wake word is heard. */
    private fun wokeUp(text: String) {
        if (TRIGGERS.none { it in text.lowercase() }) return
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                )
                .putExtra(MainActivity.EXTRA_WAKE, true)
        )
    }

    override fun onPartialResult(hypothesis: String?) {
        wokeUp(JSONObject(hypothesis ?: "{}").optString("partial"))
    }

    override fun onResult(hypothesis: String?) {
        wokeUp(JSONObject(hypothesis ?: "{}").optString("text"))
    }

    override fun onFinalResult(hypothesis: String?) = Unit
    override fun onError(exception: Exception?) = Unit
    override fun onTimeout() = Unit

    private fun createChannel() {
        val channel = NotificationChannel(CHANNEL, "Listening for Hey Jarvis", NotificationManager.IMPORTANCE_LOW)
        channel.setShowBadge(false)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun notification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL)
            .setContentTitle("Jarvis")
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_jarvis)
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(text: String) {
        getSystemService(NotificationManager::class.java).notify(NOTE_ID, notification(text))
    }

    override fun onDestroy() {
        speech?.stop()
        speech?.shutdown()
        model?.close()
        super.onDestroy()
    }

    companion object {
        const val ACTION_PAUSE = "pause"
        const val ACTION_RESUME = "resume"
        private const val SAMPLE_RATE = 16000f
        private const val MODEL_ASSET = "model-en-us"
        private const val MODEL_DIR = "model"
        private const val CHANNEL = "jarvis_wake"
        private const val NOTE_ID = 1
        private const val GRAMMAR = "[\"hey jarvis\", \"jarvis\", \"ok jarvis\", \"[unk]\"]"
        private val TRIGGERS = listOf("jarvis")
    }
}
