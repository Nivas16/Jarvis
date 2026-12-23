package com.example.jarvis

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.provider.AlarmClock
import org.json.JSONArray
import org.json.JSONObject

/** The things Jarvis can do on the phone. */
class Hands(private val activity: Activity, private val phone: Phone) {

    /** Does one action and returns a short result for the brain to report. */
    fun act(name: String, args: JSONObject): String = try {
        when (name) {
            "set_alarm" -> setAlarm(args)
            "set_timer" -> setTimer(args)
            "open_app" -> openApp(args.optString("name"))
            "call" -> phone.prepare(args.optString("who"))
            "set_torch" -> setTorch(args.optBoolean("on"))
            else -> "Failed: there is no action called $name."
        }
    } catch (e: ActivityNotFoundException) {
        "Failed: no app on this phone can do that."
    } catch (e: SecurityException) {
        "Failed: Android did not allow it."
    } catch (e: CameraAccessException) {
        "Failed: the torch is in use by another app."
    }

    private fun setAlarm(args: JSONObject): String {
        val hour = args.optInt("hour", -1)
        val minute = args.optInt("minute", 0)
        if (hour !in 0..23 || minute !in 0..59) return "Failed: that is not a valid time."
        activity.startActivity(
            Intent(AlarmClock.ACTION_SET_ALARM)
                .putExtra(AlarmClock.EXTRA_HOUR, hour)
                .putExtra(AlarmClock.EXTRA_MINUTES, minute)
                .putExtra(AlarmClock.EXTRA_MESSAGE, args.optString("label", "Jarvis"))
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        )
        return "Asked the clock app for an alarm at %02d:%02d.".format(hour, minute)
    }

    private fun setTimer(args: JSONObject): String {
        val seconds = args.optInt("seconds", 0)
        if (seconds !in 1..86_400) return "Failed: a timer must be between 1 second and 24 hours."
        activity.startActivity(
            Intent(AlarmClock.ACTION_SET_TIMER)
                .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                .putExtra(AlarmClock.EXTRA_MESSAGE, args.optString("label", "Jarvis"))
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        )
        return "Asked the clock app for a timer of $seconds seconds."
    }

    private fun openApp(wanted: String): String {
        val packages = activity.packageManager
        val launchers = packages.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0
        )
        val labels = launchers.map { it.loadLabel(packages).toString() }
        val index = bestMatch(wanted, labels)
        if (index < 0) return "Failed: no installed app is called $wanted."
        val intent = packages.getLaunchIntentForPackage(launchers[index].activityInfo.packageName)
            ?: return "Failed: ${labels[index]} cannot be opened."
        activity.startActivity(intent)
        return "Opened ${labels[index]}."
    }

    private fun setTorch(on: Boolean): String {
        val camera = activity.getSystemService(CameraManager::class.java)
        val id = camera.cameraIdList.firstOrNull {
            camera.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } ?: return "Failed: this phone has no torch."
        camera.setTorchMode(id, on)
        return if (on) "The torch is on." else "The torch is off."
    }

    companion object {
        /** Finds an app by name, ignoring case and spaces: exact, then starts with, then contains. */
        fun bestMatch(wanted: String, labels: List<String>): Int {
            fun clean(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
            val target = clean(wanted)
            if (target.isEmpty()) return -1
            val names = labels.map(::clean)
            return names.indexOf(target).takeIf { it >= 0 }
                ?: names.indexOfFirst { it.startsWith(target) }.takeIf { it >= 0 }
                ?: names.indexOfFirst { target in it }
        }

        /** Tells the brain which actions exist. To add one, describe it here and handle it in [act]. */
        val ACTIONS: JSONArray = JSONArray(
            """
            [
              {
                "name": "set_alarm",
                "description": "Set an alarm for the next time the clock shows this time. It cannot set a date.",
                "parameters": {
                  "type": "object",
                  "properties": {
                    "hour": {"type": "integer", "description": "Hour in 24-hour time, 0 to 23"},
                    "minute": {"type": "integer", "description": "Minute, 0 to 59"},
                    "label": {"type": "string", "description": "Short name for the alarm"}
                  },
                  "required": ["hour", "minute"]
                }
              },
              {
                "name": "set_timer",
                "description": "Start a countdown timer.",
                "parameters": {
                  "type": "object",
                  "properties": {
                    "seconds": {"type": "integer", "description": "Total length in seconds"},
                    "label": {"type": "string", "description": "Short name for the timer"}
                  },
                  "required": ["seconds"]
                }
              },
              {
                "name": "open_app",
                "description": "Open an app installed on the phone.",
                "parameters": {
                  "type": "object",
                  "properties": {
                    "name": {"type": "string", "description": "App name as shown on the phone, in English, e.g. YouTube"}
                  },
                  "required": ["name"]
                }
              },
              {
                "name": "call",
                "description": "Phone a contact or number. The app itself asks the user to confirm, so use this straight away.",
                "parameters": {
                  "type": "object",
                  "properties": {
                    "who": {"type": "string", "description": "Contact name as the user said it, or a phone number in digits"}
                  },
                  "required": ["who"]
                }
              },
              {
                "name": "set_torch",
                "description": "Turn the phone's torch (flashlight) on or off.",
                "parameters": {
                  "type": "object",
                  "properties": {
                    "on": {"type": "boolean", "description": "true for on, false for off"}
                  },
                  "required": ["on"]
                }
              }
            ]
            """
        )
    }
}
