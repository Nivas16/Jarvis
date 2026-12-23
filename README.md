# Jarvis

Tap the button once to start a hands-free conversation: speak, and Jarvis answers aloud, then listens again on its own. Tap again, or say "stop", to end it. It can set alarms and timers, open apps, switch the torch, and call contacts after you say yes, and open a WhatsApp chat with your message typed in.

## Run it
1. Unzip, then in Android Studio choose **File > Open** and pick the `Jarvis` folder. Let the Gradle sync finish.
2. On the phone, turn on Developer options and USB debugging, then connect it by USB.
3. Press **Run**.
4. Create a Gemini API key at https://aistudio.google.com and paste it into the app.
5. Tap **Tap to talk**, allow the microphone and say something.

## Files (app/src/main/java/com/example/jarvis)
- `MainActivity.kt` - the screen, and the loop that joins the parts
- `Ears.kt` - speech to text
- `Brain.kt` - sends the conversation to Gemini; personality and model name are at the bottom
- `Hands.kt` - the phone actions
- `Phone.kt` - contacts and calls
- `Voice.kt` - text to speech

## Privacy
Your messages go to Google's Gemini API. If several contacts match a name, those names are sent too, but not phone numbers from your contacts. The key is stored in the app's private storage on the phone.
Don't put your key in the code or share it.

## Build on GitHub
Every push builds the app. Open the **Actions** tab, pick the latest run and download **Jarvis-apk**.
