package com.example.jarvis

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract.CommonDataKinds.Phone as PhoneTable

/** Finds contacts, places calls (after a yes) and looks up numbers for messages. */
class Phone(private val activity: Activity) {

    class Call(val name: String, val number: String)

    /** The call Jarvis is asking about, if any. */
    @Volatile
    var waiting: Call? = null

    /**
     * Finds one contact or number for the given words. Needs only Contacts permission.
     * Returns the match, or null with a short message saying why not.
     */
    fun locate(who: String): Pair<Call?, String> {
        if (!has(Manifest.permission.READ_CONTACTS)) {
            request(arrayOf(Manifest.permission.READ_CONTACTS))
            return null to "Failed: Contacts permission is needed. The phone is asking now; " +
                "tell the user to allow it and ask again."
        }
        // A spoken or typed number, such as "98765 43210".
        if (who.any { it.isDigit() } && who.none { it.isLetter() }) {
            val number = who.filter { it.isDigit() || it == '+' }
            if (number.length < 3) return null to "Failed: that is not a phone number."
            return Call(who.trim(), number) to ""
        }
        val contacts = readContacts()
        val names = matches(who, contacts.map { it.name }.distinct())
        return when (names.size) {
            0 -> null to "Failed: no contact is called $who."
            1 -> contacts.first { it.name == names[0] } to ""
            else -> null to "Several contacts match: ${names.take(5).joinToString()}. Ask which one."
        }
    }

    /** Finds who to call and leaves the call waiting for a yes. It never dials. */
    fun prepare(who: String): String {
        waiting = null
        if (!has(Manifest.permission.CALL_PHONE)) {
            request(arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE))
            return "Failed: Contacts and Phone permission are needed. The phone is asking now; " +
                "tell the user to allow both and ask again."
        }
        val (call, problem) = locate(who)
        if (call == null) return problem
        waiting = call
        return "Not calling yet. The app is asking the user to confirm."
    }

    /** Dials. Only call this after [isYes]. */
    fun dial(call: Call): String = try {
        activity.startActivity(Intent(Intent.ACTION_CALL, Uri.fromParts("tel", call.number, null)))
        "Calling ${call.name}."
    } catch (e: RuntimeException) {
        "I couldn't start the call."
    }

    private fun has(permission: String) =
        activity.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun request(permissions: Array<String>) =
        activity.runOnUiThread { activity.requestPermissions(permissions, REQUEST) }

    /** All contacts that have a number, each person's preferred or mobile number first. */
    private fun readContacts(): List<Call> {
        val found = mutableListOf<Pair<Int, Call>>()
        activity.contentResolver.query(
            PhoneTable.CONTENT_URI,
            arrayOf(PhoneTable.DISPLAY_NAME, PhoneTable.NUMBER, PhoneTable.TYPE, PhoneTable.IS_SUPER_PRIMARY),
            null, null, null
        )?.use { row ->
            while (row.moveToNext()) {
                val name = row.getString(0) ?: continue
                val number = row.getString(1) ?: continue
                val rank = when {
                    row.getInt(3) != 0 -> 0
                    row.getInt(2) == PhoneTable.TYPE_MOBILE -> 1
                    else -> 2
                }
                found += rank to Call(name, number)
            }
        }
        return found.sortedBy { it.first }.map { it.second }
    }

    companion object {
        private const val REQUEST = 2

        private val YES = setOf("yes", "yeah", "yep", "yup", "sure", "ok", "okay", "haan", "han", "ha", "ji", "हाँ", "हां", "जी")
        private val FILLER = setOf("please", "go", "ahead", "do", "it", "call", "now", "him", "her", "them", "jarvis", "करो", "karo")
        private val NO = setOf("no", "nope", "don't", "dont", "not", "cancel", "stop", "nahi", "nahin", "नहीं", "मत")

        private fun words(text: String) =
            text.lowercase().replace('’', '\'').split(Regex("[\\s,.!?।]+")).filter { it.isNotEmpty() }

        /** True only for a plain yes. "Yes, call Dad" is not a yes to calling Mum. */
        fun isYes(answer: String, name: String): Boolean {
            val said = words(answer)
            return said.any { it in YES } && said.all { it in YES || it in FILLER || it in words(name) }
        }

        fun isNo(answer: String): Boolean = words(answer).let { said -> said.size <= 4 && said.any { it in NO } }

        /** The closest names: the whole name, else names containing every word, else names starting with it. */
        fun matches(who: String, names: List<String>): List<String> {
            val wanted = words(who)
            if (wanted.isEmpty()) return emptyList()
            return names.filter { words(it) == wanted }
                .ifEmpty { names.filter { words(it).containsAll(wanted) } }
                .ifEmpty { names.filter { it.lowercase().startsWith(wanted.joinToString(" ")) } }
        }
    }
}
