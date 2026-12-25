package com.example.jarvis

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.ScrollView
import android.widget.TextView
import java.io.IOException
import java.util.concurrent.Executors

class MainActivity : Activity() {

    private enum class State(val label: Int) {
        IDLE(R.string.tap_to_talk),
        LISTENING(R.string.listening),
        THINKING(R.string.thinking),
        SPEAKING(R.string.speaking),
    }

    private lateinit var transcript: TextView
    private lateinit var scroll: ScrollView
    private lateinit var input: EditText
    private lateinit var sendButton: Button
    private lateinit var talkButton: Button
    private lateinit var wakeButton: Button

    private lateinit var ears: Ears
    private lateinit var voice: Voice
    private val phone = Phone(this)
    private val hands = Hands(this, phone)
    private val brain = Brain(Hands.ACTIONS, hands::act)
    private val background = Executors.newSingleThreadExecutor()
    private var state = State.IDLE
    private var conversation = false   // hands-free: keep listening between turns
    private var silences = 0

    private val prefs by lazy { getSharedPreferences("jarvis", Context.MODE_PRIVATE) }
    private val apiKey get() = prefs.getString("api_key", "").orEmpty()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        transcript = findViewById(R.id.transcript)
        scroll = findViewById(R.id.scroll)
        input = findViewById(R.id.input)
        sendButton = findViewById(R.id.sendButton)
        talkButton = findViewById(R.id.talkButton)
        wakeButton = findViewById(R.id.wakeButton)

        ears = Ears(this, onHeard = ::ask, onFailed = ::onHearingFailed)
        voice = Voice(this, onFinished = ::onSpoken)

