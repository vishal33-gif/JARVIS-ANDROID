
package com.vishal.jarvis;

import android.app.Activity;
import android.os.Bundle;
import android.telecom.Call;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

public class InCallActivity extends Activity {

    interface UiListener {
        void refresh();
    }

    private TextView status;
    private TextView caller;
    private Button answer;
    private Button reject;
    private Button hangup;
    private Button mute;

    private boolean muted;
    private boolean destroyed;

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setPadding(24, 32, 24, 32);
        root.setBackgroundColor(0xFF071426);

        status = new TextView(this);
        status.setTextColor(0xFF72E7FF);
        status.setTextSize(22);
        status.setGravity(Gravity.CENTER);
        root.addView(status);

        caller = new TextView(this);
        caller.setTextColor(0xFFFFFFFF);
        caller.setTextSize(18);
        caller.setGravity(Gravity.CENTER);
        root.addView(caller);

        TextView limitation = new TextView(this);
        limitation.setText(
                "CALL CONTROLS ONLY\n" +
                "JARVIS cannot yet hear or speak to the caller " +
                "on a regular SIM call."
        );
        limitation.setTextColor(0xFFFFD28A);
        limitation.setTextSize(13);
        limitation.setGravity(Gravity.CENTER);
        limitation.setPadding(0, 16, 0, 16);
        root.addView(limitation);

        answer = new Button(this);
        answer.setText("ANSWER");
        answer.setOnClickListener(v -> {
            Call c = JarvisInCallService.currentCall;
            if (c != null && c.getState() == Call.STATE_RINGING) {
                c.answer(0);
            }
            refresh();
        });
        root.addView(answer);

        reject = new Button(this);
        reject.setText("REJECT");
        reject.setOnClickListener(v -> {
            Call c = JarvisInCallService.currentCall;
            if (c != null && c.getState() == Call.STATE_RINGING) {
                c.reject(false, null);
            }
            finish();
        });
        root.addView(reject);

        mute = new Button(this);
        mute.setOnClickListener(v -> {
            Call c = JarvisInCallService.currentCall;
            if (c != null && c.getState() == Call.STATE_ACTIVE) {
                muted = !muted;
                JarvisInCallService.setCallMuted(muted);
                updateMuteButton();
            }
        });
        root.addView(mute);

        hangup = new Button(this);
        hangup.setText("END CALL");
        hangup.setOnClickListener(v -> {
            Call c = JarvisInCallService.currentCall;
            if (c != null) {
                c.disconnect();
            }
            finish();
        });
        root.addView(hangup);

        setContentView(root);

        JarvisInCallService.uiListener = this::refresh;
        refresh();
    }

    static void notifyUiChanged() {
        UiListener listener = JarvisInCallService.uiListener;
        if (listener != null) {
            listener.refresh();
        }
    }

    private void updateMuteButton() {
        if (mute != null) {
            mute.setText(muted ? "UNMUTE" : "MUTE");
        }
    }

    private void refresh() {
        if (destroyed) return;

        runOnUiThread(() -> {
            if (destroyed || isFinishing()) return;

            Call c = JarvisInCallService.currentCall;

            if (c == null) {
                status.setText("NO ACTIVE CALL");
                caller.setText("");

                answer.setEnabled(false);
                reject.setEnabled(false);
                hangup.setEnabled(false);
                mute.setEnabled(false);

                finish();
                return;
            }

            int state = c.getState();

            if (state == Call.STATE_RINGING) {
                status.setText("INCOMING CALL");
            } else if (state == Call.STATE_ACTIVE) {
                status.setText("CALL CONNECTED");
            } else {
                status.setText("CALL IN PROGRESS");
            }

            String display = "Unknown caller";

            if (c.getDetails() != null
                    && c.getDetails().getHandle() != null) {
                String number = c.getDetails()
                        .getHandle()
                        .getSchemeSpecificPart();

                if (number != null && !number.trim().isEmpty()) {
                    display = number;
                }
            }

            caller.setText(display);

            boolean ringing = state == Call.STATE_RINGING;
            boolean active = state == Call.STATE_ACTIVE;

            answer.setEnabled(ringing);
            reject.setEnabled(ringing);
            hangup.setEnabled(true);
            mute.setEnabled(active);

            updateMuteButton();
        });
    }

    @Override
    protected void onDestroy() {
        destroyed = true;

        if (JarvisInCallService.uiListener != null) {
            JarvisInCallService.uiListener = null;
        }

        super.onDestroy();
    }
}
                
