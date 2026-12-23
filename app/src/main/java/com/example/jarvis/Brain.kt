package com.example.jarvis

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Sends the conversation to Gemini and returns its reply. Call [ask] off the main thread. */
class Brain(private val baseUrl: String = "https://generativelanguage.googleapis.com/v1beta") {

    private class Message(val role: String, val text: String)

    private val history = mutableListOf<Message>()

    @Throws(IOException::class)
    fun ask(apiKey: String, question: String): String {
        val messages = history + Message("user", question)
        val reply = readReply(post(apiKey, buildRequest(messages)))

        // Only remember exchanges that worked, and only the most recent ones.
        history += Message("user", question)
        history += Message("model", reply)
        while (history.size > MAX_MESSAGES) repeat(2) { history.removeAt(0) }
        return reply
    }

    private fun buildRequest(messages: List<Message>): String {
        fun parts(text: String) = JSONArray().put(JSONObject().put("text", text))
        val contents = JSONArray()
        messages.forEach {
            contents.put(JSONObject().put("role", it.role).put("parts", parts(it.text)))
        }
        return JSONObject()
            .put("system_instruction", JSONObject().put("parts", parts(PERSONALITY)))
            .put("contents", contents)
            .toString()
    }

    private fun post(apiKey: String, body: String): String {
        val connection = URL("$baseUrl/models/$MODEL:generateContent").openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 15_000
            connection.readTimeout = 60_000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("x-goog-api-key", apiKey)
            connection.outputStream.use { it.write(body.toByteArray()) }

            val code = connection.responseCode
            if (code == 200) return connection.inputStream.bufferedReader().use { it.readText() }

            val error = connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
            val detail = try {
                JSONObject(error).getJSONObject("error").getString("message")
            } catch (e: JSONException) {
                "no details"
            }
            throw IOException("Gemini error $code: $detail")
        } finally {
            connection.disconnect()
        }
    }

    private fun readReply(response: String): String {
        val text = try {
            val parts = JSONObject(response).getJSONArray("candidates").getJSONObject(0)
                .getJSONObject("content").getJSONArray("parts")
            (0 until parts.length()).map { parts.getJSONObject(it) }
                .filterNot { it.optBoolean("thought") }
                .joinToString("") { it.optString("text") }
                .trim()
        } catch (e: JSONException) {
            ""
        }
        if (text.isEmpty()) throw IOException("Gemini sent no answer. Try asking another way.")
        return text
    }

    companion object {
        // Model names change over time: https://ai.google.dev/gemini-api/docs/models
        const val MODEL = "gemini-3.5-flash-lite"

        // Change this to give your assistant a different character.
        const val PERSONALITY =
            "You are Jarvis, a calm, witty personal assistant on the user's Android phone. " +
                "Your replies are read aloud, so use one to three short sentences of plain text: " +
                "no markdown, lists or emoji. Reply in the language the user speaks. " +
                "You cannot control the phone yet; say so if asked."

        const val MAX_MESSAGES = 20
    }
}
