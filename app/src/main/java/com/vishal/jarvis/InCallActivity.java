package com.vishal.jarvis;

import android.app.Activity;
import android.Manifest;
import android.content.pm.PackageManager;
import android.provider.ContactsContract;
import android.database.Cursor;
import android.net.Uri;
import android.speech.tts.TextToSpeech;
import android.os.Bundle;
import android.telecom.Call;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Basic incoming/ongoing call screen. It does not capture or inject call audio. */
public class InCallActivity extends Activity {
    interface UiListener { void refresh(); }
    private TextView status;
    private TextView caller;
    private Button answer;
    private Button reject;
    private Button hangup;
    private Button mute;
    private boolean muted;
    private TextToSpeech callTts;
    private boolean callTtsReady;
    private Call announcedCall;
    private Call muteTargetCall;
    private final UiListener uiCallback = this::refresh;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setPadding(24, 32, 24, 32);
        root.setBackgroundColor(0xFF071426);
        status = new TextView(this);
        status.setTextColor(0xFF72E7FF);
        status.setTextSize(22);
        root.addView(status);
        caller = new TextView(this);
        caller.setTextColor(0xFFFFFFFF);
        caller.setTextSize(18);
        root.addView(caller);

        TextView limitation = new TextView(this);
        limitation.setText("CALL CONTROLS ONLY\nJARVIS cannot yet hear or speak to the caller on a regular SIM call.");
        limitation.setTextColor(0xFFFFD28A);
        limitation.setTextSize(13);
        limitation.setGravity(Gravity.CENTER);
        limitation.setPadding(0, 16, 0, 16);
        root.addView(limitation);

        answer = new Button(this); answer.setText("ANSWER");
        answer.setOnClickListener(v -> { Call c = JarvisInCallService.currentCall; if (c != null) c.answer(0); refresh(); });
        root.addView(answer);
        reject = new Button(this); reject.setText("REJECT");
        reject.setOnClickListener(v -> { Call c = JarvisInCallService.currentCall; if (c != null) c.reject(false, null); finish(); });
        root.addView(reject);
        mute = new Button(this); mute.setText("MUTE");
        mute.setOnClickListener(v -> {
            Call c = JarvisInCallService.currentCall;
            if (c != null) {
                muted = !muted;
                JarvisInCallService.setCallMuted(muted);
                mute.setText(muted ? "UNMUTE" : "MUTE");
            }
        });
        root.addView(mute);
        hangup = new Button(this); hangup.setText("END CALL");
        hangup.setOnClickListener(v -> { Call c = JarvisInCallService.currentCall; if (c != null) c.disconnect(); finish(); });
        root.addView(hangup);
        setContentView(root);
        JarvisInCallService.uiListener = uiCallback;
        refresh();
        callTts = new TextToSpeech(this, result -> {
            callTtsReady = result == TextToSpeech.SUCCESS;
            if (callTtsReady) {
                android.content.SharedPreferences prefs = getSharedPreferences("jarvis_memory", MODE_PRIVATE);
                String language = prefs.getString("voice_language", "gu-IN");
                callTts.setLanguage(java.util.Locale.forLanguageTag(language));
                callTts.setSpeechRate(0.90f);
                callTts.setPitch(0.78f);
                String voiceName = prefs.getString("voice_name", "");
                if (!voiceName.isEmpty() && callTts.getVoices() != null) {
                    String lang = java.util.Locale.forLanguageTag(language).getLanguage();
                    for (android.speech.tts.Voice voice : callTts.getVoices()) {
                        if (voice != null && voice.getLocale() != null && voiceName.equals(voice.getName())
                                && lang.equalsIgnoreCase(voice.getLocale().getLanguage())) {
                            callTts.setVoice(voice);
                            break;
                        }
                    }
                }
                refresh();
            }
        });
    }

    static void notifyUiChanged() {
        UiListener listener = JarvisInCallService.uiListener;
        if (listener != null) listener.refresh();
    }

    private void refresh() {
        runOnUiThread(() -> {
            Call c = JarvisInCallService.currentCall;
            if (c == null) {
                finish();
                return;
            }
            if (muteTargetCall != c) {
                muteTargetCall = c;
                muted = false;
                mute.setText("MUTE");
            }
            int state = c.getState();
            status.setText(state == Call.STATE_RINGING ? "INCOMING CALL" : state == Call.STATE_ACTIVE ? "CALL CONNECTED" : "CALL IN PROGRESS");
            String display = "Unknown caller";
            String phoneNumber = null;
            if (c.getDetails() != null) {
                if (c.getDetails().getCallerDisplayName() != null && !c.getDetails().getCallerDisplayName().trim().isEmpty()) {
                    display = c.getDetails().getCallerDisplayName().trim();
                }
                if (c.getDetails().getHandle() != null) {
                    phoneNumber = c.getDetails().getHandle().getSchemeSpecificPart();
                    if ("Unknown caller".equals(display) && phoneNumber != null) display = phoneNumber;
                }
            }
            if (phoneNumber != null && checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) {
                Cursor cursor = null;
                try {
                    Uri lookup = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(phoneNumber));
                    cursor = getContentResolver().query(lookup,
                            new String[]{ContactsContract.PhoneLookup.DISPLAY_NAME}, null, null, null);
                    if (cursor != null && cursor.moveToFirst()) {
                        String contactName = cursor.getString(0);
                        if (contactName != null && !contactName.trim().isEmpty()) display = contactName.trim() + "  •  " + phoneNumber;
                    }
                } catch (Exception ignored) { }
                finally { if (cursor != null) cursor.close(); }
            }
            caller.setText(display);
            if (state == Call.STATE_RINGING && announcedCall != c && callTtsReady && callTts != null) {
                announcedCall = c;
                android.content.SharedPreferences prefs = getSharedPreferences("jarvis_memory", MODE_PRIVATE);
                String language = prefs.getString("voice_language", "gu-IN");
                String announcement;
                if (language.toLowerCase(java.util.Locale.ROOT).startsWith("hi")) {
                    announcement = "" + display + " की कॉल आ रही है।";
                } else if (language.toLowerCase(java.util.Locale.ROOT).startsWith("en")) {
                    announcement = "Incoming call from " + display;
                } else {
                    announcement = display + " તરફથી ફોન આવે છે.";
                }
                callTts.speak(announcement, TextToSpeech.QUEUE_FLUSH, null, "JARVIS_INCOMING_CALL");
            }
            boolean ringing = state == Call.STATE_RINGING;
            answer.setEnabled(ringing); reject.setEnabled(ringing); hangup.setEnabled(!ringing); mute.setEnabled(!ringing);
        });
    }

    @Override protected void onDestroy() {
        if (JarvisInCallService.uiListener == uiCallback) JarvisInCallService.uiListener = null;
        if (callTts != null) { callTts.stop(); callTts.shutdown(); callTts = null; }
        super.onDestroy();
    }
}
