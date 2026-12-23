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

        ears = Ears(this, onHeard = ::ask, onFailed = { show("Jarvis", it); setState(State.IDLE) })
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
        // Jarvis has just asked "Shall I call...?", so listen for the answer.
        if (phone.waiting != null) startListening()
    }

    private fun onTalkTapped() {
        when (state) {
            State.IDLE -> startListening()
            State.LISTENING -> ears.finish()
            State.THINKING -> Unit
            State.SPEAKING -> { voice.stop(); setState(State.IDLE) }
        }
    }

    private fun startListening() {
        if (apiKey.isEmpty()) return askForKey()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), MIC_REQUEST)
            return
        }
        if (ears.start()) {
            setState(State.LISTENING)
        } else {
            show("Jarvis", "This phone has no speech recognition service. You can still type to me.")
        }
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        if (code != MIC_REQUEST) return
        if (results.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            startListening()
        } else {
            show("Jarvis", "I need the microphone to hear you. Allow it in the app's settings, or type instead.")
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
        talkButton.setText(new.label)
        talkButton.isEnabled = new != State.THINKING
        sendButton.isEnabled = new != State.THINKING
    }

    override fun onStop() {
        super.onStop()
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
    }
}
