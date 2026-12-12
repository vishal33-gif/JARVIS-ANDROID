package com.vishal.jarvis;

import android.content.Intent;
import android.telecom.Call;
import android.telecom.InCallService;

/** Telecom bridge for call state and user-controlled call actions. */
public class JarvisInCallService extends InCallService {
    static volatile Call currentCall;
    static volatile InCallActivity.UiListener uiListener;
    private static volatile JarvisInCallService activeService;

    @Override public void onCreate() {
        super.onCreate();
        activeService = this;
    }

    static void setCallMuted(boolean muted) {
        JarvisInCallService service = activeService;
        if (service != null) service.setMuted(muted);
    }

    @Override public void onDestroy() {
        if (activeService == this) activeService = null;
        Call call = currentCall;
        if (call != null) {
            try { call.unregisterCallback(callback); } catch (Exception ignored) { }
            currentCall = null;
        }
        uiListener = null;
        super.onDestroy();
    }

    private final Call.Callback callback = new Call.Callback() {
        @Override public void onStateChanged(Call call, int state) {
            InCallActivity.notifyUiChanged();
            if (state == Call.STATE_DISCONNECTED) currentCall = null;
        }
    };

    @Override public void onCallAdded(Call call) {
        super.onCallAdded(call);
        currentCall = call;
        call.registerCallback(callback);
        Intent intent = new Intent(this, InCallActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        try {
            startActivity(intent);
        } catch (Exception ignored) {
            // Android may restrict background activity launches on some builds.
            // The system dialer UI remains responsible for the call if that happens.
        }
        InCallActivity.notifyUiChanged();
    }

    @Override public void onCallRemoved(Call call) {
        call.unregisterCallback(callback);
        if (currentCall == call) currentCall = null;
        InCallActivity.notifyUiChanged();
        super.onCallRemoved(call);
    }
}
