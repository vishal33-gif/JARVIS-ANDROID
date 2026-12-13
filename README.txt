JARVIS ANDROID — SOURCE PROJECT

OVERVIEW
- Android personal assistant with local voice commands and Supabase/Groq AI chat.
- Natural conversational response instructions, including Gujarati, Hindi, English and Roman Gujarati style matching.
- Recent conversation context is stored locally on the phone (last 12 messages).
- Optional Continuous Conversation mode re-listens after each response only while the JARVIS screen stays in the foreground; it is OFF by default.
- AI chat text is sent to the configured Supabase Edge Function for responses.
- No advertisements are included.
- Generic app launching can open installed apps by their launcher label (for example, "Open Instagram").

FIRST-TIME SETUP
1. Build and install the debug APK.
2. Open JARVIS and paste the Supabase Publishable Key in the in-app key field, then tap SAVE AI CONNECTION KEY.
   - New keys beginning with sb_publishable_ are accepted.
   - Legacy Supabase anon public JWT keys are accepted only when their role is anon.
   - Do not enter a service_role key, Groq API key, or other secret.
   - The publishable key is stored in this app's private local preferences.
3. Keep the Supabase jarvis-chat Edge Function deployed. The Groq API key must remain server-side in Supabase secrets.
4. Select a voice language. JARVIS remembers the selection on this phone.
5. Grant microphone permission when you tap the microphone.

MESSAGES
- Explicit message commands support WhatsApp, the phone's default SMS app, and Telegram using a full international phone number.
- Contact-name lookup is available for these supported message routes. If multiple numbers match, choose the correct contact.
- Example: "WhatsApp message to Amit saying I will call later".
- Example: "SMS to +919876543210 saying I will reach soon".
- Example: "Telegram message to +919876543210 saying Hello".
- To let JARVIS press Send, enable JARVIS Message Sender under Android Accessibility settings using the in-app setup button.
- The sender is one-shot, only armed by an explicit send command, and expires after 90 seconds. Before attempting Send, it requires the selected messaging app, a matching recipient number in the upper conversation-header area, and the exact requested text inside an editable compose field.
- UI layouts and button labels vary by app and phone. If the recipient, editable draft, or a clearly labelled Send control cannot be verified, JARVIS will not press Send; the message may remain as a draft for manual review and sending.
- Instagram, Messenger, Signal and Discord do not yet have complete app-specific compose/send flows in this source package. Some apps may expose a notification quick-reply action instead.

NOTIFICATIONS AND REPLIES
- Notification Access is optional and must be enabled by the user in Android settings.
- Manual notification reading is OFF by default. JARVIS never speaks automatically when a notification arrives.
- Visible notification text is stored locally in a small queue (up to 12 items), even while the manual-read setting is OFF. JARVIS never speaks automatically when a notification arrives.
- The manual-read setting controls whether JARVIS may read, explain, or use notification quick-reply actions after an explicit user command. Turning it OFF does not erase the saved queue; turning it ON again allows the user to request reading. A spoken batch removes only the entries included in that batch; older queued entries remain for a later request.
- Likely OTP, security-code, bank and payment notifications are excluded from storage.
- "Explain notifications" sends the visible queued notification text to the configured Supabase AI service only after the user explicitly asks. JARVIS announces this before sending.
- An explicit "reply to last message saying ..." command may use a supported notification RemoteInput quick-reply action. This is only attempted for selected messaging apps when the notification provides a free-form reply action.
- "Reply smartly to last message" asks the configured AI to draft one short reply and then attempts to send it through the same notification action captured before the AI request. The notification must still be active and unchanged when the reply is sent, preventing a newer message from receiving the earlier reply. JARVIS announces that notification text will be sent to the Supabase AI service first. If the app has no quick-reply action, it speaks the draft instead of sending.
- Automatic replies are OFF. JARVIS does not reply without an explicit user command.

BLUETOOTH VOICE
- The Bluetooth voice control requests off-call Bluetooth SCO routing when supported.
- JARVIS monitors SCO connection state, uses the headset route when connected, and falls back to normal phone audio after disconnection.
- Actual routing depends on the Android version, headset, and device manufacturer. This is not a way to access SIM-call audio.

CALLS
- The project includes a basic default-dialer foundation and a call screen with answer, reject, mute and end controls. The service tracks multiple simultaneous calls and selects a current active/ringing call for the controls.
- The user must choose JARVIS in Android's default phone app role prompt.
- Regular SIM-call two-way AI audio is NOT implemented. The app cannot currently hear the caller and speak its AI voice into an ordinary SIM call. Bluetooth routing does not remove this Android telephony limitation.
- The call status monitor in MainActivity only runs while that activity is active. The InCallService is managed by Android when JARVIS is selected as the default dialer.

OTHER LIMITS
- This is not unrestricted phone control. Android may open system settings rather than allowing direct changes to protected settings.
- Always-on wake-word listening, continuous background conversation while the app is closed, universal screen tapping/scrolling, file cleanup/deletion, and automatic control of every installed app are not included.
- Speech recognition and TTS language/voice quality depend on services and voice packs installed on the phone. Pitch is adjusted lower, but a specific male voice cannot be guaranteed on every device.
- AI chat requires internet and the configured Supabase Edge Function. Free-tier quotas and provider terms can change.

BUILD
- Android Gradle Plugin 8.7.3, Gradle 8.9, Java 17, compileSdk 35, minSdk 23, targetSdk 35. Source version 1.8.1 (versionCode 20).
- GitHub Actions workflow builds a debug APK and uploads it as an artifact.
- A successful source build is not the same as a real-device test. Verify message sending, notification access, Bluetooth routing, and call controls on the target phone before relying on them.
- Keep older ZIP/APK copies until the new APK has been installed and checked on the phone.
