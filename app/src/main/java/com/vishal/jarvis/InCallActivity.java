package com.vishal.jarvis;

import android.app.Activity;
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
        mute = new Button(this); mute.setText("MUTE / UNMUTE");
        mute.setOnClickListener(v -> { Call c = JarvisInCallService.currentCall; if (c != null) { muted = !muted; JarvisInCallService.setCallMuted(muted); } });
        root.addView(mute);
        hangup = new Button(this); hangup.setText("END CALL");
        hangup.setOnClickListener(v -> { Call c = JarvisInCallService.currentCall; if (c != null) c.disconnect(); finish(); });
        root.addView(hangup);
        setContentView(root);
        JarvisInCallService.uiListener = uiCallback;
        refresh();
    }

    static void notifyUiChanged() {
        UiListener listener = JarvisInCallService.uiListener;
        if (listener != null) listener.refresh();
    }

    private void refresh() {
        runOnUiThread(() -> {
            Call c = JarvisInCallService.currentCall;
            if (c == null) { status.setText("NO ACTIVE CALL"); caller.setText(""); answer.setEnabled(false); reject.setEnabled(false); hangup.setEnabled(false); mute.setEnabled(false); return; }
            int state = c.getState();
            status.setText(state == Call.STATE_RINGING ? "INCOMING CALL" : state == Call.STATE_ACTIVE ? "CALL CONNECTED" : "CALL IN PROGRESS");
            String display = "Unknown caller";
            if (c.getDetails() != null && c.getDetails().getHandle() != null) display = c.getDetails().getHandle().getSchemeSpecificPart();
            caller.setText(display);
            boolean ringing = state == Call.STATE_RINGING;
            answer.setEnabled(ringing); reject.setEnabled(ringing); hangup.setEnabled(!ringing); mute.setEnabled(!ringing);
        });
    }

    @Override protected void onDestroy() {
        if (JarvisInCallService.uiListener == uiCallback) JarvisInCallService.uiListener = null;
        super.onDestroy();
    }
}
