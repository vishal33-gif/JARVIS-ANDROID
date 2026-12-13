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
import android.speech.SpeechRecognizer;
import android.speech.RecognitionListener;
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

    private static final int AUDIO_PERMISSION = 11;
    private static final int PHONE_PERMISSION = 12;
    private static final int BLUETOOTH_PERMISSION = 13;
    private static final int CONTACT_PERMISSION = 14;
    private static final int NOTIFICATION_PERMISSION = 15;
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
    private EditText supabaseKeyInput;
    private Spinner language;
    private Spinner voiceSpinner;
    private ArrayList<android.speech.tts.Voice> installedVoices = new ArrayList<>();
    private SpeechRecognizer speechRecognizer;
    private boolean jarvisEnabled = false;
    private boolean settingsVisible = false;
    private Button powerButton;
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
    private boolean aiRequestInProgress = false;
    private int aiRequestGeneration = 0;
    private JSONArray conversationHistory = new JSONArray();
    private java.util.HashMap<String, String> pendingNotificationBatchSnapshots = new java.util.HashMap<>();
    private Runnable pendingSpeechAction;
    private String pendingSpeechActionId = "";
    private static final String PREFS_NAME = "jarvis_memory";
    private static final String HISTORY_KEY = "conversation_history";
    private static final int MAX_HISTORY_MESSAGES = 12;

    private static final String[] LANGUAGE_NAMES = {
            "Gujarati", "Hindi", "English"
    };
    private static final String[] LANGUAGE_TAGS = {
            "gu-IN", "hi-IN", "en-IN"
    };
    @Override
    public void onCreate(Bundle saved) {
        super.onCreate(saved);
        SharedPreferences startupPrefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        jarvisEnabled = startupPrefs.getBoolean("jarvis_enabled", false);
        localeTag = startupPrefs.getString("voice_language", "gu-IN");
        boolean supportedLanguage = false;
        for (String supportedTag : LANGUAGE_TAGS) {
            if (supportedTag.equalsIgnoreCase(localeTag)) {
                supportedLanguage = true;
                break;
            }
        }
        if (!supportedLanguage) localeTag = "gu-IN";
        buildScreen();
        loadConversationHistory();
        telephonyManager = (TelephonyManager) getSystemService(TELEPHONY_SERVICE);
        audioManager = (AudioManager) getSystemService(AUDIO_SERVICE);
        registerBluetoothScoReceiver();
        if (jarvisEnabled) {
            try {
                Intent activeService = new Intent(this, JarvisForegroundService.class);
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(activeService); else startService(activeService);
            } catch (Exception ignored) {
                jarvisEnabled = false;
                getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit().putBoolean("jarvis_enabled", false).apply();
                refreshPowerButton();
            }
        }

        tts = new TextToSpeech(this, result -> {
            ttsReady = result == TextToSpeech.SUCCESS;
            if (ttsReady) {
                setVoiceLanguage();
                if (settingsVisible) populateVoiceChoices();
                tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    @Override public void onStart(String utteranceId) { }
                    @Override public void onDone(String utteranceId) {
                        runOnUiThread(() -> {
                            if ("JARVIS_NOTIFICATION_BATCH".equals(utteranceId)) clearSpokenNotificationBatch();
                            if (pendingSpeechAction != null && utteranceId.equals(pendingSpeechActionId)) {
                                Runnable action = pendingSpeechAction;
                                pendingSpeechAction = null;
                                pendingSpeechActionId = "";
                                action.run();
                            }
                            if (continuousConversationEnabled && activityResumed && !isFinishing()) listen();
                        });
                    }
                    @Override public void onError(String utteranceId) { }
                });
                updateStatus("VOICE ENGINE READY.");
            } else {
                updateStatus("TEXT TO SPEECH IS NOT AVAILABLE.");
            }
        });
    }

    private void buildScreen() {
        settingsVisible = false;
        android.widget.FrameLayout root = new android.widget.FrameLayout(this);
        root.setBackgroundColor(0xFF080D1C);
        LinearLayout center = new LinearLayout(this);
        center.setOrientation(LinearLayout.VERTICAL);
        center.setGravity(Gravity.CENTER);
        center.setPadding(dp(18), dp(18), dp(18), dp(70));
        JarvisCoreView core = new JarvisCoreView(this);
        core.setContentDescription("JARVIS Core. Tap to speak when JARVIS is ON.");
        LinearLayout.LayoutParams coreParams = new LinearLayout.LayoutParams(-1, dp(330));
        coreParams.gravity = Gravity.CENTER;
        center.addView(core, coreParams);
        core.setOnClickListener(v -> {
            if (jarvisEnabled) listen();
        });
        powerButton = new Button(this);
        styleActionButton(powerButton);
        powerButton.setText(jarvisEnabled ? "JARVIS  •  ON" : "JARVIS  •  OFF");
        LinearLayout.LayoutParams powerParams = new LinearLayout.LayoutParams(dp(190), dp(52));
        powerParams.gravity = Gravity.CENTER;
        center.addView(powerButton, powerParams);
        powerButton.setOnClickListener(v -> toggleJarvisPower());
        root.addView(center, new android.widget.FrameLayout.LayoutParams(-1, -1));
        Button settings = new Button(this);
        settings.setText("⚙");
        settings.setContentDescription("Settings");
        settings.setTextSize(23);
        settings.setTextColor(0xFFB9EFFF);
        settings.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFF172746));
        android.widget.FrameLayout.LayoutParams settingsParams = new android.widget.FrameLayout.LayoutParams(dp(54), dp(54), Gravity.BOTTOM | Gravity.END);
        settingsParams.setMargins(0, 0, dp(18), dp(18));
        root.addView(settings, settingsParams);
        settings.setOnClickListener(v -> showSettingsScreen());
        setContentView(root);
        refreshPowerButton();
    }

    private void showHomeScreen() {
        settingsVisible = false;
        buildScreen();
        if (continuousConversationEnabled && jarvisEnabled && activityResumed && !aiRequestInProgress) listen();
    }

    private void showSettingsScreen() {
        settingsVisible = true;
        if (speechRecognizer != null) {
            try { speechRecognizer.cancel(); speechRecognizer.destroy(); } catch (Exception ignored) { }
            speechRecognizer = null;
        }
        buildSettingsScreen();
        if (ttsReady) populateVoiceChoices();
        refreshNotificationToggle();
        refreshMessageAccessibilityButton();
        refreshDefaultPhoneButton();
        refreshBluetoothAudioButton();
        refreshCallMonitorButton();
    }

    private void toggleJarvisPower() {
        jarvisEnabled = !jarvisEnabled;
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit().putBoolean("jarvis_enabled", jarvisEnabled).apply();
        if (jarvisEnabled) {
            try {
                Intent service = new Intent(this, JarvisForegroundService.class);
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(service); else startService(service);
            } catch (Exception e) {
                jarvisEnabled = false;
                getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit().putBoolean("jarvis_enabled", false).apply();
                updateStatus("BACKGROUND SESSION COULD NOT START. CHECK APP PERMISSIONS.");
            }
        } else {
            aiRequestGeneration++;
            aiRequestInProgress = false;
            if (tts != null) tts.stop();
            pendingSpeechAction = null;
            pendingSpeechActionId = "";
            if (pendingNotificationBatchSnapshots != null) pendingNotificationBatchSnapshots.clear();
            stopService(new Intent(this, JarvisForegroundService.class));
            continuousConversationEnabled = false;
            if (speechRecognizer != null) {
                try { speechRecognizer.cancel(); speechRecognizer.destroy(); } catch (Exception ignored) { }
                speechRecognizer = null;
            }
            refreshConversationModeButton();
        }
        refreshPowerButton();
    }

    private void refreshPowerButton() {
        if (powerButton != null) powerButton.setText(jarvisEnabled ? "JARVIS  •  ON" : "JARVIS  •  OFF");
    }

    private void populateVoiceChoices() {
        if (tts == null || voiceSpinner == null) return;
        try {
            installedVoices.clear();
            ArrayList<String> labels = new ArrayList<>();
            android.speech.tts.Voice selected = tts.getVoice();
            int selectedIndex = 0;
            ArrayList<android.speech.tts.Voice> languageVoices = new ArrayList<>();
            ArrayList<android.speech.tts.Voice> maleNamedVoices = new ArrayList<>();
            java.util.Set<android.speech.tts.Voice> voices = tts.getVoices();
            if (voices != null) {
                String wantedLanguage = Locale.forLanguageTag(localeTag).getLanguage();
                for (android.speech.tts.Voice voice : voices) {
                    if (voice == null || voice.getLocale() == null) continue;
                    if (!wantedLanguage.isEmpty()
                            && !wantedLanguage.equalsIgnoreCase(voice.getLocale().getLanguage())) continue;
                    languageVoices.add(voice);
                    // Android TTS has no consistent public gender field. Prefer voices
                    // whose engine name explicitly labels them male, when available.
                    if (isMaleNamedVoice(voice)) maleNamedVoices.add(voice);
                }
            }
            ArrayList<android.speech.tts.Voice> choices = maleNamedVoices.isEmpty()
                    ? languageVoices : maleNamedVoices;
            for (android.speech.tts.Voice voice : choices) {
                installedVoices.add(voice);
                labels.add((maleNamedVoices.isEmpty() ? "Installed • " : "Male-labelled • ")
                        + voice.getName() + "  •  " + voice.getLocale().toLanguageTag());
                if (selected != null && selected.getName().equals(voice.getName())) {
                    selectedIndex = labels.size() - 1;
                }
            }
            String saved = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                    .getString("voice_name", "");
            if (!saved.isEmpty()) {
                for (int i = 0; i < installedVoices.size(); i++) {
                    if (saved.equals(installedVoices.get(i).getName())) {
                        selectedIndex = i;
                        break;
                    }
                }
            }
            if (!installedVoices.isEmpty()) {
                android.speech.tts.Voice preferred = installedVoices.get(selectedIndex);
                if (tts.setVoice(preferred) == TextToSpeech.SUCCESS) {
                    getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                            .putString("voice_name", preferred.getName()).apply();
                    tts.setSpeechRate(0.90f);
                    tts.setPitch(0.78f);
                }
            }
            if (labels.isEmpty()) labels.add("No installed voice for this language — system fallback");
            voiceSpinner.setAdapter(new ArrayAdapter<String>(this,
                    android.R.layout.simple_spinner_dropdown_item, labels));
            voiceSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                    if (position >= 0 && position < installedVoices.size()) {
                        android.speech.tts.Voice voice = installedVoices.get(position);
                        if (tts != null && tts.setVoice(voice) == TextToSpeech.SUCCESS) {
                            getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                                    .putString("voice_name", voice.getName()).apply();
                            tts.setSpeechRate(0.90f);
                            tts.setPitch(0.78f);
                        }
                    }
                }
                @Override public void onNothingSelected(AdapterView<?> parent) { }
            });
            voiceSpinner.setSelection(selectedIndex);
        } catch (Exception ignored) { }
    }

    private void buildSettingsScreen() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setGravity(Gravity.CENTER_HORIZONTAL);
        page.setPadding(dp(22), dp(30), dp(22), dp(28));
        page.setBackgroundColor(0xFFF5F3FF);
        scroll.addView(page);

        TextView title = new TextView(this);
        title.setText("J A R V I S");
        title.setTextSize(30);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(0xFF51418A);
        title.setGravity(Gravity.CENTER);
        page.addView(title, full());
        Button backHome = new Button(this);
        backHome.setText("← HOME");
        styleActionButton(backHome);
        page.addView(backHome, full());
        backHome.setOnClickListener(v -> showHomeScreen());

        TextView subtitle = new TextView(this);
        subtitle.setText("SYSTEM SETTINGS  •  PERSONAL AI ASSISTANT");
        subtitle.setTextSize(12);
        subtitle.setTextColor(0xFF81789F);
        subtitle.setGravity(Gravity.CENTER);
        page.addView(subtitle, full());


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
        section.setTextColor(0xFF51418A);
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
                            if (ttsReady) populateVoiceChoices();
                        }
                    }

                    @Override
                    public void onNothingSelected(AdapterView<?> p) { }
                });
        language.setSelection(savedLanguageIndex);

        TextView voiceLabel = new TextView(this);
        voiceLabel.setText("INSTALLED VOICE (SELECT AND PREVIEW)");
        voiceLabel.setTextColor(0xFF51418A);
        voiceLabel.setTextSize(12);
        voiceLabel.setPadding(0, dp(16), 0, dp(5));
        page.addView(voiceLabel, full());
        voiceSpinner = new Spinner(this);
        page.addView(voiceSpinner, full());
        Button previewVoice = new Button(this);
        previewVoice.setText("PREVIEW SELECTED VOICE");
        styleActionButton(previewVoice);
        page.addView(previewVoice, full());
        previewVoice.setOnClickListener(v -> speakLocalized(
                "નમસ્તે. હું JARVIS છું. અવાજ તૈયાર છે.",
                "नमस्ते। मैं JARVIS हूँ। आवाज़ तैयार है।",
                "Hello. I am JARVIS. Voice system ready."));

        TextView aiSection = new TextView(this);
        aiSection.setText("AI CONNECTION");
        aiSection.setTextColor(0xFF51418A);
        aiSection.setTextSize(15);
        aiSection.setPadding(0, dp(24), 0, dp(6));
        page.addView(aiSection, full());
        TextView keyLabel = new TextView(this);
        keyLabel.setText("SUPABASE PUBLISHABLE KEY (SAVED ON THIS PHONE)");
        keyLabel.setTextColor(0xFF51418A);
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
        status.setTextColor(0xFF51418A);
        status.setGravity(Gravity.CENTER);
        status.setPadding(dp(12), dp(20), dp(12), dp(12));
        page.addView(status, full());

        TextView conversationSection = new TextView(this);
        conversationSection.setText("CONVERSATION");
        conversationSection.setTextColor(0xFF51418A);
        conversationSection.setTextSize(15);
        conversationSection.setPadding(0, dp(24), 0, dp(6));
        page.addView(conversationSection, full());
        conversationModeButton = new Button(this);
        styleActionButton(conversationModeButton);
        page.addView(conversationModeButton, full());
        conversationModeButton.setOnClickListener(v -> toggleContinuousConversation());
        refreshConversationModeButton();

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
        transcript.setTextColor(0xFF342B52);
        transcript.setBackgroundColor(0xFFECE8FA);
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

        TextView callsSection = new TextView(this);
        callsSection.setText("CALLS & MESSAGES");
        callsSection.setTextColor(0xFF51418A);
        callsSection.setTextSize(15);
        callsSection.setPadding(0, dp(24), 0, dp(6));
        page.addView(callsSection, full());
        TextView messagingAppsSection = new TextView(this);
        messagingAppsSection.setText("MESSAGING APPS");
        messagingAppsSection.setTextColor(0xFF51418A);
        messagingAppsSection.setTextSize(12);
        messagingAppsSection.setPadding(0, dp(16), 0, dp(6));
        page.addView(messagingAppsSection, full());
        Button whatsappButton = new Button(this);
        whatsappButton.setText("OPEN WHATSAPP");
        styleActionButton(whatsappButton);
        page.addView(whatsappButton, full());
        whatsappButton.setOnClickListener(v -> openPackage("com.whatsapp", "WhatsApp"));
        Button telegramButton = new Button(this);
        telegramButton.setText("OPEN TELEGRAM");
        styleActionButton(telegramButton);
        page.addView(telegramButton, full());
        telegramButton.setOnClickListener(v -> openPackage("org.telegram.messenger", "Telegram"));
        Button smsButton = new Button(this);
        smsButton.setText("OPEN DEFAULT SMS APP");
        styleActionButton(smsButton);
        page.addView(smsButton, full());
        smsButton.setOnClickListener(v -> {
            Intent sms = new Intent(Intent.ACTION_MAIN);
            sms.addCategory(Intent.CATEGORY_APP_MESSAGING);
            launchIntentSafely(sms, "Messaging app");
        });
        TextView bluetoothSection = new TextView(this);
        bluetoothSection.setText("BLUETOOTH VOICE");
        bluetoothSection.setTextColor(0xFF51418A);
        bluetoothSection.setTextSize(12);
        bluetoothSection.setPadding(0, dp(16), 0, dp(6));
        page.addView(bluetoothSection, full());
        bluetoothAudioButton = new Button(this);
        styleActionButton(bluetoothAudioButton);
        page.addView(bluetoothAudioButton, full());
        bluetoothAudioButton.setOnClickListener(v -> toggleBluetoothAudio());
        refreshBluetoothAudioButton();

        TextView notificationsSection = new TextView(this);
        notificationsSection.setText("NOTIFICATIONS  •  MANUAL READ ONLY");
        notificationsSection.setTextColor(0xFF51418A);
        notificationsSection.setTextSize(12);
        notificationsSection.setPadding(0, dp(16), 0, dp(6));
        page.addView(notificationsSection, full());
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

        TextView phoneSection = new TextView(this);
        phoneSection.setText("PHONE PERMISSIONS & APP ACCESS");
        phoneSection.setTextColor(0xFF51418A);
        phoneSection.setTextSize(15);
        phoneSection.setPadding(0, dp(24), 0, dp(6));
        page.addView(phoneSection, full());
        TextView backgroundSection = new TextView(this);
        backgroundSection.setText("BACKGROUND SESSION");
        backgroundSection.setTextColor(0xFF51418A);
        backgroundSection.setTextSize(12);
        backgroundSection.setPadding(0, dp(16), 0, dp(6));
        page.addView(backgroundSection, full());
        TextView backgroundInfo = new TextView(this);
        backgroundInfo.setText(jarvisEnabled
                ? "JARVIS session is ON. A persistent Android notification is used; microphone is not kept open in the background."
                : "JARVIS session is OFF. Turn it ON from the Home Screen to keep the session service active.");
        backgroundInfo.setTextColor(0xFF716A85);
        backgroundInfo.setTextSize(12);
        page.addView(backgroundInfo, full());
        TextView privacySection = new TextView(this);
        privacySection.setText("PRIVACY & SECURITY");
        privacySection.setTextColor(0xFF51418A);
        privacySection.setTextSize(15);
        privacySection.setPadding(0, dp(24), 0, dp(6));
        page.addView(privacySection, full());
        if (Build.VERSION.SDK_INT >= 33) {
            Button notificationPermission = new Button(this);
            notificationPermission.setText("ALLOW JARVIS SESSION NOTIFICATION");
            styleActionButton(notificationPermission);
            page.addView(notificationPermission, full());
            notificationPermission.setOnClickListener(v -> {
                if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
                    updateStatus("NOTIFICATION PERMISSION IS ALREADY GRANTED.");
                } else {
                    requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, NOTIFICATION_PERMISSION);
                }
            });
        }
        Button appPermissions = new Button(this);
        appPermissions.setText("OPEN JARVIS APP PERMISSIONS");
        styleActionButton(appPermissions);
        page.addView(appPermissions, full());
        appPermissions.setOnClickListener(v -> {
            Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()));
            launchIntentSafely(intent, "JARVIS app permissions");
        });
        TextView appSection = new TextView(this);
        appSection.setText("APP INFO & DIAGNOSTICS");
        appSection.setTextColor(0xFF51418A);
        appSection.setTextSize(15);
        appSection.setPadding(0, dp(24), 0, dp(6));
        page.addView(appSection, full());
        Button appInfo = new Button(this);
        appInfo.setText("APP INFO & BATTERY SETTINGS");
        styleActionButton(appInfo);
        page.addView(appInfo, full());
        appInfo.setOnClickListener(v -> {
            try { startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)); }
            catch (Exception e) { startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))); }
        });
        Button privacy = new Button(this);
        privacy.setText("PRIVACY & SECURITY DETAILS");
        styleActionButton(privacy);
        page.addView(privacy, full());
        privacy.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle("Privacy & Security")
                .setMessage("Conversation text is sent to your configured Supabase AI endpoint when you use AI chat. Recent conversation context is stored locally. Notification text is stored locally and sent to AI only after you explicitly request an explanation or smart reply. Likely OTP, authentication, password, banking, UPI, payment and transaction alerts are filtered by visible text; this filter cannot recognize every sensitive alert. JARVIS does not hide Android privacy indicators or bypass permissions. Never enter a service-role key or private server secret in this app.")
                .setPositiveButton("OK", null).show());
        Button diagnostics = new Button(this);
        diagnostics.setText("RUN LOCAL DIAGNOSTICS");
        styleActionButton(diagnostics);
        page.addView(diagnostics, full());
        diagnostics.setOnClickListener(v -> {
            boolean micGranted = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
            boolean keySaved = !getSupabasePublishableKey().isEmpty();
            boolean notificationAccessOn = isNotificationAccessEnabled();
            boolean accessibilityOn = isMessageAccessibilityEnabled();
            String report = "JARVIS: " + (jarvisEnabled ? "ON" : "OFF")
                    + "\nMicrophone permission: " + (micGranted ? "Granted" : "Not granted")
                    + "\nSupabase key: " + (keySaved ? "Saved locally" : "Not configured")
                    + "\nNotification access: " + (notificationAccessOn ? "Enabled" : "Disabled")
                    + "\nMessage accessibility: " + (accessibilityOn ? "Enabled" : "Disabled")
                    + "\nForeground session: " + (getSharedPreferences(PREFS_NAME, MODE_PRIVATE).getBoolean("jarvis_service_running", false) ? "Running" : "Not running")
                    + "\nTTS engine: " + (ttsReady ? "Ready" : "Unavailable");
            new AlertDialog.Builder(this).setTitle("Local Diagnostics").setMessage(report).setPositiveButton("OK", null).show();
        });

        TextView note = new TextView(this);
        note.setText("AI chat messages are sent to the configured Supabase AI service; recent conversation context is saved on this phone. Notifications are read only when you explicitly ask, with a separate ON/OFF control. Notification text is sent to Supabase only when you explicitly ask JARVIS to explain or smart-reply. CALL STATUS MONITOR only detects ringing while JARVIS is running. Regular SIM-call AI audio is not included: JARVIS cannot hear or speak to the caller.");
        note.setTextSize(12);
        note.setTextColor(0xFF716A85);
        note.setPadding(0, dp(16), 0, 0);
        page.addView(note, full());

        setContentView(scroll);
    }

    private void toggleContinuousConversation() {
        if (!jarvisEnabled && !continuousConversationEnabled) {
            updateStatus("TURN JARVIS ON BEFORE STARTING CONTINUOUS CONVERSATION.");
            return;
        }
        continuousConversationEnabled = !continuousConversationEnabled;
        refreshConversationModeButton();
        if (continuousConversationEnabled) {
            speakLocalized("હવે Home screen ખુલ્લી હોય ત્યારે જવાબ પછી ફરી સાંભળતો રહીશ. બંધ કરવા સતત સાંભળવાનું બંધ કર એમ કહેજે.",
                    "Home screen खुली रहने पर मैं जवाब के बाद फिर सुनूँगा। बंद करने के लिए Stop Listening कहें।",
                    "Continuous conversation is on only while the Home screen stays open. Say Stop Listening to turn it off.");
            if (!ttsReady) listen();
        } else {
            if (speechRecognizer != null) {
                try { speechRecognizer.cancel(); speechRecognizer.destroy(); } catch (Exception ignored) { }
                speechRecognizer = null;
            }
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
            speakLocalized("આ ફોનમાં Call Status Monitor ઉપલબ્ધ નથી.", "इस फोन पर Call Status Monitor उपलब्ध नहीं है।", "Call Status Monitor is not available on this phone.");
            return;
        }
        if (phoneStateListener == null) {
            phoneStateListener = new PhoneStateListener() {
                @Override
                public void onCallStateChanged(int state, String incomingNumber) {
                    if (state == TelephonyManager.CALL_STATE_RINGING && !ringingAnnounced) {
                        ringingAnnounced = true;
                        speakLocalized("ફોન આવે છે. હું અત્યારે ફક્ત કોલ આવ્યાની જાણ કરી શકું છું; સામેની વ્યક્તિ સાથે વાત કરી શકતો નથી.", "फोन आ रहा है। मैं अभी केवल कॉल आने की सूचना दे सकता हूँ; कॉल करने वाले से बात नहीं कर सकता।", "Incoming call. I can announce the call, but I cannot talk to the caller.");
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
            speakLocalized("કોલની સ્થિતિ જોવા માટે Phone permission જરૂરી છે.", "कॉल की स्थिति देखने के लिए Phone permission चाहिए।", "Phone permission is needed to monitor call status.");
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
                if (settingsVisible) updateStatus("MICROPHONE PERMISSION WAS NOT GRANTED.");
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
        } else if (requestCode == NOTIFICATION_PERMISSION) {
            updateStatus(grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED
                    ? "SESSION NOTIFICATION PERMISSION GRANTED."
                    : "NOTIFICATION PERMISSION NOT GRANTED; ANDROID MAY HIDE THE SESSION NOTICE.");
        } else if (requestCode == CONTACT_PERMISSION) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED
                    && pendingContactMessage != null) {
                String command = pendingContactMessage;
                pendingContactMessage = null;
                resolveContactAndPrepareMessage(command);
            } else {
                pendingContactMessage = null;
                speakLocalized("Contacts permission મળ્યું નથી. તમે નંબરથી મેસેજ તૈયાર કરી શકો છો.", "Contacts permission नहीं मिली। आप नंबर से मैसेज तैयार कर सकते हैं।", "Contacts permission was not granted. You can prepare a message using a phone number.");
            }
        }
    }

    private View infoPanel(String heading, String value) {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER);

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFFECE8FA);
        bg.setCornerRadius(dp(10));
        bg.setStroke(dp(1), 0xFFD2C8EF);
        panel.setBackground(bg);

        TextView top = new TextView(this);
        top.setText(heading);
        top.setTextSize(10);
        top.setTextColor(0xFF81789F);

        TextView bottom = new TextView(this);
        bottom.setText(value);
        bottom.setTextSize(14);
        bottom.setTypeface(null, Typeface.BOLD);
        bottom.setTextColor(0xFF51418A);

        panel.addView(top);
        panel.addView(bottom);
        return panel;
    }

    private void styleActionButton(Button button) {
        button.setTextColor(0xFF35285F);
        button.setBackgroundTintList(
                android.content.res.ColorStateList.valueOf(0xFFE1D9FA));
        button.setAllCaps(true);
    }

    private LinearLayout.LayoutParams full() {
        return new LinearLayout.LayoutParams(-1, -2);
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }
private float dp(float value) {
    return value * getResources().getDisplayMetrics().density;
}
    private boolean isMaleNamedVoice(android.speech.tts.Voice voice) {
        if (voice == null || voice.getName() == null) return false;
        return voice.getName().matches("(?iu).*(?:^|[\\W_])(male|masculine)(?:[\\W_]|$).*");
    }

    private void setVoiceLanguage() {
        if (ttsReady && tts != null) {
            Locale wantedLocale = Locale.forLanguageTag(localeTag);
            int result = tts.setLanguage(wantedLocale);
            String savedVoice = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                    .getString("voice_name", "");
            java.util.Set<android.speech.tts.Voice> voices = tts.getVoices();
            android.speech.tts.Voice savedChoice = null;
            android.speech.tts.Voice maleChoice = null;
            if (voices != null) {
                for (android.speech.tts.Voice voice : voices) {
                    if (voice == null || voice.getLocale() == null
                            || !wantedLocale.getLanguage().equalsIgnoreCase(voice.getLocale().getLanguage())) continue;
                    if (!savedVoice.isEmpty() && savedVoice.equals(voice.getName())) savedChoice = voice;
                    if (maleChoice == null && isMaleNamedVoice(voice)) maleChoice = voice;
                }
            }
            android.speech.tts.Voice preferred = maleChoice != null
                    ? (isMaleNamedVoice(savedChoice) ? savedChoice : maleChoice) : savedChoice;
            if (preferred != null && tts.setVoice(preferred) == TextToSpeech.SUCCESS) {
                getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                        .putString("voice_name", preferred.getName()).apply();
            }
            tts.setSpeechRate(0.90f);
            tts.setPitch(0.78f);
            if (result == TextToSpeech.LANG_MISSING_DATA
                    || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                updateStatus("SELECTED TTS LANGUAGE IS NOT INSTALLED.");
            }
        }
    }

    private void updateStatus(String text) {
        if (settingsVisible && status != null) status.setText("JARVIS • " + text);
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

    private boolean canUseBluetoothScoForAssistantSpeech() {
        if (!bluetoothScoConnected) return false;
        if (audioManager != null) {
            int mode = audioManager.getMode();
            if (mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_RINGTONE) return false;
        }
        if (telephonyManager != null
                && checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED) {
            try {
                if (telephonyManager.getCallState() != TelephonyManager.CALL_STATE_IDLE) return false;
            } catch (SecurityException ignored) {
                return false;
            }
        }
        return true;
    }

    private int speakOnConfiguredRoute(String text, String utteranceId) {
        if (tts == null) return TextToSpeech.ERROR;
        if (canUseBluetoothScoForAssistantSpeech()) {
            Bundle audioParams = new Bundle();
            audioParams.putInt(TextToSpeech.Engine.KEY_PARAM_STREAM,
                    AudioManager.STREAM_VOICE_CALL);
            return tts.speak(text, TextToSpeech.QUEUE_FLUSH, audioParams, utteranceId);
        }
        return tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId);
    }

    private void speak(String text) {
        pendingSpeechAction = null;
        pendingSpeechActionId = "";
        updateStatus("RESPONSE READY");
        addLine("JARVIS", text);
        if (ttsReady && tts != null) speakOnConfiguredRoute(text, "JARVIS_REPLY");
    }

    private void speakThen(String text, String utteranceId, Runnable afterSpeech) {
        updateStatus("RESPONSE READY");
        addLine("JARVIS", text);
        if (ttsReady && tts != null) {
            pendingSpeechAction = afterSpeech;
            pendingSpeechActionId = utteranceId;
            int result = speakOnConfiguredRoute(text, utteranceId);
            if (result == TextToSpeech.ERROR) {
                pendingSpeechAction = null;
                pendingSpeechActionId = "";
                new AlertDialog.Builder(this)
                        .setTitle("Voice announcement unavailable")
                        .setMessage("JARVIS could not announce this action. Continue only if you still want the visible notification text sent to the configured AI service.")
                        .setPositiveButton("CONTINUE", (dialog, which) -> afterSpeech.run())
                        .setNegativeButton("CANCEL", null).show();
            }
        } else {
            new AlertDialog.Builder(this)
                    .setTitle("Confirm AI processing")
                    .setMessage("JARVIS voice is unavailable. Continue only if you want the visible notification text sent to the configured AI service.")
                    .setPositiveButton("CONTINUE", (dialog, which) -> afterSpeech.run())
                    .setNegativeButton("CANCEL", null).show();
        }
    }

    private void listen() {
        // Voice capture is available only from the enabled Home/Core session
        // or its foreground continuous-conversation loop.
        if (!jarvisEnabled || !activityResumed || settingsVisible || aiRequestInProgress) return;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, AUDIO_PERMISSION);
            return;
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            if (settingsVisible) updateStatus("SPEECH RECOGNITION IS NOT AVAILABLE ON THIS DEVICE.");
            return;
        }
        try {
            if (speechRecognizer != null) {
                try { speechRecognizer.cancel(); speechRecognizer.destroy(); } catch (Exception ignored) { }
            }
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this);
            speechRecognizer.setRecognitionListener(new RecognitionListener() {
                @Override public void onReadyForSpeech(Bundle params) { }
                @Override public void onBeginningOfSpeech() { }
                @Override public void onRmsChanged(float rmsdB) { }
                @Override public void onBufferReceived(byte[] buffer) { }
                @Override public void onEndOfSpeech() { }
                @Override public void onError(int error) {
                    if (continuousConversationEnabled && activityResumed && !settingsVisible) {
                        continuousConversationEnabled = false;
                        runOnUiThread(() -> refreshConversationModeButton());
                    }
                }
                @Override public void onResults(Bundle results) {
                    ArrayList<String> matches = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    if (matches != null && !matches.isEmpty()) handleCommand(matches.get(0));
                }
                @Override public void onPartialResults(Bundle partialResults) { }
                @Override public void onEvent(int eventType, Bundle params) { }
            });
            Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, localeTag);
            intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false);
            speechRecognizer.startListening(intent);
        } catch (Exception e) {
            if (settingsVisible) updateStatus("VOICE INPUT COULD NOT START.");
        }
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


    }

    private void handleCommand(String raw) {
        clearPendingMessageSend();
        String command = raw == null ? "" : raw.trim();
        // Allow the user to address JARVIS by name without swallowing the
        // actual command or question that follows the name.
        command = command.replaceFirst("(?iu)^(?:jarvis|જાર્વિસ|जार्विस)[, ]+", "");
        String q = command.toLowerCase(Locale.ROOT).trim();
        addLine("YOU", raw == null ? "" : raw);

        if (containsAny(q, "stop listening", "stop conversation", "સતત સાંભળવાનું બંધ",
                "સાંભળવાનું બંધ કર", "सुनना बंद करो", "बातचीत बंद करो")) {
            continuousConversationEnabled = false;
            refreshConversationModeButton();
            speakLocalized("સતત સાંભળવાનું બંધ કર્યું.", "लगातार सुनना बंद कर दिया।", "Continuous conversation is off.");

        } else if (trySmartReplyToLastNotification(command)) {
            // Explicit smart-reply command: AI drafts one reply and a notification action sends it.

        } else if (tryReplyToLastNotification(command)) {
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

        } else if (tryOpenPrefilledMessage(command)) {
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

        } else if (q.equals("jarvis") || q.equals("જાર્વિસ") || q.equals("जार्विस")) {
            speakLocalized("હા, બોલો.", "जी, बोलिए।", "Yes, go ahead.");
        } else if (tryOpenInstalledApp(command)) {
            // Generic installed-app launcher handled locally.
        } else {
            askAI(command);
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
            speakLocalized("Accessibility settings ખોલું છું. Installed services માં JARVIS Message Sender ચાલુ કરજો.", "Accessibility settings खोल रहा हूँ। Installed services में JARVIS Message Sender चालू करें।", "Opening Accessibility settings. Turn on JARVIS Message Sender under Installed services.");
        } catch (Exception e) {
            speakLocalized("આ ફોનમાં Accessibility settings ખોલી શકાતું નથી.", "इस फोन पर Accessibility settings नहीं खुल सकीं।", "Accessibility settings could not be opened on this phone.");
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
            speakLocalized("નંબર અથવા મેસેજ બરાબર સમજાયો નથી. ફરીથી કહો.", "नंबर या मैसेज ठीक से समझ नहीं आया। फिर से बोलें।", "I couldn't understand the number or message. Please try again.");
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
                speakLocalized("મોકલવાનો આદેશ મળ્યો. મેસેજનું લખાણ મેળ ખાતાં JARVIS Send દબાવવાનો પ્રયાસ કરશે.", "भेजने का आदेश मिला। मैसेज का टेक्स्ट मिलते ही JARVIS Send दबाने की कोशिश करेगा।", "Send command received. JARVIS will try to press Send only if the draft text matches.");
            } else {
                speakLocalized("મેસેજ તૈયાર છે. JARVIS દ્વારા Send કરવા Accessibility settings માં JARVIS Message Sender ચાલુ કર; નહીં તો જાતે Send દબાવ.", "मैसेज तैयार है। JARVIS से भेजने के लिए Accessibility settings में JARVIS Message Sender चालू करें; नहीं तो खुद Send दबाएँ।", "The message is ready. Enable JARVIS Message Sender in Accessibility settings, or press Send yourself.");
            }
        } catch (Exception e) {
            clearPendingMessageSend();
            speakLocalized("મેસેજ એપ ખોલી શકાઈ નથી. એપ ઇન્સ્ટોલ છે કે નહીં તપાસો.", "मैसेज ऐप नहीं खुला। जाँचें कि ऐप इंस्टॉल है।", "The messaging app couldn't be opened. Check that it is installed.");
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
        if (!m.matches()) { speakLocalized("કોન્ટેક્ટનું નામ અથવા મેસેજ સમજાયો નથી. ફરીથી કહો.", "कॉन्टैक्ट का नाम या मैसेज समझ नहीं आया। फिर से बोलें।", "I couldn't understand the contact name or message. Please try again."); return; }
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
            speakLocalized("ફોનના Contacts વાંચી શક્યો નથી.", "फोन के Contacts नहीं पढ़ सका।", "I couldn't read the phone contacts.");
            return;
        } finally { if (cursor != null) cursor.close(); }
        if (numbers.isEmpty()) {
            speakLocalized(contactName + " નામનો નંબર Contactsમાં મળ્યો નથી.",
                    contactName + " नाम का नंबर Contacts में नहीं मिला।",
                    "I couldn't find a phone number for " + contactName + " in Contacts.");
            return;
        }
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
            speakLocalized("કોન્ટેક્ટનો ફોન નંબર યોગ્ય નથી.", "कॉन्टैक्ट का फोन नंबर सही नहीं है।", "The contact's phone number is invalid."); return;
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
                speakLocalized(name + " ને મેસેજ મોકલવાનો આદેશ મળ્યો. લખાણ મેળ ખાતાં JARVIS Send દબાવવાનો પ્રયાસ કરશે.",
                        name + " को मैसेज भेजने का आदेश मिला। टेक्स्ट मिलते ही JARVIS Send दबाने की कोशिश करेगा।",
                        "Send command received for " + name + ". JARVIS will press Send only if the draft matches.");
            } else {
                speakLocalized(name + " માટે મેસેજ તૈયાર છે. JARVIS Send માટે Accessibility મંજૂરી ચાલુ કર અથવા જાતે Send દબાવ.",
                        name + " के लिए मैसेज तैयार है। JARVIS से भेजने के लिए Accessibility अनुमति चालू करें या खुद Send दबाएँ।",
                        "The message for " + name + " is ready. Enable JARVIS Message Sender or press Send yourself.");
            }
        } catch (Exception e) {
            clearPendingMessageSend();
            speakLocalized("પસંદ કરેલી મેસેજ એપ ખોલી શકાતી નથી.", "चुना गया मैसेज ऐप नहीं खुल सका।", "The selected messaging app couldn't be opened.");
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
            speakLocalized("અહીં ફક્ત Supabase Publishable Key અથવા જૂની anon public key મૂકો. service-role key ક્યારેય ન મૂકશો.", "यहाँ केवल Supabase Publishable Key या पुरानी anon public key डालें। service-role key कभी न डालें।", "Enter only a Supabase Publishable Key or legacy anon public key here. Never enter a service-role key.");
            return;
        }
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                .putString("supabase_publishable_key", value)
                .putBoolean("supabase_setup_prompt_shown", false).apply();
        if (supabaseKeyInput != null) supabaseKeyInput.setText("");
        speakLocalized("AI connection key આ ફોનમાં સાચવી છે.", "AI connection key इस फोन में सेव कर दी है।", "The AI connection key has been saved on this phone.");
    }

    private void askAI(String message) {
        askAI(message, null);
    }

    private void askAI(String message, AiReplyCallback replyCallback) {
        final String publishableKey = getSupabasePublishableKey();
        if (publishableKey.startsWith("PASTE_") || publishableKey.trim().isEmpty()) {
            updateStatus("AI CONNECTION NOT CONFIGURED.");
            SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
            if (!prefs.getBoolean("supabase_setup_prompt_shown", false) && !isFinishing()) {
                prefs.edit().putBoolean("supabase_setup_prompt_shown", true).apply();
                AlertDialog setupPrompt = new AlertDialog.Builder(this)
                        .setTitle("Connect JARVIS AI")
                        .setMessage("Add your Supabase Publishable Key in Settings → AI Configuration. Never enter a service-role key or Groq secret.")
                        .setPositiveButton("OPEN SETTINGS", (dialog, which) -> showSettingsScreen())
                        .setNegativeButton("LATER", null).create();
                setupPrompt.setOnDismissListener(dialog -> {
                    if (continuousConversationEnabled && jarvisEnabled && activityResumed
                            && !settingsVisible) listen();
                });
                setupPrompt.show();
            } else if (continuousConversationEnabled && jarvisEnabled
                    && activityResumed && !settingsVisible) {
                // Keep continuous mode responsive without repeating the setup voice prompt.
                listen();
            }
            return;
        }

        updateStatus("CONNECTING TO JARVIS AI...");
        aiRequestInProgress = true;
        final int requestGeneration = ++aiRequestGeneration;
        final String historySnapshot = conversationHistory.toString();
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

                JSONArray requestHistory = new JSONArray(historySnapshot);
                for (int i = 0; i < requestHistory.length(); i++) {
                    JSONObject item = requestHistory.optJSONObject(i);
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

                JSONObject assistantMessage = new JSONObject();
                assistantMessage.put("role", "assistant");
                assistantMessage.put("content", answer);

                final String finalAnswer = answer;
                runOnUiThread(() -> {
                    if (requestGeneration != aiRequestGeneration || isFinishing()) return;
                    aiRequestInProgress = false;
                    conversationHistory.put(userMessage);
                    conversationHistory.put(assistantMessage);
                    trimAndSaveConversationHistory();
                    if (replyCallback != null) replyCallback.onReplyGenerated(finalAnswer);
                    else speak(finalAnswer);
                });

            } catch (Exception e) {
                final String error = e.getMessage() == null
                        ? "Unknown connection error" : e.getMessage();
                runOnUiThread(() -> {
                    if (requestGeneration != aiRequestGeneration || isFinishing()) return;
                    aiRequestInProgress = false;
                    updateStatus("AI CONNECTION FAILED.");
                    if (replyCallback != null) {
                        speakLocalized(
                                "AI જવાબ તૈયાર કરી શક્યું નથી. કોઈ મેસેજ મોકલ્યો નથી.",
                                "AI जवाब तैयार नहीं कर पाया। कोई संदेश नहीं भेजा गया।",
                                "I couldn't prepare the AI reply. No message was sent.");
                    } else {
                        addLine("SYSTEM", error);
                        speakLocalized(
                                "AI સેવા સાથે જોડાઈ શક્યો નથી. ઇન્ટરનેટ અથવા Publishable Key તપાસો.",
                                "AI सेवा से जुड़ नहीं पाया। इंटरनेट या Publishable Key जाँचें।",
                                "I couldn't connect to the AI service. Check your internet connection or Publishable Key.");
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
        aiRequestGeneration++;
        aiRequestInProgress = false;
        conversationHistory = new JSONArray();
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                .remove(HISTORY_KEY).apply();
        if (transcript != null) transcript.setText("JARVIS: Conversation memory cleared.");
        speakLocalized("Conversation memory સાફ કરી છે.", "Conversation memory साफ़ कर दी गई है।", "Conversation memory has been cleared.");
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
            try {
                startActivity(launch);
            } catch (Exception e) {
                speakLocalized(label + " ખોલી શક્યું નથી.", label + " नहीं खोल पाया।", "Couldn't open " + label + ".");
            }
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
        speakLocalized(
                "સમય, તારીખ, બેટરી પૂછો; YouTube, WhatsApp, Chrome અથવા કોઈ installed app ખોલવાનું કહો. Wi-Fi, Bluetooth, brightness, volume, alarm, camera, messages, Settings અને dialer ખોલી શકો. 'read notifications', 'explain notifications', 'reply to last message saying ...' અથવા 'reply smartly to last message' કહી શકો. બીજા પ્રશ્નો JARVIS AI ને પૂછો.",
                "समय, तारीख या बैटरी पूछें; YouTube, WhatsApp, Chrome या कोई installed app खोलने को कहें। Wi-Fi, Bluetooth, brightness, volume, alarm, camera, messages, Settings और dialer खोल सकते हैं। 'read notifications', 'explain notifications', 'reply to last message saying ...' या 'reply smartly to last message' कह सकते हैं। बाकी सवाल JARVIS AI से पूछें।",
                "Ask for the time, date or battery. Ask JARVIS to open YouTube, WhatsApp, Chrome or another installed app, or open Wi-Fi, Bluetooth, brightness, volume, alarm, camera, messages, Settings and the dialer. You can also say 'read notifications', 'explain notifications', 'reply to last message saying ...' or 'reply smartly to last message'. Ask JARVIS AI other questions.");
    }

    private boolean trySmartReplyToLastNotification(String raw) {
        String text = raw == null ? "" : raw.trim();
        boolean requested = text.matches("(?iu)^(?:reply|respond)(?:\\s+(?:naturally|smartly))?\\s+to\\s+(?:the\\s+)?(?:last|latest)\\s+message$")
                || text.matches("(?iu)^છેલ્લા\\s+(?:મેસેજ|સંદેશ)(?:નો|\\s+નો)\\s+(?:સમજીને|વિચારીને)\\s+જવાબ\\s+(?:મોકલ|આપ)$")
                || text.matches("(?iu)^आखिरी\\s+संदेश\\s+समझकर\\s+जवाब\\s+भेजो$");
        if (!requested) return false;
        if (!getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .getBoolean("notification_announcements_enabled", false) || !isNotificationAccessEnabled()) {
            speakLocalized("પહેલાં Manual Notification Read ચાલુ કરીને Notification Access મંજૂર કરો.", "पहले Manual Notification Read चालू करें और Notification Access की अनुमति दें।", "First turn on Manual Notification Read and grant Notification Access.");
            return true;
        }
        String targetNotificationKey = JarvisNotificationListener.getLatestMessageKey();
        String context = JarvisNotificationListener.getLatestMessageContext(targetNotificationKey);
        if (targetNotificationKey == null || context == null || context.trim().isEmpty()) {
            speakLocalized("છેલ્લી નોટિફિકેશનમાં સીધો Reply વિકલ્પ મળ્યો નથી અથવા તે જૂની છે.", "आखिरी notification में सीधा Reply विकल्प नहीं है या वह पुरानी है।", "The latest notification has no direct Reply option or it is no longer active.");
            return true;
        }
        String prompt = "Write one short, natural and polite reply to this incoming message. "
                + "Use the language of the incoming message where possible and the user's selected language "
                + localeTag + ". Keep it under 240 characters. Output only the message text, without quotes or explanation. Do not invent facts, "
                + "make commitments, or reveal private information.\n\n" + context;
        speakThen("આ મેસેજનું લખાણ AI service સુધી મોકલીને જવાબ તૈયાર કરીશ; પછી મેસેજ એપમાં મોકલવાનો પ્રયાસ કરીશ.",
                "JARVIS_SMART_REPLY_ANNOUNCEMENT", () -> askAI(prompt, reply -> {
            if (reply == null || reply.trim().isEmpty() || reply.trim().length() > 240) {
                speakLocalized("જવાબ યોગ્ય કદમાં તૈયાર થયો નથી. કોઈ મેસેજ મોકલ્યો નથી.", "जवाब सही लंबाई में तैयार नहीं हुआ। कोई मैसेज नहीं भेजा गया।", "The reply was not within the allowed length. No message was sent.");
            } else if (JarvisNotificationListener.replyToMessageKey(targetNotificationKey, context, reply)) {
                speakLocalized("AI એ જવાબ તૈયાર કર્યો અને મેસેજ એપને મોકલવાનો આદેશ આપ્યો.", "AI ने जवाब तैयार किया और मैसेज ऐप को भेजने का आदेश दिया।", "AI prepared the reply and issued the send action to the messaging app.");
            } else {
                speakLocalized("જવાબ તૈયાર થયો, પણ એપે સીધો Reply સ્વીકાર્યો નથી. જવાબ આ રહ્યો: " + reply, "जवाब तैयार हुआ, लेकिन ऐप ने सीधा Reply स्वीकार नहीं किया। जवाब यह है: " + reply, "The reply is ready, but the app did not accept a direct reply. Here is the draft: " + reply);
            }
        }));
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
            speakLocalized("જવાબમાં શું મોકલવું છે તે કહો.", "जवाब में क्या भेजना है, बताइए।", "Tell me what you want the reply to say.");
            return true;
        }
        if (!getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .getBoolean("notification_announcements_enabled", false) || !isNotificationAccessEnabled()) {
            speakLocalized("પહેલાં Manual Notification Read ચાલુ કરીને Notification Access મંજૂર કરો.", "पहले Manual Notification Read चालू करें और Notification Access की अनुमति दें।", "First turn on Manual Notification Read and grant Notification Access.");
            return true;
        }
        boolean sent = JarvisNotificationListener.replyToLatestMessage(reply);
        if (sent) {
            speakLocalized("જવાબ મોકલવાનો આદેશ મેસેજ એપને આપી દીધો.", "मैसेज ऐप को जवाब भेजने का आदेश दे दिया है।", "The messaging app has been given the reply-send action.");
        } else {
            speakLocalized("છેલ્લી નોટિફિકેશનમાં ઝડપી Reply વિકલ્પ મળ્યો નથી અથવા તે જૂની છે.", "आखिरी notification में Quick Reply विकल्प नहीं है या वह पुरानी है।", "The latest notification has no quick-reply option or is no longer active.");
        }
        return true;
    }

    private void readQueuedNotifications() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        if (!prefs.getBoolean("notification_announcements_enabled", false)) {
            speakLocalized("નોટિફિકેશન વાંચવાની સુવિધા બંધ છે. પહેલાં ચાલુ કરો.", "Notification पढ़ने की सुविधा बंद है। पहले इसे चालू करें।", "Manual notification reading is off. Turn it on first.");
            return;
        }
        if (!isNotificationAccessEnabled()) {
            speakLocalized("પહેલાં ફોનના Notification Access સેટિંગમાં JARVIS ને મંજૂરી આપો.", "पहले फोन की Notification Access settings में JARVIS को अनुमति दें।", "First allow JARVIS in the phone's Notification Access settings.");
            openNotificationAccessSettings();
            return;
        }
        try {
            JSONArray items = new JSONArray(prefs.getString("pending_notifications", "[]"));
            if (items.length() == 0) {
                speakLocalized("હાલમાં વાંચવા માટે કોઈ નવી નોટિફિકેશન નથી.", "अभी पढ़ने के लिए कोई नई notification नहीं है।", "There are no new notifications to read right now.");
                return;
            }
            StringBuilder summary = new StringBuilder("નવી નોટિફિકેશન્સ. ");
            java.util.HashMap<String, String> snapshotsToClear = new java.util.HashMap<>();
            int start = Math.max(0, items.length() - 8);
            for (int i = start; i < items.length(); i++) {
                JSONObject item = items.optJSONObject(i);
                if (item == null) continue;
                String key = item.optString("key", "");
                if (!key.isEmpty()) snapshotsToClear.put(key, item.toString());
                String app = item.optString("app", "એક એપ");
                String title = item.optString("title", "");
                String body = item.optString("text", "");
                summary.append(app).append(" માંથી. ");
                if (!title.isEmpty()) summary.append(title).append(". ");
                if (!body.isEmpty() && !body.equals(title)) summary.append(body).append(". ");
            }
            if (!ttsReady || tts == null) {
                updateStatus("TEXT-TO-SPEECH UNAVAILABLE. NOTIFICATIONS REMAIN QUEUED.");
                addLine("SYSTEM", "Text-to-speech is unavailable; saved notifications were not cleared.");
                return;
            }
            pendingNotificationBatchSnapshots = snapshotsToClear;
            addLine("JARVIS", summary.toString());
            updateStatus("READING SAVED NOTIFICATIONS.");
            int result = speakOnConfiguredRoute(summary.toString(),
                    "JARVIS_NOTIFICATION_BATCH");
            if (result == TextToSpeech.ERROR) pendingNotificationBatchSnapshots.clear();
        } catch (Exception e) {
            speakLocalized("નોટિફિકેશન વાંચી શક્યો નથી.", "Notification पढ़ नहीं सका।", "I couldn't read the notifications.");
        }
    }

    private void clearSpokenNotificationBatch() {
        if (pendingNotificationBatchSnapshots == null || pendingNotificationBatchSnapshots.isEmpty()) return;
        java.util.HashMap<String, String> completed = new java.util.HashMap<>(pendingNotificationBatchSnapshots);
        pendingNotificationBatchSnapshots.clear();
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        try {
            JSONArray current = new JSONArray(prefs.getString("pending_notifications", "[]"));
            JSONArray remaining = new JSONArray();
            for (int i = 0; i < current.length(); i++) {
                JSONObject item = current.optJSONObject(i);
                if (item == null) continue;
                String key = item.optString("key", "");
                String spokenSnapshot = completed.get(key);
                if (spokenSnapshot == null || !spokenSnapshot.equals(item.toString())) remaining.put(item);
            }
            prefs.edit().putString("pending_notifications", remaining.toString()).apply();
        } catch (Exception ignored) { }
    }

    private void explainQueuedNotifications() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        if (!prefs.getBoolean("notification_announcements_enabled", false)) {
            speakLocalized("નોટિફિકેશન વાંચવાની સુવિધા બંધ છે. પહેલાં ચાલુ કરો.", "Notification पढ़ने की सुविधा बंद है। पहले इसे चालू करें।", "Manual notification reading is off. Turn it on first.");
            return;
        }
        if (!isNotificationAccessEnabled()) {
            speakLocalized("પહેલાં Notification Access માં JARVIS ને મંજૂરી આપો.", "पहले Notification Access में JARVIS को अनुमति दें।", "First allow JARVIS in Notification Access.");
            openNotificationAccessSettings();
            return;
        }
        try {
            JSONArray items = new JSONArray(prefs.getString("pending_notifications", "[]"));
            if (items.length() == 0) {
                speakLocalized("સમજાવવા માટે કોઈ નવી નોટિફિકેશન નથી.", "समझाने के लिए कोई नई notification नहीं है।", "There are no new notifications to explain.");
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
            String notificationPrompt = prompt.toString();
            speakThen("તારી વિનંતી પ્રમાણે આ નોટિફિકેશનનું લખાણ સમજાવવા માટે AI service સુધી મોકલીશ.",
                    "JARVIS_NOTIFICATION_EXPLAIN_ANNOUNCEMENT", () -> askAI(notificationPrompt));
        } catch (Exception e) {
            speakLocalized("નોટિફિકેશન સમજાવી શક્યો નથી.", "Notification समझा नहीं सका।", "I couldn't explain the notifications.");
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
            speakLocalized("તમે કહેશો ત્યારે જ નોટિફિકેશન વાંચીશ.", "आप कहेंगे तभी notifications पढ़ूँगा।", "I'll read notifications only when you ask.");
            updateStatus("MANUAL NOTIFICATION READING ON.");
        } else {
            speakLocalized("નોટિફિકેશન વાંચવાનું બંધ કર્યું.", "Notification पढ़ना बंद कर दिया है।", "Manual notification reading is off.");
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
        if (jarvisEnabled && !getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .getBoolean("jarvis_enabled", false)) {
            jarvisEnabled = false;
            continuousConversationEnabled = false;
            refreshPowerButton();
            refreshConversationModeButton();
            updateStatus("JARVIS SESSION COULD NOT START. CHECK ANDROID PERMISSIONS.");
        }
        refreshNotificationToggle();
        refreshMessageAccessibilityButton();
        refreshDefaultPhoneButton();
        refreshBluetoothAudioButton();
        refreshCallMonitorButton();
        if (continuousConversationEnabled && jarvisEnabled && speechRecognizer == null
                && !settingsVisible && !aiRequestInProgress) listen();
    }

    @Override
    protected void onPause() {
        activityResumed = false;
        if (speechRecognizer != null) {
            try { speechRecognizer.cancel(); speechRecognizer.destroy(); } catch (Exception ignored) { }
            speechRecognizer = null;
        }
        super.onPause();
    }

    private void openNotificationAccessSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
            updateStatus("ENABLE JARVIS IN NOTIFICATION ACCESS, THEN RETURN.");
        } catch (Exception e) {
            speakLocalized("આ ફોનમાં Notification Access સેટિંગ ખોલી શકાતું નથી.", "इस फोन पर Notification Access settings नहीं खुल सकीं।", "Notification Access settings could not be opened on this phone.");
        }
    }

    @Override
    public void onBackPressed() {
        if (settingsVisible) showHomeScreen();
        else super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        aiRequestGeneration++;
        aiRequestInProgress = false;
        continuousConversationEnabled = false;
        stopCallMonitor();
        if (bluetoothAudioEnabled) disableBluetoothAudio();
        if (bluetoothScoReceiver != null) {
            try { unregisterReceiver(bluetoothScoReceiver); } catch (Exception ignored) { }
            bluetoothScoReceiver = null;
        }
        if (speechRecognizer != null) { try { speechRecognizer.cancel(); speechRecognizer.destroy(); } catch (Exception ignored) { } speechRecognizer = null; }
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
            float radius = Math.min(getWidth(), getHeight()) * 0.30f;
            float phase = (System.currentTimeMillis() % 9000L) / 9000f;
            float pulse = 0.97f + 0.035f * (float) Math.sin(phase * Math.PI * 2);
            float rotation = phase * 360f;

            // Soft volumetric glow behind the reactor.
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(new android.graphics.RadialGradient(cx, cy, radius * 1.75f,
                    new int[]{0x6645DFFF, 0x22319CCB, 0x00101930}, null,
                    android.graphics.Shader.TileMode.CLAMP));
            canvas.drawCircle(cx, cy, radius * 1.75f, paint);
            paint.setShader(null);

            // Layered elliptical rings create a perspective / hologram effect.
            android.graphics.RectF outer = new android.graphics.RectF(
                    cx - radius * 1.48f, cy - radius * 1.48f,
                    cx + radius * 1.48f, cy + radius * 1.48f);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(dp(1.2f));
            paint.setColor(0x5539BFEF);
            canvas.drawCircle(cx, cy, radius * 1.48f, paint);
            canvas.drawCircle(cx, cy, radius * 1.30f, paint);

            canvas.save();
            canvas.rotate(rotation, cx, cy);
            canvas.scale(1f, 0.30f, cx, cy);
            paint.setStrokeWidth(dp(2.4f));
            paint.setColor(0xCC72E7FF);
            canvas.drawArc(outer, 12f, 142f, false, paint);
            paint.setStrokeWidth(dp(1.2f));
            paint.setColor(0xAA39BFEF);
            canvas.drawArc(outer, 190f, 118f, false, paint);
            canvas.restore();

            canvas.save();
            canvas.rotate(-rotation * 0.62f, cx, cy);
            canvas.scale(1f, 0.48f, cx, cy);
            android.graphics.RectF middle = new android.graphics.RectF(
                    cx - radius * 1.12f, cy - radius * 1.12f,
                    cx + radius * 1.12f, cy + radius * 1.12f);
            paint.setStrokeWidth(dp(3));
            paint.setColor(0xFF39BFEF);
            canvas.drawArc(middle, 25f, 92f, false, paint);
            paint.setStrokeWidth(dp(1.5f));
            paint.setColor(0x8872E7FF);
            canvas.drawArc(middle, 205f, 112f, false, paint);
            canvas.restore();

            // Rotating reactor segments and fine radial details.
            android.graphics.RectF ring = new android.graphics.RectF(
                    cx - radius * pulse, cy - radius * pulse,
                    cx + radius * pulse, cy + radius * pulse);
            paint.setStrokeWidth(dp(4));
            paint.setColor(0xFF72E7FF);
            canvas.drawArc(ring, rotation, 88f, false, paint);
            canvas.drawArc(ring, rotation + 178f, 44f, false, paint);
            paint.setStrokeWidth(dp(1.5f));
            paint.setColor(0xAA4CCDF4);
            canvas.drawArc(ring, -rotation * 1.3f + 72f, 26f, false, paint);
            canvas.drawArc(ring, -rotation * 1.3f + 252f, 26f, false, paint);

            // Central luminous core with a shaded sphere instead of a flat disc.
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(new android.graphics.RadialGradient(
                    cx - radius * 0.20f, cy - radius * 0.22f, radius * 0.88f,
                    new int[]{0xFFE5FCFF, 0xFF55D6F5, 0xFF17658E, 0xFF071A33},
                    new float[]{0f, 0.20f, 0.62f, 1f}, android.graphics.Shader.TileMode.CLAMP));
            paint.setShadowLayer(dp(22), 0, 0, 0xCC26C8FF);
            canvas.drawCircle(cx, cy, radius * 0.56f, paint);
            paint.clearShadowLayer();
            paint.setShader(null);

            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1.5f));
            paint.setColor(0xFFD5F8FF);
            canvas.drawCircle(cx, cy, radius * 0.56f, paint);
            paint.setStrokeWidth(dp(1));
            paint.setColor(0x8872E7FF);
            canvas.drawCircle(cx, cy, radius * 0.43f, paint);

            // Six orbiting energy nodes move at different apparent depths.
            paint.setStyle(Paint.Style.FILL);
            for (int i = 0; i < 6; i++) {
                double angle = phase * Math.PI * 2 * (i % 2 == 0 ? 1 : -0.72)
                        + i * Math.PI / 3.0;
                float orbit = radius * (1.02f + (i % 2) * 0.16f);
                float x = cx + (float) Math.cos(angle) * orbit;
                float y = cy + (float) Math.sin(angle) * orbit * (0.55f + (i % 3) * 0.08f);
                paint.setColor(0xAA39BFEF);
                canvas.drawCircle(x, y, dp(7), paint);
                paint.setColor(0xFFE0FBFF);
                canvas.drawCircle(x, y, dp(2.4f), paint);
            }

            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
            paint.setTextSize(dp(34));
            paint.setColor(0xFF06233B);
            canvas.drawText("J", cx + dp(1), cy + dp(13), paint);
            paint.setColor(0xFFF0FDFF);
            canvas.drawText("J", cx, cy + dp(12), paint);
            if (isShown() && getWindowVisibility() == View.VISIBLE) postInvalidateDelayed(40);
        }
    }
}
