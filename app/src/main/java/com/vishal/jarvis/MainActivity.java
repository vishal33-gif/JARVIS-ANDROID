package com.vishal.jarvis;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.IntentFilter;
import android.provider.Settings;
import android.provider.ContactsContract;
import android.database.Cursor;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.BatteryManager;
import android.media.AudioManager;
import android.bluetooth.BluetoothHeadset;
import android.bluetooth.BluetoothProfile;
import android.telephony.PhoneStateListener;
import android.telephony.TelephonyManager;
import android.app.role.RoleManager;
import android.os.Build;
import android.provider.AlarmClock;
import android.os.Bundle;
import android.content.SharedPreferences;
import android.speech.RecognizerIntent;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.view.Gravity;
import android.view.View;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.widget.*;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;
import java.net.URLEncoder;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private interface AiReplyCallback { void onReplyGenerated(String reply); }

    private static final int SPEECH_REQUEST = 10;
    private static final int AUDIO_PERMISSION = 11;
    private static final int PHONE_PERMISSION = 12;
    private static final int BLUETOOTH_PERMISSION = 13;
    private static final int CONTACT_PERMISSION = 14;
    private String pendingContactMessage = null;

    private static final String AI_URL =
            "https://qggzkveiwrrbgilwxkmx.supabase.co/functions/v1/jarvis-chat";

    // Optional legacy fallback. Prefer saving the Publishable Key in the app UI.
    // Never put a service-role or Groq secret here.
    private static final String SUPABASE_PUBLISHABLE_KEY =
            "PASTE_YOUR_PUBLISHABLE_KEY_HERE";

    private final ExecutorService aiExecutor =
            Executors.newSingleThreadExecutor();

    private TextToSpeech tts;
    private TextView status, transcript;
    private EditText commandInput;
    private EditText supabaseKeyInput;
    private Spinner language;
    private Button notificationToggle;
    private Button conversationModeButton;
    private Button callMonitorButton;
    private Button defaultPhoneButton;
    private Button bluetoothAudioButton;
    private Button messageAccessibilityButton;
    private AudioManager audioManager;
    private boolean bluetoothAudioEnabled = false;
    private boolean bluetoothScoConnected = false;
    private BroadcastReceiver bluetoothScoReceiver;
    private TelephonyManager telephonyManager;
    private PhoneStateListener phoneStateListener;
    private boolean callMonitorEnabled = false;
    private boolean ringingAnnounced = false;
    private String localeTag = "gu-IN";
    private boolean ttsReady = false;
    private boolean continuousConversationEnabled = false;
    private boolean activityResumed = false;
    private JSONArray conversationHistory = new JSONArray();
    private static final String PREFS_NAME = "jarvis_memory";
    private static final String HISTORY_KEY = "conversation_history";
    private static final int MAX_HISTORY_MESSAGES = 12;

    private static final String[] LANGUAGE_NAMES = {
            "Gujarati", "Hindi", "English", "Marathi", "Bengali",
            "Tamil", "Telugu", "Kannada", "Malayalam", "Punjabi",
            "Urdu", "Arabic", "Spanish", "French", "German",
            "Portuguese", "Japanese", "Chinese", "Russian", "Italian",
            "Indonesian", "Turkish"
    };
    private static final String[] LANGUAGE_TAGS = {
            "gu-IN", "hi-IN", "en-US", "mr-IN", "bn-IN", "ta-IN",
            "te-IN", "kn-IN", "ml-IN", "pa-IN", "ur-IN", "ar-SA",
            "es-ES", "fr-FR", "de-DE", "pt-PT", "ja-JP", "zh-CN",
            "ru-RU", "it-IT", "id-ID", "tr-TR"
    };

    @Override
    public void onCreate(Bundle saved) {
        super.onCreate(saved);
        buildScreen();
        loadConversationHistory();
        telephonyManager = (TelephonyManager) getSystemService(TELEPHONY_SERVICE);
        audioManager = (AudioManager) getSystemService(AUDIO_SERVICE);
        registerBluetoothScoReceiver();

        tts = new TextToSpeech(this, result -> {
            ttsReady = result == TextToSpeech.SUCCESS;
            if (ttsReady) {
                setVoiceLanguage();
                tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    @Override public void onStart(String utteranceId) { }
                    @Override public void onDone(String utteranceId) {
                        runOnUiThread(() -> {
                            if (continuousConversationEnabled && activityResumed && !isFinishing()) listen();
                        });
                    }
                    @Override public void onError(String utteranceId) { }
                });
                updateStatus("SYSTEM ONLINE — TAP THE MIC OR TYPE A COMMAND.");
            } else {
                updateStatus("TEXT TO SPEECH IS NOT AVAILABLE.");
            }
        });
    }

    private void buildScreen() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setGravity(Gravity.CENTER_HORIZONTAL);
        page.setPadding(dp(22), dp(30), dp(22), dp(28));
        page.setBackgroundColor(0xFF071426);
        scroll.addView(page);

        TextView title = new TextView(this);
        title.setText("J A R V I S");
        title.setTextSize(30);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(0xFF72E7FF);
        title.setGravity(Gravity.CENTER);
        page.addView(title, full());

        TextView subtitle = new TextView(this);
        subtitle.setText("PERSONAL AI ASSISTANT  •  NO ADS");
        subtitle.setTextSize(12);
        subtitle.setTextColor(0xFF78AFCB);
        subtitle.setGravity(Gravity.CENTER);
        page.addView(subtitle, full());

        JarvisCoreView core = new JarvisCoreView(this);
        LinearLayout.LayoutParams coreParams =
                new LinearLayout.LayoutParams(-1, dp(230));
        coreParams.setMargins(0, dp(8), 0, dp(4));
        page.addView(core, coreParams);

        LinearLayout telemetry = new LinearLayout(this);
        telemetry.setOrientation(LinearLayout.HORIZONTAL);
        telemetry.setGravity(Gravity.CENTER);
        telemetry.setPadding(0, dp(4), 0, dp(10));
        telemetry.addView(infoPanel("VOICE", "READY"),
                new LinearLayout.LayoutParams(0, dp(62), 1));
        telemetry.addView(infoPanel("MODE", "AI + LOCAL"),
                new LinearLayout.LayoutParams(0, dp(62), 1));
        telemetry.addView(infoPanel("ADS", "NONE"),
                new LinearLayout.LayoutParams(0, dp(62), 1));
        page.addView(telemetry, full());

        TextView section = new TextView(this);
        section.setText("VOICE LANGUAGE");
        section.setTextColor(0xFFB7D9EA);
        section.setTextSize(15);
        section.setPadding(0, dp(24), 0, dp(6));
        page.addView(section, full());

        language = new Spinner(this);
        language.setAdapter(new ArrayAdapter<String>(
                this, android.R.layout.simple_spinner_dropdown_item, LANGUAGE_NAMES));
        page.addView(language, full());

        localeTag = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .getString("voice_language", "gu-IN");
        int savedLanguageIndex = 0;
        boolean savedLanguageFound = false;
        for (int i = 0; i < LANGUAGE_TAGS.length; i++) {
            if (LANGUAGE_TAGS[i].equalsIgnoreCase(localeTag)) {
                savedLanguageIndex = i;
                savedLanguageFound = true;
                break;
            }
        }
        if (!savedLanguageFound) localeTag = "gu-IN";
        language.setOnItemSelectedListener(
                new AdapterView.OnItemSelectedListener() {
                    @Override
                    public void onItemSelected(
                            AdapterView<?> p, View v, int pos, long id) {
                        if (pos >= 0 && pos < LANGUAGE_TAGS.length) {
                            localeTag = LANGUAGE_TAGS[pos];
                            getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                                    .putString("voice_language", localeTag).apply();
                            setVoiceLanguage();
                        }
                    }

                    @Override
                    public void onNothingSelected(AdapterView<?> p) { }
                });
        language.setSelection(savedLanguageIndex);

        TextView keyLabel = new TextView(this);
        keyLabel.setText("SUPABASE PUBLISHABLE KEY (SAVED ON THIS PHONE)");
        keyLabel.setTextColor(0xFFB7D9EA);
        keyLabel.setTextSize(12);
        keyLabel.setPadding(0, dp(16), 0, dp(5));
        page.addView(keyLabel, full());

        supabaseKeyInput = new EditText(this);
        supabaseKeyInput.setSingleLine(true);
        supabaseKeyInput.setTextSize(13);
        supabaseKeyInput.setHint("Paste sb_publishable_... key");
        supabaseKeyInput.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        String savedKey = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .getString("supabase_publishable_key", "");
        if (!savedKey.isEmpty()) supabaseKeyInput.setText(savedKey);
        page.addView(supabaseKeyInput, full());

        Button saveKey = new Button(this);
        saveKey.setText("SAVE AI CONNECTION KEY");
        styleActionButton(saveKey);
        page.addView(saveKey, full());
        saveKey.setOnClickListener(v -> saveSupabasePublishableKey());

        status = new TextView(this);
        status.setText("SYSTEM INITIALIZING...");
        status.setTextSize(17);
        status.setTextColor(0xFFB7F3FF);
        status.setGravity(Gravity.CENTER);
        status.setPadding(dp(12), dp(20), dp(12), dp(12));
        page.addView(status, full());

        Button mic = new Button(this);
        mic.setText("🎙  TAP TO SPEAK");
        styleActionButton(mic);
        page.addView(mic, full());
        mic.setOnClickListener(v -> listen());

        conversationModeButton = new Button(this);
        styleActionButton(conversationModeButton);
        page.addView(conversationModeButton, full());
        conversationModeButton.setOnClickListener(v -> toggleContinuousConversation());
        refreshConversationModeButton();

        commandInput = new EditText(this);
        commandInput.setSingleLine(true);
        commandInput.setTextSize(16);
        commandInput.setHint("Type a command...");
        page.addView(commandInput, full());

        Button send = new Button(this);
        send.setText("RUN COMMAND");
        styleActionButton(send);
        page.addView(send, full());
        send.setOnClickListener(v -> submitTypedCommand());

        commandInput.setOnEditorActionListener((v, action, event) -> {
            submitTypedCommand();
            return true;
        });

        TextView historyTitle = new TextView(this);
        historyTitle.setText("CONVERSATION");
        historyTitle.setTextSize(16);
        historyTitle.setTypeface(null, Typeface.BOLD);
        historyTitle.setTextColor(0xFF72E7FF);
        historyTitle.setPadding(0, dp(22), 0, dp(8));
        page.addView(historyTitle, full());

        transcript = new TextView(this);
        transcript.setText("JARVIS: Online. Awaiting command.");
        transcript.setTextSize(14);
        transcript.setTextColor(0xFFB7D9EA);
        transcript.setBackgroundColor(0xFF10243A);
        transcript.setPadding(dp(14), dp(14), dp(14), dp(14));
        page.addView(transcript, full());

        Button help = new Button(this);
        help.setText("COMMAND HELP");
        styleActionButton(help);
        page.addView(help, full());
        help.setOnClickListener(v -> showHelp());

        Button clearChat = new Button(this);
        clearChat.setText("CLEAR CONVERSATION MEMORY");
        styleActionButton(clearChat);
        page.addView(clearChat, full());
        clearChat.setOnClickListener(v -> clearConversationHistory());

        bluetoothAudioButton = new Button(this);
        styleActionButton(bluetoothAudioButton);
        page.addView(bluetoothAudioButton, full());
        bluetoothAudioButton.setOnClickListener(v -> toggleBluetoothAudio());
        refreshBluetoothAudioButton();

        notificationToggle = new Button(this);
        styleActionButton(notificationToggle);
        page.addView(notificationToggle, full());
        notificationToggle.setOnClickListener(v -> toggleNotificationAnnouncements());
        refreshNotificationToggle();

        callMonitorButton = new Button(this);
        styleActionButton(callMonitorButton);
        page.addView(callMonitorButton, full());
        callMonitorButton.setOnClickListener(v -> toggleCallMonitor());
        refreshCallMonitorButton();

        defaultPhoneButton = new Button(this);
        defaultPhoneButton.setText("SET JARVIS AS DEFAULT PHONE APP");
        styleActionButton(defaultPhoneButton);
        page.addView(defaultPhoneButton, full());
        defaultPhoneButton.setOnClickListener(v -> requestDefaultPhoneRole());
        refreshDefaultPhoneButton();

        messageAccessibilityButton = new Button(this);
        styleActionButton(messageAccessibilityButton);
        page.addView(messageAccessibilityButton, full());
        messageAccessibilityButton.setOnClickListener(v -> openMessageAccessibilitySettings());
        refreshMessageAccessibilityButton();

        Button notificationAccess = new Button(this);
        notificationAccess.setText("OPEN NOTIFICATION ACCESS SETTINGS");
        styleActionButton(notificationAccess);
        page.addView(notificationAccess, full());
        notificationAccess.setOnClickListener(v -> openNotificationAccessSettings());

        TextView note = new TextView(this);
        note.setText("AI chat messages are sent to the configured Supabase AI service; recent conversation context is saved on this phone. Notifications are read only when you explicitly ask, with a separate ON/OFF control. Notification text is sent to Supabase only when you explicitly ask JARVIS to explain or smart-reply. CALL STATUS MONITOR only detects ringing while JARVIS is running. Regular SIM-call AI audio is not included: JARVIS cannot hear or speak to the caller.");
        note.setTextSize(12);
        note.setTextColor(0xFF9A9AAF);
        note.setPadding(0, dp(16), 0, 0);
        page.addView(note, full());

        setContentView(scroll);
    }

    private void toggleContinuousConversation() {
        continuousConversationEnabled = !continuousConversationEnabled;
        refreshConversationModeButton();
        if (continuousConversationEnabled) {
            speakLocalized("હવે હું જવાબ આપ્યા પછી ફરી સાંભળવા તૈયાર રહીશ. બંધ કરવા સતત સાંભળવાનું બંધ કર એમ કહેજે.",
                    "अब मैं जवाब देने के बाद फिर सुनूँगा। बंद करने के लिए Stop Listening कहें।",
                    "Continuous conversation is on while JARVIS stays open. Say Stop Listening to turn it off.");
            if (!ttsReady) listen();
        } else {
            speakLocalized("સતત સાંભળવાનું બંધ કર્યું.", "लगातार सुनना बंद कर दिया।", "Continuous listening is off.");
        }
    }

    private void refreshConversationModeButton() {
        if (conversationModeButton == null) return;
        conversationModeButton.setText(continuousConversationEnabled
                ? "CONTINUOUS CONVERSATION: ON • TAP TO STOP"
                : "CONTINUOUS CONVERSATION: OFF • TAP TO START");
    }

    private void toggleBluetoothAudio() {
        if (bluetoothAudioEnabled) {
            disableBluetoothAudio();
            updateStatus("BLUETOOTH VOICE ROUTING OFF — NORMAL AUDIO ROUTING RESTORED.");
            return;
        }
        if (Build.VERSION.SDK_INT >= 31
                && checkSelfPermission("android.permission.BLUETOOTH_CONNECT")
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.BLUETOOTH_CONNECT"},
                    BLUETOOTH_PERMISSION);
            return;
        }
        enableBluetoothAudio();
    }

    private void enableBluetoothAudio() {
        if (audioManager == null) {
            updateStatus("AUDIO ROUTING IS NOT AVAILABLE ON THIS DEVICE.");
            return;
        }
        try {
            bluetoothAudioEnabled = true;
            bluetoothScoConnected = false;
            audioManager.setMode(AudioManager.MODE_IN_COMMUNICATION);
            if (audioManager.isBluetoothScoAvailableOffCall()) {
                audioManager.startBluetoothSco();
                updateStatus("CONNECTING TO BLUETOOTH HEADSET. PHONE AUDIO WILL BE USED UNTIL CONNECTED.");
            } else {
                audioManager.setMode(AudioManager.MODE_NORMAL);
                updateStatus("BLUETOOTH VOICE ROUTING IS NOT SUPPORTED OFF-CALL ON THIS DEVICE. PHONE AUDIO WILL BE USED.");
            }
            refreshBluetoothAudioButton();
        } catch (Exception e) {
            bluetoothAudioEnabled = false;
            bluetoothScoConnected = false;
            try { audioManager.setMode(AudioManager.MODE_NORMAL); } catch (Exception ignored) { }
            refreshBluetoothAudioButton();
            updateStatus("BLUETOOTH ROUTING COULD NOT BE STARTED. NORMAL PHONE AUDIO WILL BE USED.");
        }
    }

    private void disableBluetoothAudio() {
        try {
            if (audioManager != null) {
                audioManager.setBluetoothScoOn(false);
                audioManager.stopBluetoothSco();
                audioManager.setMode(AudioManager.MODE_NORMAL);
            }
        } catch (Exception ignored) { }
        bluetoothAudioEnabled = false;
        bluetoothScoConnected = false;
        refreshBluetoothAudioButton();
    }

    private void registerBluetoothScoReceiver() {
        if (bluetoothScoReceiver != null) return;
        bluetoothScoReceiver = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                if (intent == null) return;
                if (BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED.equals(intent.getAction())) {
                    int connectionState = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, BluetoothProfile.STATE_DISCONNECTED);
                    if (bluetoothAudioEnabled && connectionState == BluetoothProfile.STATE_CONNECTED && audioManager != null) {
                        try {
                            audioManager.setMode(AudioManager.MODE_IN_COMMUNICATION);
                            if (audioManager.isBluetoothScoAvailableOffCall()) audioManager.startBluetoothSco();
                        } catch (Exception ignored) { }
                    }
                    return;
                }
                if (!AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED.equals(intent.getAction())) return;
                int state = intent.getIntExtra(AudioManager.EXTRA_SCO_AUDIO_STATE, AudioManager.SCO_AUDIO_STATE_ERROR);
                if (state == AudioManager.SCO_AUDIO_STATE_CONNECTED) {
                    bluetoothScoConnected = true;
                    if (audioManager != null) audioManager.setBluetoothScoOn(true);
                    refreshBluetoothAudioButton();
                    updateStatus("BLUETOOTH HEADSET AUDIO CONNECTED.");
                } else if (state == AudioManager.SCO_AUDIO_STATE_DISCONNECTED) {
                    bluetoothScoConnected = false;
                    if (bluetoothAudioEnabled && audioManager != null) {
                        try {
                            audioManager.setBluetoothScoOn(false);
                            audioManager.setMode(AudioManager.MODE_NORMAL);
                        } catch (Exception ignored) { }
                        refreshBluetoothAudioButton();
                        updateStatus("BLUETOOTH AUDIO DISCONNECTED. USING PHONE AUDIO.");
                    }
                }
            }
        };
        IntentFilter filter = new IntentFilter(AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED);
        filter.addAction(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(bluetoothScoReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(bluetoothScoReceiver, filter);
        }
    }

    private void refreshBluetoothAudioButton() {
        if (bluetoothAudioButton != null) {
            if (!bluetoothAudioEnabled) {
                bluetoothAudioButton.setText("BLUETOOTH VOICE: OFF • TAP TO TURN ON");
            } else if (bluetoothScoConnected) {
                bluetoothAudioButton.setText("BLUETOOTH HEADSET CONNECTED • TAP TO TURN OFF");
            } else {
                bluetoothAudioButton.setText("BLUETOOTH VOICE ON • PHONE AUDIO ACTIVE");
            }
        }
    }

    private void requestDefaultPhoneRole() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            updateStatus("DEFAULT PHONE APP ROLE REQUIRES ANDROID 10 OR NEWER.");
            return;
        }
        RoleManager roleManager = (RoleManager) getSystemService(ROLE_SERVICE);
        if (roleManager == null || !roleManager.isRoleAvailable(RoleManager.ROLE_DIALER)) {
            updateStatus("DEFAULT PHONE APP ROLE IS NOT AVAILABLE ON THIS DEVICE.");
            return;
        }
        if (roleManager.isRoleHeld(RoleManager.ROLE_DIALER)) {
            updateStatus("JARVIS IS ALREADY THE DEFAULT PHONE APP.");
            refreshDefaultPhoneButton();
            return;
        }
        startActivityForResult(roleManager.createRequestRoleIntent(RoleManager.ROLE_DIALER), 31);
    }

    private void refreshDefaultPhoneButton() {
        if (defaultPhoneButton == null) return;
        boolean held = false;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            RoleManager manager = (RoleManager) getSystemService(ROLE_SERVICE);
            held = manager != null && manager.isRoleHeld(RoleManager.ROLE_DIALER);
        }
        defaultPhoneButton.setText(held
                ? "JARVIS IS DEFAULT PHONE APP"
                : "SET JARVIS AS DEFAULT PHONE APP");
    }

    private void toggleCallMonitor() {
        if (callMonitorEnabled) {
            stopCallMonitor();
            updateStatus("CALL STATUS MONITOR OFF.");
            return;
        }
        if (checkSelfPermission(Manifest.permission.READ_PHONE_STATE)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.READ_PHONE_STATE},
                    PHONE_PERMISSION);
            return;
        }
        startCallMonitor();
    }

    private void startCallMonitor() {
        if (telephonyManager == null) {
            speak("આ ફોનમાં call status monitor ઉપલબ્ધ નથી.");
            return;
        }
        if (phoneStateListener == null) {
            phoneStateListener = new PhoneStateListener() {
                @Override
                public void onCallStateChanged(int state, String incomingNumber) {
                    if (state == TelephonyManager.CALL_STATE_RINGING && !ringingAnnounced) {
                        ringingAnnounced = true;
                        speak("ફોન આવે છે. હું અત્યારે ફક્ત કોલ આવ્યાની જાણ કરી શકું છું; સામેની વ્યક્તિ સાથે હજી વાત કરી શકતો નથી.");
                    } else if (state == TelephonyManager.CALL_STATE_IDLE) {
                        ringingAnnounced = false;
                    }
                }
            };
        }
        try {
            telephonyManager.listen(phoneStateListener, PhoneStateListener.LISTEN_CALL_STATE);
            callMonitorEnabled = true;
            refreshCallMonitorButton();
            updateStatus("CALL STATUS MONITOR ON — WHILE JARVIS IS RUNNING.");
        } catch (SecurityException e) {
            speak("કોલની સ્થિતિ જોવા માટે Phone permission જરૂરી છે.");
        }
    }

    private void stopCallMonitor() {
        if (telephonyManager != null && phoneStateListener != null) {
            telephonyManager.listen(phoneStateListener, PhoneStateListener.LISTEN_NONE);
        }
        callMonitorEnabled = false;
        ringingAnnounced = false;
        refreshCallMonitorButton();
    }

    private void refreshCallMonitorButton() {
        if (callMonitorButton != null) {
            callMonitorButton.setText(callMonitorEnabled
                    ? "CALL STATUS MONITOR: ON • TAP TO TURN OFF"
                    : "CALL STATUS MONITOR: OFF • TAP TO TURN ON");
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == AUDIO_PERMISSION) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                listen();
            } else {
                continuousConversationEnabled = false;
                refreshConversationModeButton();
                speak("માઇક્રોફોનની મંજૂરી વગર હું અવાજ સાંભળી શકતો નથી.");
            }
        } else if (requestCode == PHONE_PERMISSION && grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            startCallMonitor();
        } else if (requestCode == PHONE_PERMISSION) {
            updateStatus("PHONE STATE PERMISSION NOT GRANTED.");
        } else if (requestCode == BLUETOOTH_PERMISSION) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                enableBluetoothAudio();
            } else {
                updateStatus("BLUETOOTH PERMISSION NOT GRANTED. NORMAL AUDIO WILL BE USED.");
            }
        } else if (requestCode == CONTACT_PERMISSION) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED
                    && pendingContactMessage != null) {
                String command = pendingContactMessage;
                pendingContactMessage = null;
                resolveContactAndPrepareMessage(command);
            } else {
                pendingContactMessage = null;
                speak("Contacts permission મળ્યું નથી. તમે નંબરથી WhatsApp મેસેજ તૈયાર કરી શકો છો.");
            }
        }
    }

    private void submitTypedCommand() {
        String value = commandInput.getText().toString().trim();
        if (!value.isEmpty()) {
            commandInput.setText("");
            handleCommand(value);
        }
    }

    private View infoPanel(String heading, String value) {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER);

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF0B2035);
        bg.setCornerRadius(dp(10));
        bg.setStroke(dp(1), 0xFF1A7898);
        panel.setBackground(bg);

        TextView top = new TextView(this);
        top.setText(heading);
        top.setTextSize(10);
        top.setTextColor(0xFF78AFCB);

        TextView bottom = new TextView(this);
        bottom.setText(value);
        bottom.setTextSize(14);
        bottom.setTypeface(null, Typeface.BOLD);
        bottom.setTextColor(0xFF72E7FF);

        panel.addView(top);
        panel.addView(bottom);
        return panel;
    }

    private void styleActionButton(Button button) {
        button.setTextColor(0xFF061426);
        button.setBackgroundTintList(
                android.content.res.ColorStateList.valueOf(0xFF72E7FF));
        button.setAllCaps(true);
    }

    private LinearLayout.LayoutParams full() {
        return new LinearLayout.LayoutParams(-1, -2);
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void setVoiceLanguage() {
        if (ttsReady && tts != null) {
            int result = tts.setLanguage(Locale.forLanguageTag(localeTag));
            tts.setSpeechRate(0.90f);
            tts.setPitch(0.82f);
            if (result == TextToSpeech.LANG_MISSING_DATA
                    || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                updateStatus("SELECTED TTS LANGUAGE IS NOT INSTALLED.");
            }
        }
    }

    private void updateStatus(String text) {
        if (status != null) status.setText("JARVIS • " + text);
    }

    private void addLine(String who, String text) {
        if (transcript != null) {
            transcript.append("\n\n" + who + ": " + text);
        }
    }

    private void speakLocalized(String gujarati, String hindi, String english) {
        if (localeTag != null && localeTag.toLowerCase(Locale.ROOT).startsWith("hi")) {
            speak(hindi);
        } else if (localeTag != null && localeTag.toLowerCase(Locale.ROOT).startsWith("en")) {
            speak(english);
        } else {
            speak(gujarati);
        }
    }

    private void speak(String text) {
        updateStatus("RESPONSE READY");
        addLine("JARVIS", text);
        if (ttsReady && tts != null) {
            if (bluetoothScoConnected) {
                Bundle audioParams = new Bundle();
                audioParams.putInt(TextToSpeech.Engine.KEY_PARAM_STREAM,
                        AudioManager.STREAM_VOICE_CALL);
                tts.speak(text, TextToSpeech.QUEUE_FLUSH, audioParams, "JARVIS_REPLY");
            } else {
                tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "JARVIS_REPLY");
            }
        }
    }

    private void listen() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(
                    new String[]{Manifest.permission.RECORD_AUDIO},
                    AUDIO_PERMISSION);
            return;
        }

        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, localeTag);
        intent.putExtra(RecognizerIntent.EXTRA_PROMPT, promptForLanguage());

        try {
            startActivityForResult(intent, SPEECH_REQUEST);
        } catch (Exception e) {
            continuousConversationEnabled = false;
            refreshConversationModeButton();
            speak("આ ફોનમાં speech recognition service ઉપલબ્ધ નથી.");
        }
    }

    private String promptForLanguage() {
        return "JARVIS is listening. Speak in the selected language.";
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);

        if (request == 31) {
            refreshDefaultPhoneButton();
            updateStatus(result == RESULT_OK
                    ? "JARVIS IS NOW THE DEFAULT PHONE APP."
                    : "DEFAULT PHONE APP SELECTION WAS NOT CHANGED.");
            return;
        }

        if (request == SPEECH_REQUEST && result == RESULT_OK && data != null) {
            ArrayList<String> matches =
                    data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);

            if (matches != null && !matches.isEmpty()) {
                handleCommand(matches.get(0));
            } else {
                updateStatus("PLEASE TRY SPEAKING AGAIN.");
                if (continuousConversationEnabled) listen();
            }
        } else if (request == SPEECH_REQUEST && continuousConversationEnabled) {
            continuousConversationEnabled = false;
            refreshConversationModeButton();
            updateStatus("CONTINUOUS CONVERSATION STOPPED.");
        }
    }

    private void handleCommand(String raw) {
        clearPendingMessageSend();
        String q = raw.toLowerCase(Locale.ROOT).trim();
        addLine("YOU", raw);

        if (containsAny(q, "stop listening", "stop conversation", "સતત સાંભળવાનું બંધ",
                "સાંભળવાનું બંધ કર", "सुनना बंद करो", "बातचीत बंद करो")) {
            continuousConversationEnabled = false;
            refreshConversationModeButton();
            speakLocalized("સતત સાંભળવાનું બંધ કર્યું.", "लगातार सुनना बंद कर दिया।", "Continuous conversation is off.");

        } else if (trySmartReplyToLastNotification(raw)) {
            // Explicit smart-reply command: AI drafts one reply and a notification action sends it.

        } else if (tryReplyToLastNotification(raw)) {
            // Explicit direct reply command handled through the latest visible notification action.

        } else if (containsAny(q, "નોટિફિકેશન સમજાવ", "મેસેજનો અર્થ સમજાવ",
                "explain notifications", "explain my notifications", "समझाओ नोटिफिकेशन",
                "मैसेज का मतलब समझाओ")) {
            explainQueuedNotifications();

        } else if (containsAny(q, "નોટિફિકેશન વાંચ", "મેસેજ વાંચ", "સૂચના વાંચ",
                "read notifications", "read my notifications", "read messages",
                "notification read", "नोटिफिकेशन पढ़", "मैसेज पढ़")) {
            readQueuedNotifications();

        } else if (containsAny(q, "સમય", "વખત", "time", "समय", "वक्त")) {
            String now = new SimpleDateFormat("hh:mm a",
                    Locale.forLanguageTag(localeTag)).format(new Date());
            speakLocalized("હમણાં સમય " + now + " છે.",
                    "अभी समय " + now + " है।", "The time is " + now + ".");

        } else if (containsAny(q, "તારીખ", "date", "दिनांक", "तारीख")) {
            String today = new SimpleDateFormat("dd MMMM yyyy",
                    Locale.forLanguageTag(localeTag)).format(new Date());
            speakLocalized("આજની તારીખ " + today + " છે.",
                    "आज की तारीख " + today + " है।", "Today's date is " + today + ".");

        } else if (containsAny(q, "બેટરી", "battery", "बैटरी")) {
            BatteryManager bm = (BatteryManager) getSystemService(BATTERY_SERVICE);
            int level = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
            speakLocalized("બેટરી " + level + " ટકા છે.",
                    "बैटरी " + level + " प्रतिशत है।", "Battery is at " + level + " percent.");

        } else if (tryOpenPrefilledMessage(raw)) {
            // Explicit send command is armed for the one-shot accessibility sender.

        } else if (containsAny(q, "યુટ્યુબ", "youtube")) {
            openPackage("com.google.android.youtube", "YouTube");

        } else if (containsAny(q, "વોટ્સએપ", "whatsapp")) {
            openPackage("com.whatsapp", "WhatsApp");

        } else if (containsAny(q, "ક્રોમ", "chrome", "browser")) {
            openPackage("com.android.chrome", "Chrome");

        } else if (containsAny(q, "મેપ", "maps", "નકશો")) {
            openPackage("com.google.android.apps.maps", "Maps");

        } else if (containsAny(q, "વાઇફાઇ", "wifi", "wi-fi", "વાયફાય")) {
            openSettings(android.provider.Settings.ACTION_WIFI_SETTINGS, "Wi-Fi settings");

        } else if (containsAny(q, "બ્લૂટૂથ", "bluetooth")) {
            openSettings(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS, "Bluetooth settings");

        } else if (containsAny(q, "બ્રાઇટનેસ", "brightness", "સ્ક્રીન લાઇટ")) {
            openSettings(android.provider.Settings.ACTION_DISPLAY_SETTINGS, "Display settings");

        } else if (containsAny(q, "સાઉન્ડ સેટિંગ", "sound settings", "volume settings")) {
            openSettings(android.provider.Settings.ACTION_SOUND_SETTINGS, "Sound settings");

        } else if (containsAny(q, "વોલ્યુમ વધારો", "volume up", "આવાજ વધારો", "आवाज़ बढ़ाओ", "वॉल्यूम बढ़ाओ")) {
            AudioManager audio = (AudioManager) getSystemService(AUDIO_SERVICE);
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI);
            speakLocalized("મીડિયા વોલ્યુમ વધાર્યું.", "मीडिया वॉल्यूम बढ़ा दिया।", "Media volume increased.");

        } else if (containsAny(q, "વોલ્યુમ ઘટાડો", "volume down", "આવાજ ઓછો", "आवाज़ कम करो", "वॉल्यूम कम करो")) {
            AudioManager audio = (AudioManager) getSystemService(AUDIO_SERVICE);
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI);
            speakLocalized("મીડિયા વોલ્યુમ ઘટાડ્યું.", "मीडिया वॉल्यूम कम कर दिया।", "Media volume decreased.");

        } else if (containsAny(q, "એરપ્લેન મોડ", "airplane mode", "flight mode")) {
            openSettings(android.provider.Settings.ACTION_AIRPLANE_MODE_SETTINGS, "Airplane mode settings");

        } else if (containsAny(q, "લોકેશન સેટિંગ", "location settings", "gps settings")) {
            openSettings(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS, "Location settings");

        } else if (containsAny(q, "બેટરી સેટિંગ", "battery settings", "battery saver")) {
            openSettings(android.provider.Settings.ACTION_BATTERY_SAVER_SETTINGS, "Battery settings");

        } else if (containsAny(q, "અલાર્મ", "alarm", "જાગવાનો સમય")) {
            Intent alarm = new Intent(AlarmClock.ACTION_SHOW_ALARMS);
            launchIntentSafely(alarm, "Clock / alarms");

        } else if (containsAny(q, "કેમેરા", "camera", "ફોટો લો", "take a photo")) {
            Intent camera = new Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE);
            launchIntentSafely(camera, "Camera");

        } else if (containsAny(q, "મેસેજ", "sms", "ટેક્સ્ટ મોકલો", "send a text")) {
            Intent sms = new Intent(Intent.ACTION_MAIN);
            sms.addCategory(Intent.CATEGORY_APP_MESSAGING);
            launchIntentSafely(sms, "Messaging app");

        } else if (containsAny(q, "સેટિંગ", "settings", "सेटिंग")) {
            openSettings(android.provider.Settings.ACTION_SETTINGS, "Settings");

        } else if (containsAny(q, "કોલ", "ફોન કરો", "call", "कॉल", "dial")) {
            speakLocalized("ફોન ડાયલર ખોલું છું. નંબર ચકાસીને તમે જાતે કોલ કરો.",
                    "फोन डायलर खोल रहा हूँ। नंबर जाँचकर आप कॉल करें।",
                    "Opening the phone dialer. Check the number and place the call yourself.");
            startActivity(new Intent(Intent.ACTION_DIAL, Uri.parse("tel:")));

        } else if (containsAny(q, "હેલો", "નમસ્તે", "hello",
                "નમસ્કાર", "नमस्ते", "हेलो") || q.equals("hi")) {
            speakLocalized("હા, બોલો. હું સાંભળું છું.", "जी, बोलिए। मैं सुन रहा हूँ।", "Yes, go ahead. I'm listening.");

        } else if (containsAny(q, "jarvis", "જાર્વિસ", "जार्विस")) {
            speakLocalized("હા, બોલો.", "जी, बोलिए।", "Yes, go ahead.");
        } else if (tryOpenInstalledApp(raw)) {
            // Generic installed-app launcher handled locally.
        } else {
            askAI(raw);
        }
    }


    /**
     * Opens the selected WhatsApp, default SMS, or Telegram conversation with the spoken text prefilled.
     * Supported forms:
     *   WhatsApp message to +919876543210 saying I will call later
     *   SMS to +919876543210 saying I will call later
     *   WhatsApp મેસેજ +919876543210 ને કે હું પછી ફોન કરીશ
     * A one-shot Accessibility action may press Send only after this explicit user command,
     * only in the selected messaging package, and only when the visible draft exactly matches.
     */
    private void clearPendingMessageSend() {
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                .putBoolean("message_send_armed", false)
                .remove("message_send_package").remove("message_send_text")
                .remove("message_send_created_at").remove("message_send_recipient").apply();
    }

    private boolean armOneShotMessageSend(String packageName, String message, String recipientPhone) {
        String recipientDigits = recipientPhone == null ? "" : recipientPhone.replaceAll("[^0-9]", "");
        if (!isMessageAccessibilityEnabled() || packageName == null || packageName.trim().isEmpty()
                || message == null || message.trim().isEmpty()
                || recipientDigits.length() < 8 || recipientDigits.length() > 15) return false;
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                .putBoolean("message_send_armed", true)
                .putString("message_send_package", packageName)
                .putString("message_send_text", message.trim())
                .putString("message_send_recipient", recipientDigits)
                .putLong("message_send_created_at", System.currentTimeMillis())
                .apply();
        return true;
    }

    private boolean isMessageAccessibilityEnabled() {
        String enabled = Settings.Secure.getString(getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (enabled == null || enabled.isEmpty()) return false;
        String target = new android.content.ComponentName(this,
                JarvisMessageAccessibilityService.class).flattenToString();
        for (String component : enabled.split(":")) {
            if (target.equalsIgnoreCase(component)) return true;
        }
        return false;
    }

    private void refreshMessageAccessibilityButton() {
        if (messageAccessibilityButton == null) return;
        messageAccessibilityButton.setText(isMessageAccessibilityEnabled()
                ? "MESSAGE SENDING ACCESS: ON • TAP FOR SETTINGS"
                : "ENABLE JARVIS MESSAGE SENDING ACCESS");
    }

    private void openMessageAccessibilitySettings() {
        try {
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            speak("Accessibility settings ખોલું છું. Installed services માં JARVIS Message Sender ચાલુ કરજો.");
        } catch (Exception e) {
            speak("આ ફોનમાં Accessibility settings ખોલી શકાતું નથી.");
        }
    }

    private boolean tryOpenPrefilledMessage(String raw) {
        clearPendingMessageSend();
        String text = raw == null ? "" : raw.trim();
        if (looksLikeNamedMessage(text)) {
            if (checkSelfPermission(Manifest.permission.READ_CONTACTS)
                    != PackageManager.PERMISSION_GRANTED) {
                pendingContactMessage = text;
                requestPermissions(new String[]{Manifest.permission.READ_CONTACTS}, CONTACT_PERMISSION);
            } else {
                resolveContactAndPrepareMessage(text);
            }
            return true;
        }
        java.util.regex.Pattern pattern = java.util.regex.Pattern.compile(
                "(?iu)^(whatsapp|વોટ્સએપ|sms|ટેક્સ્ટ|telegram|ટેલિગ્રામ)\\s+(?:message|મેસેજ)?\\s*(?:to|ને)?\\s*([+0-9][0-9+() .-]{7,})\\s+(?:saying|કે|લખો?|લખી|મોકલ કે)\\s+(.+)$");
        java.util.regex.Matcher matcher = pattern.matcher(text);
        if (!matcher.matches()) {
            // Gujarati order: "વોટ્સએપ 9876543210 ને મેસેજ મોકલ કે ..."
            pattern = java.util.regex.Pattern.compile(
                    "(?iu)^(whatsapp|વોટ્સએપ|sms|ટેક્સ્ટ|telegram|ટેલિગ્રામ)\\s+([+0-9][0-9+() .-]{7,})\\s+ને\\s+(?:મેસેજ|ટેક્સ્ટ)\\s+(?:મોકલ\\s+કે|લખો)\\s+(.+)$");
            matcher = pattern.matcher(text);
            if (!matcher.matches()) return false;
        }

        String service = matcher.group(1).toLowerCase(Locale.ROOT);
        String phone = matcher.group(2).replaceAll("[^0-9+]", "");
        String body = matcher.group(3).trim();
        String digits = phone.replace("+", "");
        if (digits.length() < 8 || digits.length() > 15 || body.isEmpty()) {
            speak("નંબર અથવા મેસેજ બરાબર સમજાયો નથી. ફરીથી કહો.");
            return true;
        }

        try {
            boolean autoSendArmed;
            if (service.contains("sms") || service.contains("ટેક્સ્ટ")) {
                String smsPackage = android.provider.Telephony.Sms.getDefaultSmsPackage(this);
                autoSendArmed = armOneShotMessageSend(smsPackage, body, phone);
                Uri uri = Uri.parse("smsto:" + Uri.encode(phone));
                Intent intent = new Intent(Intent.ACTION_SENDTO, uri);
                intent.putExtra("sms_body", body);
                startActivity(intent);
            } else if (service.contains("telegram") || service.contains("ટેલિગ્રામ")) {
                autoSendArmed = armOneShotMessageSend("org.telegram.messenger", body, phone);
                String encoded = URLEncoder.encode(body, "UTF-8");
                Intent intent = new Intent(Intent.ACTION_VIEW,
                        Uri.parse("tg://resolve?phone=" + digits + "&text=" + encoded));
                intent.setPackage("org.telegram.messenger");
                startActivity(intent);
            } else {
                autoSendArmed = armOneShotMessageSend("com.whatsapp", body, phone);
                String encoded = URLEncoder.encode(body, "UTF-8");
                Uri uri = Uri.parse("https://wa.me/" + digits + "?text=" + encoded);
                Intent intent = new Intent(Intent.ACTION_VIEW, uri);
                intent.setPackage("com.whatsapp");
                startActivity(intent);
            }
            if (autoSendArmed) {
                speak("તારો મોકલવાનો આદેશ મળ્યો. મેસેજનું લખાણ બરાબર મેળ ખાતાં JARVIS Send દબાવવાનો પ્રયાસ કરશે.");
            } else {
                speak("મેસેજ તૈયાર કર્યો છે. JARVIS દ્વારા Send કરવા પહેલાં Accessibility settings માં JARVIS Message Sender ચાલુ કર; નહીં તો તારે જાતે Send દબાવવું પડશે.");
            }
        } catch (Exception e) {
            clearPendingMessageSend();
            speak("મેસેજ એપ ખોલી શકાઈ નથી. એપ ઇન્સ્ટોલ છે કે નહીં તપાસો.");
        }
        return true;
    }

    private boolean looksLikeNamedMessage(String text) {
        return text.matches("(?iu)^(whatsapp|વોટ્સએપ|sms|ટેક્સ્ટ|telegram|ટેલિગ્રામ)\\s+(?:message\\s+to\\s+|to\\s+|મેસેજ\\s+)?[\\p{L}][\\p{L} .'-]{1,45}\\s+(?:ને\\s+મેસેજ\\s+મોકલ\\s+કે|ને\\s+કહે\\s+કે|saying|ને\\s+ટેક્સ્ટ\\s+મોકલ\\s+કે)\\s+.+$")
                || text.matches("(?iu)^(whatsapp|વોટ્સએપ|sms|ટેક્સ્ટ|telegram|ટેલિગ્રામ)\\s+(?:મેસેજ\\s+)?[\\p{L}][\\p{L} .'-]{1,45}\\s+ને\\s+(?:મેસેજ|ટેક્સ્ટ)\\s+(?:મોકલ\\s+કે|લખો)\\s+.+$");
    }

    private void resolveContactAndPrepareMessage(String raw) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                "(?iu)^(whatsapp|વોટ્સએપ|sms|ટેક્સ્ટ|telegram|ટેલિગ્રામ)\\s+(?:message\\s+to\\s+|to\\s+|મેસેજ\\s+)?([\\p{L}][\\p{L} .'-]{1,45}?)\\s+(?:ને\\s+મેસેજ\\s+મોકલ\\s+કે|ને\\s+કહે\\s+કે|saying|ને\\s+મેસેજ\\s+લખો|ને\\s+ટેક્સ્ટ\\s+મોકલ\\s+કે)\\s+(.+)$").matcher(raw.trim());
        if (!m.matches()) { speak("કોન્ટેક્ટનું નામ અથવા મેસેજ સમજાયો નથી. ફરીથી કહો."); return; }
        final String service = m.group(1).toLowerCase(Locale.ROOT);
        final String contactName = m.group(2).trim();
        final String body = m.group(3).trim();
        java.util.ArrayList<String> labels = new java.util.ArrayList<>();
        java.util.ArrayList<String> numbers = new java.util.ArrayList<>();
        Cursor cursor = null;
        try {
            cursor = getContentResolver().query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    new String[]{ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                            ContactsContract.CommonDataKinds.Phone.NUMBER},
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " LIKE ?",
                    new String[]{"%" + contactName + "%"},
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC");
            if (cursor != null) while (cursor.moveToNext()) {
                String name = cursor.getString(0);
                String number = cursor.getString(1);
                if (number != null && !numbers.contains(number)) {
                    labels.add(name + " — " + number);
                    numbers.add(number);
                }
            }
        } catch (Exception e) {
            speak("ફોનના Contacts વાંચી શક્યા નથી.");
            return;
        } finally { if (cursor != null) cursor.close(); }
        if (numbers.isEmpty()) { speak(contactName + " નામનો નંબર Contactsમાં મળ્યો નથી."); return; }
        if (numbers.size() == 1) {
            openMessageComposer(service, numbers.get(0), body, contactName);
            return;
        }
        new AlertDialog.Builder(this).setTitle("Choose contact")
                .setItems(labels.toArray(new String[0]), (dialog, which) ->
                        openMessageComposer(service, numbers.get(which), body, labels.get(which)))
                .setNegativeButton("Cancel", null).show();
    }

    private void openWhatsAppComposer(String rawNumber, String body, String name) {
        openMessageComposer("whatsapp", rawNumber, body, name);
    }

    private void openMessageComposer(String service, String rawNumber, String body, String name) {
        String phone = rawNumber.replaceAll("[^0-9+]", "");
        String digits = phone.replace("+", "");
        if (digits.length() < 8 || digits.length() > 15) {
            speak("કોન્ટેક્ટનો ફોન નંબર યોગ્ય નથી."); return;
        }
        try {
            Intent intent;
            boolean autoSendArmed;
            if (service.contains("sms") || service.contains("ટેક્સ્ટ")) {
                String smsPackage = android.provider.Telephony.Sms.getDefaultSmsPackage(this);
                autoSendArmed = armOneShotMessageSend(smsPackage, body, phone);
                intent = new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(phone)));
                intent.putExtra("sms_body", body);
            } else if (service.contains("telegram") || service.contains("ટેલિગ્રામ")) {
                autoSendArmed = armOneShotMessageSend("org.telegram.messenger", body, phone);
                String encoded = URLEncoder.encode(body, "UTF-8");
                intent = new Intent(Intent.ACTION_VIEW, Uri.parse("tg://resolve?phone=" + digits + "&text=" + encoded));
                intent.setPackage("org.telegram.messenger");
            } else {
                autoSendArmed = armOneShotMessageSend("com.whatsapp", body, phone);
                String encoded = URLEncoder.encode(body, "UTF-8");
                intent = new Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/" + digits + "?text=" + encoded));
                intent.setPackage("com.whatsapp");
            }
            startActivity(intent);
            if (autoSendArmed) {
                speak(name + " ને મેસેજ મોકલવાનો આદેશ મળ્યો. લખાણ મેળ ખાતાં JARVIS Send દબાવવાનો પ્રયાસ કરશે.");
            } else {
                speak(name + " માટે મેસેજ તૈયાર છે. JARVIS Send માટે Accessibility મંજૂરી ચાલુ કર અથવા જાતે Send દબાવ.");
            }
        } catch (Exception e) {
            clearPendingMessageSend();
            speak("પસંદ કરેલી મેસેજ એપ ખોલી શકાતી નથી.");
        }
    }

    private String getSupabasePublishableKey() {
        String saved = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .getString("supabase_publishable_key", "").trim();
        if (isSafePublicKey(saved)) return saved;
        return isSafePublicKey(SUPABASE_PUBLISHABLE_KEY) ? SUPABASE_PUBLISHABLE_KEY : "";
    }

    private boolean isSafePublicKey(String value) {
        if (value == null || value.trim().isEmpty()) return false;
        if (value.startsWith("sb_publishable_")) return true;
        try {
            String[] parts = value.split("\\.");
            if (parts.length != 3) return false;
            byte[] decoded = android.util.Base64.decode(parts[1], android.util.Base64.URL_SAFE
                    | android.util.Base64.NO_WRAP | android.util.Base64.NO_PADDING);
            JSONObject payload = new JSONObject(new String(decoded, StandardCharsets.UTF_8));
            return "anon".equals(payload.optString("role", ""));
        } catch (Exception ignored) { return false; }
    }

    private void saveSupabasePublishableKey() {
        String value = supabaseKeyInput == null ? "" : supabaseKeyInput.getText().toString().trim();
        if (!isSafePublicKey(value)) {
            speak("અહીં ફક્ત Supabase Publishable Key અથવા જૂની anon public key મૂકો. service-role key ક્યારેય ન મૂકશો.");
            return;
        }
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                .putString("supabase_publishable_key", value).apply();
        if (supabaseKeyInput != null) supabaseKeyInput.setText("");
        speak("AI connection key આ ફોનમાં સાચવી છે.");
    }

    private void askAI(String message) {
        askAI(message, null);
    }

    private void askAI(String message, AiReplyCallback replyCallback) {
        final String publishableKey = getSupabasePublishableKey();
        if (publishableKey.startsWith("PASTE_") || publishableKey.trim().isEmpty()) {
            speak("AI connection key સેટ નથી. પહેલાં Supabase Publishable Key અહીં સાચવો.");
            return;
        }

        updateStatus("CONNECTING TO JARVIS AI...");
        aiExecutor.execute(() -> {
            HttpURLConnection connection = null;
            try {
                JSONObject payload = new JSONObject();
                JSONArray messages = new JSONArray();

                JSONObject systemMessage = new JSONObject();
                systemMessage.put("role", "system");
                systemMessage.put("content",
                        "You are JARVIS, a helpful, natural, respectful personal AI assistant. "
                        + "Speak naturally and conversationally, with warmth and common sense, not like a form, "
                        + "script, or robot. Do not pretend to be a human; if asked, clearly say you are an AI assistant. "
                        + "Reply in the language and writing style the user most recently used. If the user writes "
                        + "Gujarati in Latin letters (Roman Gujarati), reply in Roman Gujarati; if they use Gujarati "
                        + "script, reply in Gujarati script. Apply the same style matching to Hindi and other languages. "
                        + "Understand short follow-ups using the recent conversation context; do not ask the user to "
                        + "repeat details already present. Remember preferences and project context only from the "
                        + "messages supplied in this conversation history. Ask a brief clarifying question only when "
                        + "needed. Be honest about uncertainty and never claim you changed phone settings, opened "
                        + "apps, sent messages, or performed actions unless the app actually confirms it. Explain "
                        + "Android permission and security limits clearly. Avoid repetitive greetings and canned "
                        + "phrases. Keep replies concise and friendly unless the user asks for detail.");
                messages.put(systemMessage);

                for (int i = 0; i < conversationHistory.length(); i++) {
                    JSONObject item = conversationHistory.optJSONObject(i);
                    if (item != null) messages.put(item);
                }

                JSONObject userMessage = new JSONObject();
                userMessage.put("role", "user");
                userMessage.put("content", message);
                messages.put(userMessage);
                payload.put("messages", messages);

                URL url = new URL(AI_URL);
                connection = (HttpURLConnection) url.openConnection();
                connection.setRequestMethod("POST");
                connection.setConnectTimeout(20000);
                connection.setReadTimeout(30000);
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json");
                connection.setRequestProperty("apikey", publishableKey);
                connection.setRequestProperty(
                        "Authorization", "Bearer " + publishableKey);

                byte[] body = payload.toString().getBytes(StandardCharsets.UTF_8);
                connection.setFixedLengthStreamingMode(body.length);
                try (OutputStream output = connection.getOutputStream()) {
                    output.write(body);
                }

                int code = connection.getResponseCode();
                InputStream stream = (code >= 200 && code < 300)
                        ? connection.getInputStream() : connection.getErrorStream();

                StringBuilder response = new StringBuilder();
                if (stream != null) {
                    try (BufferedReader reader = new BufferedReader(
                            new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                        String line;
                        while ((line = reader.readLine()) != null) response.append(line);
                    }
                }

                if (code < 200 || code >= 300) {
                    throw new Exception("HTTP " + code + ": " + response);
                }

                JSONObject result = new JSONObject(response.toString());
                String answer = result.optString("reply", "").trim();
                if (answer.isEmpty()) throw new Exception("AI reply field is empty.");

                conversationHistory.put(userMessage);
                JSONObject assistantMessage = new JSONObject();
                assistantMessage.put("role", "assistant");
                assistantMessage.put("content", answer);
                conversationHistory.put(assistantMessage);
                trimAndSaveConversationHistory();

                final String finalAnswer = answer;
                runOnUiThread(() -> {
                    if (replyCallback != null) replyCallback.onReplyGenerated(finalAnswer);
                    else speak(finalAnswer);
                });

            } catch (Exception e) {
                final String error = e.getMessage() == null
                        ? "Unknown connection error" : e.getMessage();
                runOnUiThread(() -> {
                    updateStatus("AI CONNECTION FAILED.");
                    if (replyCallback != null) {
                        speak("AI જવાબ તૈયાર કરી શક્યું નથી. કોઈ મેસેજ મોકલ્યો નથી.");
                    } else {
                        addLine("SYSTEM", error);
                    }
                });
            } finally {
                if (connection != null) connection.disconnect();
            }
        });
    }

    private void loadConversationHistory() {
        try {
            SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
            String saved = prefs.getString(HISTORY_KEY, "[]");
            conversationHistory = new JSONArray(saved);
            trimHistoryInMemory();
        } catch (Exception e) {
            conversationHistory = new JSONArray();
        }
    }

    private void trimHistoryInMemory() {
        JSONArray trimmed = new JSONArray();
        int start = Math.max(0, conversationHistory.length() - MAX_HISTORY_MESSAGES);
        for (int i = start; i < conversationHistory.length(); i++) {
            JSONObject item = conversationHistory.optJSONObject(i);
            if (item != null) trimmed.put(item);
        }
        conversationHistory = trimmed;
    }

    private void trimAndSaveConversationHistory() {
        trimHistoryInMemory();
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                .putString(HISTORY_KEY, conversationHistory.toString())
                .apply();
    }

    private void clearConversationHistory() {
        conversationHistory = new JSONArray();
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                .remove(HISTORY_KEY).apply();
        if (transcript != null) transcript.setText("JARVIS: Conversation memory cleared.");
        speak("Conversation memory cleared.");
    }

    private boolean containsAny(String value, String... words) {
        if (value == null) return false;
        for (String word : words) {
            if (word == null || word.isEmpty()) continue;
            boolean latin = word.matches("(?s).*[A-Za-z].*");
            if (latin) {
                if (java.util.regex.Pattern.compile("(?iu)(?:^|[^\\p{L}0-9_])"
                        + java.util.regex.Pattern.quote(word) + "(?:$|[^\\p{L}0-9_])")
                        .matcher(value).find()) return true;
            } else if (value.contains(word)) {
                return true;
            }
        }
        return false;
    }

    private boolean tryOpenInstalledApp(String raw) {
        if (raw == null) return false;
        String command = raw.trim();
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile(
                "(?iu)^open\\s+(?:app\\s+)?(.+)$|^(.+?)\\s+(?:open|ખોલો|ઓપન\\s+કરો|खोलो)$").matcher(command);
        if (!matcher.matches()) return false;
        String target = matcher.group(1) != null ? matcher.group(1).trim() : matcher.group(2).trim();
        if (target.isEmpty()) return false;

        Intent launcher = new Intent(Intent.ACTION_MAIN);
        launcher.addCategory(Intent.CATEGORY_LAUNCHER);
        java.util.List<android.content.pm.ResolveInfo> activities =
                getPackageManager().queryIntentActivities(launcher, 0);
        java.util.LinkedHashMap<String, String> matches = new java.util.LinkedHashMap<>();
        String normalizedTarget = target.toLowerCase(Locale.ROOT).replaceAll("\\s+", "");
        for (android.content.pm.ResolveInfo info : activities) {
            if (info.activityInfo == null) continue;
            String packageName = info.activityInfo.packageName;
            String label = info.loadLabel(getPackageManager()).toString();
            String normalizedLabel = label.toLowerCase(Locale.ROOT).replaceAll("\\s+", "");
            if (normalizedLabel.equals(normalizedTarget)
                    || normalizedLabel.startsWith(normalizedTarget)
                    || normalizedLabel.contains(normalizedTarget)) {
                matches.put(packageName, label);
            }
        }
        if (matches.isEmpty()) {
            speakLocalized(target + " નામની એપ મળી નથી.", target + " नाम का ऐप नहीं मिला।",
                    "I couldn't find an app named " + target + ".");
            return true;
        }
        java.util.ArrayList<String> packages = new java.util.ArrayList<>(matches.keySet());
        java.util.ArrayList<String> labels = new java.util.ArrayList<>(matches.values());
        if (packages.size() == 1) {
            openPackage(packages.get(0), labels.get(0));
            return true;
        }
        new AlertDialog.Builder(this).setTitle("Choose app")
                .setItems(labels.toArray(new String[0]), (dialog, which) -> openPackage(packages.get(which), labels.get(which)))
                .setNegativeButton("Cancel", null).show();
        return true;
    }

    private void openPackage(String packageName, String label) {
        Intent launch = getPackageManager().getLaunchIntentForPackage(packageName);
        if (launch != null) {
            speakLocalized(label + " ખોલું છું.", label + " खोल रहा हूँ।", "Opening " + label + ".");
            startActivity(launch);
        } else {
            speakLocalized(label + " તમારા ફોનમાં ઇન્સ્ટોલ નથી.", label + " आपके फोन में इंस्टॉल नहीं है।", label + " is not installed on this phone.");
        }
    }


    private void openSettings(String action, String label) {
        Intent intent = new Intent(action);
        launchIntentSafely(intent, label);
    }

    private void launchIntentSafely(Intent intent, String label) {
        try {
            if (intent.resolveActivity(getPackageManager()) != null) {
                speakLocalized(label + " ખોલું છું.", label + " खोल रहा हूँ।", "Opening " + label + ".");
                startActivity(intent);
            } else {
                speakLocalized(label + " આ ફોનમાં ઉપલબ્ધ નથી.", label + " इस फोन पर उपलब्ध नहीं है।", label + " is not available on this phone.");
            }
        } catch (Exception e) {
            speakLocalized(label + " ખોલી શક્યું નથી.", label + " नहीं खोल पाया।", "Couldn't open " + label + ".");
        }
    }

    private void showHelp() {
        String help = "સમય / time, તારીખ / date, બેટરી / battery, "
                + "YouTube ખોલો, WhatsApp ખોલો, Chrome ખોલો, અથવા 'open Instagram' કહી કોઈ ઇન્સ્ટોલ કરેલી એપ ખોલો. "
                + "Maps, Wi-Fi, Bluetooth, brightness, volume, alarm, camera, "
                + "messages, Settings અને phone dialer ખોલો. "
                + "'read notifications', 'explain notifications', અથવા 'reply to last message saying ...' અથવા 'reply smartly to last message' પણ કહી શકો. "
                + "Volume up/down પણ કહી શકો. બીજા પ્રશ્નો JARVIS AI ને મોકલીશ.";
        speak(help);
    }

    private boolean trySmartReplyToLastNotification(String raw) {
        String text = raw == null ? "" : raw.trim();
        boolean requested = text.matches("(?iu)^(?:reply|respond)(?:\\s+(?:naturally|smartly))?\\s+to\\s+(?:the\\s+)?(?:last|latest)\\s+message$")
                || text.matches("(?iu)^છેલ્લા\\s+(?:મેસેજ|સંદેશ)(?:નો|\\s+નો)\\s+(?:સમજીને|વિચારીને)\\s+જવાબ\\s+(?:મોકલ|આપ)$")
                || text.matches("(?iu)^आखिरी\\s+संदेश\\s+समझकर\\s+जवाब\\s+भेजो$");
        if (!requested) return false;
        if (!getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .getBoolean("notification_announcements_enabled", false) || !isNotificationAccessEnabled()) {
            speak("પહેલાં Notification Read ચાલુ કરીને Notification Access મંજૂર કરો.");
            return true;
        }
        String targetNotificationKey = JarvisNotificationListener.getLatestMessageKey();
        String context = JarvisNotificationListener.getLatestMessageContext(targetNotificationKey);
        if (targetNotificationKey == null || context == null || context.trim().isEmpty()) {
            speak("છેલ્લી નોટિફિકેશનમાં સીધો Reply વિકલ્પ મળ્યો નથી અથવા તે જૂની છે.");
            return true;
        }
        String prompt = "Write one short, natural and polite reply to this incoming message. "
                + "Use the language of the incoming message where possible and the user's selected language "
                + localeTag + ". Keep it under 240 characters. Output only the message text, without quotes or explanation. Do not invent facts, "
                + "make commitments, or reveal private information.\n\n" + context;
        speak("આ મેસેજનું લખાણ AI service સુધી મોકલીને જવાબ તૈયાર કરીશ; પછી મેસેજ એપમાં મોકલવાનો પ્રયાસ કરીશ.");
        askAI(prompt, reply -> {
            if (reply == null || reply.trim().isEmpty() || reply.length() > 500) {
                speak("જવાબ યોગ્ય કદમાં તૈયાર થયો નથી. કોઈ મેસેજ મોકલ્યો નથી.");
            } else if (JarvisNotificationListener.replyToMessageKey(targetNotificationKey, reply)) {
                speak("AI એ જવાબ તૈયાર કર્યો અને મેસેજ એપને મોકલવાનો આદેશ આપ્યો.");
            } else {
                speak("જવાબ તૈયાર થયો, પણ એપે સીધો Reply સ્વીકાર્યો નથી. જવાબ આ રહ્યો: " + reply);
            }
        });
        return true;
    }

    private boolean tryReplyToLastNotification(String raw) {
        String text = raw == null ? "" : raw.trim();
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile(
                "(?iu)^(?:reply|respond)\\s+to\\s+(?:the\\s+)?(?:last|latest)\\s+(?:message|notification)\\s+(?:saying|with|:)\\s*(.+)$|^आखिरी\\s+संदेश\\s+का\\s+जवाब\\s+दो\\s+(.+)$|^last\\s+message\\s+ka\\s+reply\\s+(?:ye|with)\\s+(.+)$").matcher(text);
        if (!matcher.matches()) {
            matcher = java.util.regex.Pattern.compile(
                    "(?iu)^છેલ્લા\\s+(?:મેસેજ|સંદેશ)(?:નો|\\s+નો)\\s+(?:જવાબ\\s+આપ|જવાબ\\s+મોકલ)\\s+(?:કે|આવો)\\s+(.+)$").matcher(text);
        }
        if (!matcher.matches()) return false;
        String reply = null;
        for (int i = 1; i <= matcher.groupCount(); i++) {
            if (matcher.group(i) != null) { reply = matcher.group(i).trim(); break; }
        }
        if (reply == null) reply = "";
        if (reply.isEmpty()) {
            speak("જવાબનો મેસેજ શું મોકલવો છે તે કહો.");
            return true;
        }
        if (!getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .getBoolean("notification_announcements_enabled", false) || !isNotificationAccessEnabled()) {
            speak("પહેલાં Notification Read ચાલુ કરીને Notification Access મંજૂર કરો.");
            return true;
        }
        boolean sent = JarvisNotificationListener.replyToLatestMessage(reply);
        if (sent) {
            speak("જવાબ મોકલવાનો આદેશ મેસેજ એપને આપી દીધો.");
        } else {
            speak("છેલ્લી નોટિફિકેશનમાં ઝડપી Reply વિકલ્પ મળ્યો નથી અથવા તે જૂની છે. આ એપમાં સીધો Reply સપોર્ટ ન હોઈ શકે.");
        }
        return true;
    }

    private void readQueuedNotifications() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        if (!prefs.getBoolean("notification_announcements_enabled", false)) {
            speak("નોટિફિકેશન વાંચવાની સુવિધા બંધ છે. પહેલાં સેટિંગમાં ચાલુ કરો.");
            return;
        }
        if (!isNotificationAccessEnabled()) {
            speak("પહેલાં ફોનના Notification Access સેટિંગમાં JARVIS ને મંજૂરી આપો.");
            openNotificationAccessSettings();
            return;
        }
        try {
            JSONArray items = new JSONArray(prefs.getString("pending_notifications", "[]"));
            if (items.length() == 0) {
                speak("હાલમાં વાંચવા માટે કોઈ નવી નોટિફિકેશન નથી.");
                return;
            }
            StringBuilder summary = new StringBuilder("નવી નોટિફિકેશન્સ. ");
            int start = Math.max(0, items.length() - 8);
            for (int i = start; i < items.length(); i++) {
                JSONObject item = items.optJSONObject(i);
                if (item == null) continue;
                String app = item.optString("app", "એક એપ");
                String title = item.optString("title", "");
                String body = item.optString("text", "");
                summary.append(app).append(" માંથી. ");
                if (!title.isEmpty()) summary.append(title).append(". ");
                if (!body.isEmpty() && !body.equals(title)) summary.append(body).append(". ");
            }
            // Remove only the entries actually included in this spoken batch.
            // Older entries (if any) remain queued for the next explicit request.
            JSONArray remaining = new JSONArray();
            for (int i = 0; i < start; i++) {
                JSONObject item = items.optJSONObject(i);
                if (item != null) remaining.put(item);
            }
            prefs.edit().putString("pending_notifications", remaining.toString()).apply();
            speak(summary.toString());
            updateStatus("READING SAVED NOTIFICATIONS.");
        } catch (Exception e) {
            speak("નોટિફિકેશન વાંચી શક્યો નથી.");
        }
    }

    private void explainQueuedNotifications() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        if (!prefs.getBoolean("notification_announcements_enabled", false)) {
            speak("નોટિફિકેશન વાંચવાની સુવિધા બંધ છે. પહેલાં ચાલુ કરો.");
            return;
        }
        if (!isNotificationAccessEnabled()) {
            speak("પહેલાં Notification Access માં JARVIS ને મંજૂરી આપો.");
            openNotificationAccessSettings();
            return;
        }
        try {
            JSONArray items = new JSONArray(prefs.getString("pending_notifications", "[]"));
            if (items.length() == 0) {
                speak("સમજાવવા માટે કોઈ નવી નોટિફિકેશન નથી.");
                return;
            }
            StringBuilder prompt = new StringBuilder(
                    "Explain these user-requested phone notifications in simple, natural language. "
                    + "Identify the app and sender when visible, summarize what each message means, "
                    + "and suggest a sensible next step only if useful. Do not send or reply to anyone. "
                    + "If information is incomplete, say so.\n\n");
            int start = Math.max(0, items.length() - 8);
            for (int i = start; i < items.length(); i++) {
                JSONObject item = items.optJSONObject(i);
                if (item == null) continue;
                prompt.append("App: ").append(item.optString("app", "Unknown app")).append("\n");
                prompt.append("Sender/title: ").append(item.optString("title", "")).append("\n");
                prompt.append("Visible message: ").append(item.optString("text", "")).append("\n\n");
            }
            speak("તારી વિનંતી પ્રમાણે આ નોટિફિકેશનનું લખાણ સમજાવવા માટે AI service સુધી મોકલીશ.");
            askAI(prompt.toString());
        } catch (Exception e) {
            speak("નોટિફિકેશન સમજાવી શક્યો નથી.");
        }
    }

    private boolean isNotificationAccessEnabled() {
        String enabled = Settings.Secure.getString(getContentResolver(),
                "enabled_notification_listeners");
        if (enabled == null || enabled.isEmpty()) return false;
        for (String component : enabled.split(":")) {
            android.content.ComponentName parsed = android.content.ComponentName.unflattenFromString(component);
            if (parsed != null && getPackageName().equals(parsed.getPackageName())
                    && JarvisNotificationListener.class.getName().equals(parsed.getClassName())) return true;
        }
        return false;
    }

    private void toggleNotificationAnnouncements() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        boolean enabled = !prefs.getBoolean("notification_announcements_enabled", false);
        prefs.edit().putBoolean("notification_announcements_enabled", enabled).apply();
        if (!enabled) {
            // Keep queued notifications. OFF disables manual reading/replies,
            // but must not erase notifications already captured locally.
            JarvisNotificationListener.clearLatestReplyAction();
        }
        refreshNotificationToggle();
        if (enabled) {
            speak("જ્યારે તમે કહેશો ત્યારે નોટિફિકેશન વાંચીશ.");
            updateStatus("MANUAL NOTIFICATION READING ON.");
        } else {
            speak("નોટિફિકેશન વાંચવાનું બંધ કર્યું.");
            updateStatus("MANUAL NOTIFICATION READING OFF.");
        }
    }

    private void refreshNotificationToggle() {
        if (notificationToggle == null) return;
        boolean enabled = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .getBoolean("notification_announcements_enabled", false);
        notificationToggle.setText(enabled
                ? "MANUAL NOTIFICATION READ: ON  •  TAP TO TURN OFF"
                : "MANUAL NOTIFICATION READ: OFF  •  TAP TO TURN ON");
    }

    @Override
    protected void onResume() {
        super.onResume();
        activityResumed = true;
        refreshNotificationToggle();
        refreshMessageAccessibilityButton();
        refreshDefaultPhoneButton();
        refreshBluetoothAudioButton();
    }

    @Override
    protected void onPause() {
        activityResumed = false;
        super.onPause();
    }

    private void openNotificationAccessSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
            updateStatus("ENABLE JARVIS IN NOTIFICATION ACCESS, THEN RETURN.");
        } catch (Exception e) {
            speak("આ ફોનમાં Notification Access સેટિંગ ખોલી શકાતું નથી.");
        }
    }

    @Override
    protected void onDestroy() {
        continuousConversationEnabled = false;
        stopCallMonitor();
        if (bluetoothAudioEnabled) disableBluetoothAudio();
        if (bluetoothScoReceiver != null) {
            try { unregisterReceiver(bluetoothScoReceiver); } catch (Exception ignored) { }
            bluetoothScoReceiver = null;
        }
        if (tts != null) {
            tts.stop();
            tts.shutdown();
        }
        aiExecutor.shutdownNow();
        super.onDestroy();
    }

    private class JarvisCoreView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        JarvisCoreView(Activity activity) {
            super(activity);
            setLayerType(View.LAYER_TYPE_SOFTWARE, null);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);

            float cx = getWidth() / 2f;
            float cy = getHeight() / 2f;
            float radius = Math.min(getWidth(), getHeight()) * 0.34f;

            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(2));
            paint.setColor(0xFF1A7898);
            canvas.drawCircle(cx, cy, radius, paint);

            paint.setStrokeWidth(dp(1));
            paint.setColor(0xFF72E7FF);
            canvas.drawCircle(cx, cy, radius * 0.78f, paint);

            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xFF102F49);
            canvas.drawCircle(cx, cy, radius * 0.58f, paint);

            paint.setColor(0xFF72E7FF);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
            paint.setTextSize(dp(23));
            canvas.drawText("J", cx, cy + dp(8), paint);

            paint.setTextSize(dp(10));
            paint.setColor(0xFFB7F3FF);
            canvas.drawText("SYSTEM ONLINE", cx, cy + radius + dp(25), paint);
        }
    }
}
