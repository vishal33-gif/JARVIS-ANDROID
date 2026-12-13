
package com.vishal.jarvis;

import android.content.Intent;
import android.telecom.Call;
import android.telecom.InCallService;

/** Telecom bridge for call state and user-controlled call actions. */
public class JarvisInCallService extends InCallService {

    static volatile Call currentCall;
    static volatile InCallActivity.UiListener uiListener;

    private static volatile JarvisInCallService activeService;

    private final Call.Callback callback = new Call.Callback() {
        @Override
        public void onStateChanged(Call call, int state) {
            if (state == Call.STATE_DISCONNECTED
                    || state == Call.STATE_DISCONNECTING) {
                if (currentCall == call) {
                    currentCall = null;
                }
            }

            InCallActivity.notifyUiChanged();
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        activeService = this;
    }

    static void setCallMuted(boolean muted) {
        JarvisInCallService service = activeService;

        if (service != null) {
            try {
                service.setMuted(muted);
            } catch (Exception ignored) {
            }
        }
    }

    @Override
    public void onCallAdded(Call call) {
        super.onCallAdded(call);

        currentCall = call;

        try {
            call.registerCallback(callback);
        } catch (Exception ignored) {
        }

        Intent intent = new Intent(this, InCallActivity.class);
        intent.addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_SINGLE_TOP
        );

        try {
            startActivity(intent);
        } catch (Exception ignored) {
            // Android may restrict background activity launches.
        }

        InCallActivity.notifyUiChanged();
    }

    @Override
    public void onCallRemoved(Call call) {
        try {
            call.unregisterCallback(callback);
        } catch (Exception ignored) {
        }

        if (currentCall == call) {
            currentCall = null;
        }

        InCallActivity.notifyUiChanged();
        super.onCallRemoved(call);
    }

    @Override
    public void onDestroy() {
        Call call = currentCall;

        if (call != null) {
            try {
                call.unregisterCallback(callback);
            } catch (Exception ignored) {
            }

            currentCall = null;
        }

        if (activeService == this) {
            activeService = null;
        }

        uiListener = null;

        super.onDestroy();
    }
}