        talkButton.setOnClickListener { onTalkTapped() }
        sendButton.setOnClickListener { sendTyped() }
        input.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_SEND) sendTyped()
            action == EditorInfo.IME_ACTION_SEND
        }
        findViewById<View>(R.id.keyButton).setOnClickListener { askForKey() }
        wakeButton.setOnClickListener { toggleWake() }
        updateWakeButton()
        handleWake(intent)

        if (apiKey.isEmpty()) askForKey()
    }

    private fun onSpoken() {
        if (state != State.SPEAKING) return
        setState(State.IDLE)
        // Keep going hands-free, or listen for a yes/no after "Shall I call...?".
        if (conversation || phone.waiting != null) listenSoon()
    }

    /** The big button starts a hands-free conversation, and stops it. */
    private fun onTalkTapped() {
        if (conversation) return stopConversation()
        startConversation()
    }

    private fun startConversation() {
        if (conversation) return
        conversation = true
        silences = 0
        startListening()
    }

    // ---- "Hey Jarvis" background listening ----

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleWake(intent)
    }

    /** The wake service launched us: start a conversation at once. */
    private fun handleWake(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_WAKE, false) == true) {
            intent.removeExtra(EXTRA_WAKE)
            startConversation()
        }
    }

    private fun wakeEnabled() = prefs.getBoolean("wake_on", false)

    private fun updateWakeButton() {
        wakeButton.setText(if (wakeEnabled()) R.string.wake_on else R.string.wake_off)
    }

    private fun toggleWake() {
        if (wakeEnabled()) {
            setWake(false)
            stopService(Intent(this, WakeService::class.java))
            return
        }
        val needed = buildList {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
                add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED
            ) add("android.permission.POST_NOTIFICATIONS")
        }
        if (needed.isNotEmpty()) return requestPermissions(needed.toTypedArray(), WAKE_REQUEST)
        enableWake()
    }

    private fun enableWake() {
        setWake(true)
        startForegroundService(Intent(this, WakeService::class.java))
        // The app is on screen now, so hold the background mic until we leave (onStop resumes it).
        tellWakeService(WakeService.ACTION_PAUSE)
        // Needed so Jarvis can pop up over whatever app you are in when it hears you.
        if (!Settings.canDrawOverlays(this)) askForOverlay()
    }

    private fun setWake(on: Boolean) {
        prefs.edit().putBoolean("wake_on", on).apply()
        updateWakeButton()
    }

    private fun askForOverlay() {
        AlertDialog.Builder(this)
            .setTitle("One more permission")
            .setMessage("To answer you while you are in another app, Jarvis needs \"Display over other apps\". Open that setting now?")
            .setPositiveButton("Open") { _, _ ->
                startActivity(
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
                )
            }
            .setNegativeButton("Later", null)
            .show()
    }

    private fun tellWakeService(action: String) {
        if (!wakeEnabled()) return
        try {
            startService(Intent(this, WakeService::class.java).setAction(action))
        } catch (e: IllegalStateException) {
            // The service may not be running yet; ignore.
        }
    }

    private fun stopConversation() {
        conversation = false
        ears.cancel()
        voice.stop()
        phone.waiting = null
        setState(State.IDLE)
    }

    /** Listen again after a short pause, so the mic is free and the voice has stopped. */
    private fun listenSoon() {
        talkButton.postDelayed({
            if (conversation && !isDestroyed && state == State.IDLE) startListening()
        }, LISTEN_DELAY_MS)
    }

    /** A silence or a recognizer error. In a conversation, short silences don't end it. */
    private fun onHearingFailed(message: String, fatal: Boolean) {
        if (conversation && !fatal) {
            silences++
            if (silences >= MAX_SILENCES) {
                show("Jarvis", "I'll stop listening. Tap the button when you need me.")
                return stopConversation()
            }
            setState(State.IDLE)
            return listenSoon()
        }
        if (conversation) conversation = false
        show("Jarvis", message)
        setState(State.IDLE)
    }

    private fun startListening() {
        if (state == State.LISTENING) return
        if (apiKey.isEmpty()) { conversation = false; return askForKey() }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), MIC_REQUEST)
            return
        }
        if (ears.start()) {
            setState(State.LISTENING)
        } else {
            conversation = false
            show("Jarvis", "This phone has no speech recognition service. You can still type to me.")
            setState(State.IDLE)
        }
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        if (code == WAKE_REQUEST) {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                enableWake()
            } else {
                show("Jarvis", "I need the microphone to listen for \"Hey Jarvis\".")
            }
            return
        }
        if (code != MIC_REQUEST) return
        if (results.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            startListening()
        } else {
            conversation = false
            show("Jarvis", "I need the microphone to hear you. Allow it in the app's settings, or type instead.")
            setState(State.IDLE)
        }
    }

    private fun sendTyped() {
        val text = input.text.toString().trim()
        if (text.isEmpty() || state == State.THINKING) return
        if (apiKey.isEmpty()) return askForKey()
        ears.cancel()
        voice.stop()
        input.text.clear()
        ask(text)
    }

    /** The main loop: question in, answer from the brain, answer spoken. */
    private fun ask(question: String) {
        show("You", question)
        silences = 0
        if (conversation && isStopPhrase(question)) {
            conversation = false
            return answer("Okay, I've stopped listening.")
        }
        val call = phone.waiting
        phone.waiting = null
        if (call != null) {
            if (Phone.isYes(question, call.name)) {
                show("Jarvis", phone.dial(call))
                return setState(State.IDLE)
            }
            if (Phone.isNo(question)) return answer("Okay, I won't call.")
        }
        setState(State.THINKING)
        val key = apiKey
        background.execute {
            val (reply, worked) = try {
                brain.ask(key, question) to true
            } catch (e: IOException) {
                (e.message ?: "I can't reach the internet.") to false
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                val next = phone.waiting
                if (worked && next != null) {
                    answer("Shall I call ${next.name}?", detail = " (${next.number})")
                } else if (worked) {
                    answer(reply)
                } else {
                    phone.waiting = null
                    show("Jarvis", reply)
                    setState(State.IDLE)
                }
            }
        }
    }

    /** Shows and speaks a reply. [detail] is shown but not read aloud. */
    private fun answer(text: String, detail: String = "") {
        show("Jarvis", text + detail)
        setState(State.SPEAKING)
        voice.say(text)
    }

    private fun askForKey() {
        val field = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            hint = "Paste your key"
        }
        AlertDialog.Builder(this)
            .setTitle("Gemini API key")
            .setMessage("Create one at aistudio.google.com. It is saved only on this phone.")
            .setView(field)
            .setPositiveButton("Save") { _, _ ->
                val key = field.text.toString().trim()
                if (key.isNotEmpty()) prefs.edit().putString("api_key", key).apply()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun show(who: String, text: String) {
        transcript.append("$who: $text\n\n")
        scroll.post { scroll.smoothScrollTo(0, transcript.bottom) }
    }

    private fun setState(new: State) {
        state = new
        talkButton.text = when {
            conversation && new == State.LISTENING -> getString(new.label)
            conversation -> getString(R.string.stop_hint)
            else -> getString(new.label)
        }
        // Stay tappable in a conversation so the button can always stop it.
        talkButton.isEnabled = conversation || new != State.THINKING
        sendButton.isEnabled = new != State.THINKING
    }

    override fun onResume() {
        super.onResume()
        // While the app is on screen, the background service should not also hold the mic.
        tellWakeService(WakeService.ACTION_PAUSE)
    }

    override fun onStop() {
        super.onStop()
        conversation = false
        ears.cancel()
        voice.stop()
        phone.waiting = null
        if (state != State.THINKING) setState(State.IDLE)
        tellWakeService(WakeService.ACTION_RESUME)
    }

    override fun onDestroy() {
        ears.release()
        voice.release()
        background.shutdownNow()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_WAKE = "start_talking"
        const val MIC_REQUEST = 1
        const val WAKE_REQUEST = 3
        const val LISTEN_DELAY_MS = 350L
        const val MAX_SILENCES = 3

        private val STOP_PHRASES = setOf(
            "stop", "stop listening", "stop it", "goodbye", "good bye", "bye",
            "that's all", "thats all", "that is all", "bas", "bas karo", "ruko", "band karo"
        )

        fun isStopPhrase(text: String): Boolean =
            text.trim().lowercase().trimEnd('.', '!', '?', '।') in STOP_PHRASES
    }
}
