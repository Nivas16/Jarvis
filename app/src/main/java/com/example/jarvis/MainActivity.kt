package com.example.jarvis

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.pm.PackageManager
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

        ears = Ears(this, onHeard = ::ask, onFailed = ::onHearingFailed)
        voice = Voice(this, onFinished = ::onSpoken)

        talkButton.setOnClickListener { onTalkTapped() }
        sendButton.setOnClickListener { sendTyped() }
        input.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_SEND) sendTyped()
            action == EditorInfo.IME_ACTION_SEND
        }
        findViewById<View>(R.id.keyButton).setOnClickListener { askForKey() }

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
        conversation = true
        silences = 0
        startListening()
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

    override fun onStop() {
        super.onStop()
        conversation = false
        ears.cancel()
        voice.stop()
        phone.waiting = null
        if (state != State.THINKING) setState(State.IDLE)
    }

    override fun onDestroy() {
        ears.release()
        voice.release()
        background.shutdownNow()
        super.onDestroy()
    }

    private companion object {
        const val MIC_REQUEST = 1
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
