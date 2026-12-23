package com.example.jarvis

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract.CommonDataKinds.Phone as PhoneTable

/** Finds contacts and places calls. A call only starts after the user says yes. */
class Phone(private val activity: Activity) {

    class Call(val name: String, val number: String)

    /** The call Jarvis is asking about, if any. */
    @Volatile
    var waiting: Call? = null

    /** Finds who to call and leaves the call waiting for a yes. It never dials. */
    fun prepare(who: String): String {
        waiting = null
        val missing = PERMISSIONS.filter {
            activity.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            activity.runOnUiThread { activity.requestPermissions(missing.toTypedArray(), REQUEST) }
            return "Failed: Contacts and Phone permission are needed. The phone is asking for them now. " +
                "Tell the user to allow both and then ask again."
        }

        // A spoken number such as "98765 43210".
        if (who.none { it.isLetter() }) {
            val number = who.filter { it.isDigit() || it == '+' }
            if (number.length < 3) return "Failed: that is not a phone number."
            waiting = Call(number, number)
            return ASKING
        }

        val contacts = readContacts()
        val names = matches(who, contacts.map { it.name }.distinct())
        return when (names.size) {
            0 -> "Failed: no contact is called $who."
            1 -> {
                waiting = contacts.first { it.name == names[0] }
                ASKING
            }
            else -> "Not calling yet. Several contacts match: ${names.take(5).joinToString()}. Ask which one."
        }
    }

    /** Dials. Only call this after [isYes]. */
    fun dial(call: Call): String = try {
        activity.startActivity(Intent(Intent.ACTION_CALL, Uri.fromParts("tel", call.number, null)))
        "Calling ${call.name}."
    } catch (e: RuntimeException) {
        "I couldn't start the call."
    }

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
        private const val ASKING = "Not calling yet. The app is asking the user to confirm."
        private val PERMISSIONS =
            listOf(Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE)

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
