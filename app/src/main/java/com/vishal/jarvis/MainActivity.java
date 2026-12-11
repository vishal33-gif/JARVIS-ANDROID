
package com.vishal.jarvis;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Bundle;
import android.speech.RecognizerIntent;
import android.speech.tts.TextToSpeech;
import android.view.Gravity;
import android.view.View;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.widget.*;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
public class MainActivity extends Activity {
    private static final int SPEECH_REQUEST = 10;
    private static final int AUDIO_PERMISSION = 11;
    private TextToSpeech tts;
    private TextView status, transcript;
    private EditText commandInput;
    private Spinner language;
    private String localeTag = "gu-IN";
    private boolean ttsReady = false;
private final ExecutorService aiExecutor =
        Executors.newSingleThreadExecutor();

private static final String AI_URL =
        "https://qggzkveiwrrbgilwxkmx.supabase.co/functions/v1/jarvis-chat";
    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        buildScreen();
        tts = new TextToSpeech(this, result -> {
            ttsReady = result == TextToSpeech.SUCCESS;
            if (ttsReady) {
                setVoiceLanguage();
                updateStatus("SYSTEM ONLINE — TAP THE MIC OR TYPE A COMMAND.");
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
        title.setTypeface(null, 1);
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

        LinearLayout telemetry = new LinearLayout (this);
        telemetry.setOrientation(LinearLayout.HORIZONTAL);
        telemetry.setGravity(Gravity.CENTER);
        telemetry.setPadding(0, dp(4), 0, dp(10));
        telemetry.addView(infoPanel("VOICE", "READY"),
            new LinearLayout.LayoutParams(0, dp(62), 1));
        telemetry.addView(infoPanel("MODE", "LOCAL"),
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
        String[] langs = {"Gujarati", "Hindi", "English"};
        language.setAdapter(new ArrayAdapter<String>(
            this, android.R.layout.simple_spinner_dropdown_item, langs));
        page.addView(language, full());

        language.setOnItemSelectedListener(
            new AdapterView.OnItemSelectedListener() {
                public void onItemSelected(
                    AdapterView<?> p, View v, int pos, long id) {
                    localeTag = pos == 0 ? "gu-IN"
                        : pos == 1 ? "hi-IN" : "en-US";
                    setVoiceLanguage();
                }
                public void onNothingSelected(AdapterView<?> p) { }
            });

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

        commandInput = new EditText(this);
        commandInput.setSingleLine(true);
        commandInput.setTextSize(16);
        commandInput.setHint("Type a command...");
        page.addView(commandInput, full());

        Button send = new Button(this);
        send.setText("RUN COMMAND");
        styleActionButton(send);
        page.addView(send, full());
        send.setOnClickListener(v -> {
            String value = commandInput.getText().toString().trim();
            if (!value.isEmpty()) {
                commandInput.setText("");
                handleCommand(value);
            }
        });

        commandInput.setOnEditorActionListener((v, action, event) -> {
            String value = commandInput.getText().toString().trim();
            if (!value.isEmpty()) {
                commandInput.setText("");
                handleCommand(value);
                return true;
            }
            return false;
        });

        TextView historyTitle = new TextView(this);
        historyTitle.setText("CONVERSATION");
        historyTitle.setTextSize(16);
        historyTitle.setTypeface(null, 1);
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

        TextView note = new TextView(this);
        note.setText("CURRENT BUILD: Tap-to-talk and local phone commands. Open-ended AI chat and an always-on wake word are not connected yet.");
        note.setTextSize(12);
        note.setTextColor(0xFF756B86);
        note.setPadding(0, dp(16), 0, 0);
        page.addView(note, full());
        setContentView(scroll);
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
        bottom.setTypeface(null, 1);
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
        return (int)(value * getResources().getDisplayMetrics()
            .density + 0.5f);
    }

    private void setVoiceLanguage() {
        if (ttsReady && tts != null) {
            tts.setLanguage(Locale.forLanguageTag(localeTag));
            tts.setSpeechRate(0.90f);
            tts.setPitch(0.82f);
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

    private void speak(String text) {
        updateStatus("RESPONSE READY");
        addLine("JARVIS", text);
        if (ttsReady && tts != null) {
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "JARVIS_REPLY");
        }
    }

    private void listen() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(
                new String[]{Manifest.permission.RECORD_AUDIO},
                AUDIO_PERMISSION
            );
            return;
        }

        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(
            RecognizerIntent.EXTRA_LANGUAGE_MODEL,
            RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
        );
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, localeTag);
        intent.putExtra(RecognizerIntent.EXTRA_PROMPT, promptForLanguage());

        try {
            startActivityForResult(intent, SPEECH_REQUEST);
        } catch (Exception e) {
            speak("આ ફોનમાં speech recognition service ઉપલબ્ધ નથી.");
        }
    }

    private String promptForLanguage() {
        if ("hi-IN".equals(localeTag)) return "बोलिए, मैं सुन रही हूँ";
        if ("en-US".equals(localeTag)) return "Speak, I am listening";
        return "હા સર, બોલો.";
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);

        if (request == SPEECH_REQUEST && result == RESULT_OK && data != null) {
            ArrayList<String> matches =
                data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);

            if (matches != null && !matches.isEmpty()) {
                handleCommand(matches.get(0));
            } else {
                updateStatus("PLEASE TRY SPEAKING AGAIN.");
            }
        }
    }

    private void handleCommand(String raw) {
        String q = raw.toLowerCase(Locale.ROOT);
        addLine("YOU", raw);

        if (containsAny(q, "સમય", "વખત", "time", "समय", "वक्त")) {
            String now = new SimpleDateFormat(
                "hh:mm a", Locale.getDefault()
            ).format(new Date());
            speak("હમણાં સમય " + now + " છે.");

        } else if (containsAny(q, "તારીખ", "date", "दिनांक", "तारीख")) {
            String today = new SimpleDateFormat(
                "dd MMMM yyyy", Locale.getDefault()
            ).format(new Date());
            speak("આજની તારીખ " + today + " છે.");

        } else if (containsAny(q, "બેટરી", "battery", "बैटरी")) {
            BatteryManager bm =
                (BatteryManager) getSystemService(BATTERY_SERVICE);
            int level = bm.getIntProperty(
                BatteryManager.BATTERY_PROPERTY_CAPACITY
            );
            speak("બેટરી " + level + " ટકા છે.");

        } else if (containsAny(q, "યુટ્યુબ", "youtube")) {
            openPackage("com.google.android.youtube", "YouTube");

        } else if (containsAny(q, "વોટ્સએપ", "whatsapp")) {
            openPackage("com.whatsapp", "WhatsApp");

        } else if (containsAny(q, "ક્રોમ", "chrome", "browser")) {
            openPackage("com.android.chrome", "Chrome");

        } else if (containsAny(q, "મેપ", "maps", "નકશો")) {
            openPackage("com.google.android.apps.maps", "Maps");

        } else if (containsAny(q, "સેટિંગ", "settings", "सेटिंग")) {
            speak("Settings ખોલું છું.");
            startActivity(new Intent(
                android.provider.Settings.ACTION_SETTINGS
            ));

        } else if (containsAny(q, "કોલ", "ફોન કરો", "call", "कॉल", "dial")) {
            speak("ફોન ડાયલર ખોલું છું. નંબર ચકાસીને તમે જાતે કોલ કરો.");
            startActivity(new Intent(Intent.ACTION_DIAL, Uri.parse("tel:")));

        } else if (containsAny(q, "હેલો", "નમસ્તે", "hello",
                "નમસ્કાર", "नमस्ते", "हेलो") || q.trim().equals("hi")) {
            speak("હા સર, બોલો. હું સાંભળું છું.");

        } else if (containsAny(q, "jarvis", "જાર્વિસ", "जार्विस")) {
            speak("હા સર, બોલો.");
        } else {
            askAI(raw);
        }
    }

    private boolean containsAny(String value, String... words) {
        for (String word : words) {
            if (value.contains(word)) return true;
        }
        return false;
    }

    private void openPackage(String packageName, String label) {
        Intent launch = getPackageManager().getLaunchIntentForPackage(packageName);

        if (launch != null) {
            speak(label + " ખોલું છું.");
            startActivity(launch);
        } else {
            speak(label + " તમારા ફોનમાં ઇન્સ્ટોલ નથી.");
        }
    }

    private void showHelp() {
        String help =
            "સમય / time, તારીખ / date, બેટરી / battery, " +
            "YouTube ખોલો, WhatsApp ખોલો, Chrome ખોલો, " +
            "Maps ખોલો, Settings ખોલો, ફોન ડાયલર ખોલો.";
        speak(help);
    }

    @Override
    protected void onDestroy() {
        if (tts != null) {
            tts.stop();
            tts.shutdown();
        }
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
            paint.setTypeface(Typeface.create(
                "sans-serif", Typeface.BOLD
            ));
            paint.setTextSize(dp(23));
            canvas.drawText("J", cx, cy + dp(8), paint);

            paint.setTextSize(dp(10));
            paint.setColor(0xFFB7F3FF);
            canvas.drawText("SYSTEM ONLINE", cx, cy + radius + dp(25), paint);
        }
    }
}
