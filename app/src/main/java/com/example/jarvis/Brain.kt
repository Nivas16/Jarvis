package com.example.jarvis

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Sends the conversation to Gemini and returns its reply. Call [ask] off the main thread.
 *
 * Gemini may ask for phone actions first. Each one goes to [act], and its result is sent back
 * so that Gemini can tell the user what happened.
 */
class Brain(
    private val actions: JSONArray,
    private val act: (name: String, args: JSONObject) -> String,
    private val baseUrl: String = "https://generativelanguage.googleapis.com/v1beta",
) {
    /** One list of messages per question, so old questions are forgotten whole. */
    private val history = mutableListOf<List<JSONObject>>()

    @Throws(IOException::class)
    fun ask(apiKey: String, question: String): String {
        val turn = mutableListOf(message("user", JSONObject().put("text", question)))
        repeat(MAX_ROUNDS) {
            val content = readContent(post(apiKey, buildRequest(history.flatten() + turn)))
            // Gemini needs its own messages back unchanged, including hidden signatures.
            turn += content

            val parts = content.getJSONArray("parts").objects()
            val calls = parts.mapNotNull { it.optJSONObject("functionCall") }
            if (calls.isEmpty()) {
                val reply = parts.filterNot { it.optBoolean("thought") }
                    .joinToString("") { it.optString("text") }.trim()
                if (reply.isEmpty()) throw IOException(NO_ANSWER)
                history += turn.toList()
                while (history.size > MAX_TURNS) history.removeAt(0)
                return reply
            }
            turn += message("user", *calls.map(::runAction).toTypedArray())
        }
        throw IOException("That took too many steps, so I stopped.")
    }

    private fun runAction(call: JSONObject): JSONObject {
        val name = call.getString("name")
        val result = act(name, call.optJSONObject("args") ?: JSONObject())
        val response = JSONObject().put("name", name)
            .put("response", JSONObject().put("result", result))
        if (call.has("id")) response.put("id", call.getString("id"))
        return JSONObject().put("functionResponse", response)
    }

    private fun message(role: String, vararg parts: JSONObject): JSONObject {
        val list = JSONArray()
        parts.forEach { list.put(it) }
        return JSONObject().put("role", role).put("parts", list)
    }

    private fun buildRequest(messages: List<JSONObject>): String {
        val now = SimpleDateFormat("EEEE d MMMM yyyy, HH:mm", Locale.ENGLISH).format(Date())
        val instructions = JSONObject().put("text", "$PERSONALITY The time now is $now.")
        val contents = JSONArray()
        messages.forEach { contents.put(it) }
        return JSONObject()
            .put("system_instruction", JSONObject().put("parts", JSONArray().put(instructions)))
            .put("contents", contents)
            .put("tools", JSONArray().put(JSONObject().put("functionDeclarations", actions)))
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

    private fun readContent(response: String): JSONObject = try {
        JSONObject(response).getJSONArray("candidates").getJSONObject(0).getJSONObject("content")
            .also { it.getJSONArray("parts") }
    } catch (e: JSONException) {
        throw IOException(NO_ANSWER)
    }

    private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }

    companion object {
        // Model names change over time: https://ai.google.dev/gemini-api/docs/models
        const val MODEL = "gemini-3.5-flash-lite"

        // Change this to give your assistant a different character.
        const val PERSONALITY =
            "You are Jarvis, a calm, witty personal assistant on the user's Android phone. " +
                "Your replies are read aloud, so use one to three short sentences of plain text: " +
                "no markdown, lists or emoji. Reply in the language the user speaks. " +
                "Use your tools to control the phone, and only say something is done if the tool " +
                "result says so. If a tool fails or you have no tool for it, say so."

        private const val MAX_TURNS = 10
        private const val MAX_ROUNDS = 5
        private const val NO_ANSWER = "Gemini sent no answer. Try asking another way."
    }
}
