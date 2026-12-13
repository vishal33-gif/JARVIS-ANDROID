package com.vishal.jarvis;

import android.content.Intent;
import android.telecom.Call;
import android.telecom.InCallService;

import java.util.ArrayList;
import java.util.List;

/** Telecom bridge for call state and user-controlled call actions. */
public class JarvisInCallService extends InCallService {
    static volatile Call currentCall;
    static volatile InCallActivity.UiListener uiListener;
    private static volatile JarvisInCallService activeService;
    private final List<Call> trackedCalls = new ArrayList<>();

    @Override public void onCreate() {
        super.onCreate();
        activeService = this;
    }

    static void setCallMuted(boolean muted) {
        JarvisInCallService service = activeService;
        if (service != null) service.setMuted(muted);
    }

    private synchronized void chooseCurrentCall() {
        Call selected = null;
        // Prefer an active/ringing call, then the newest remaining call.
        for (int i = trackedCalls.size() - 1; i >= 0; i--) {
            Call call = trackedCalls.get(i);
            if (call == null) continue;
            int state = call.getState();
            if (state == Call.STATE_RINGING || state == Call.STATE_ACTIVE || state == Call.STATE_DIALING
                    || state == Call.STATE_CONNECTING) {
                selected = call;
                if (state == Call.STATE_RINGING || state == Call.STATE_ACTIVE) break;
            }
        }
        currentCall = selected;
    }

    @Override public synchronized void onDestroy() {
        for (Call call : new ArrayList<>(trackedCalls)) {
            try { call.unregisterCallback(callback); } catch (Exception ignored) { }
        }
        trackedCalls.clear();
        if (activeService == this) {
            activeService = null;
            currentCall = null;
            uiListener = null;
        }
        super.onDestroy();
    }

    private final Call.Callback callback = new Call.Callback() {
        @Override public void onStateChanged(Call call, int state) {
            synchronized (JarvisInCallService.this) {
                chooseCurrentCall();
            }
            InCallActivity.notifyUiChanged();
        }
    };

    @Override public synchronized void onCallAdded(Call call) {
        super.onCallAdded(call);
        if (call == null) return;
        if (!trackedCalls.contains(call)) {
            trackedCalls.add(call);
            call.registerCallback(callback);
        }
        chooseCurrentCall();
        Intent intent = new Intent(this, InCallActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_CLEAR_TOP
                | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        try { startActivity(intent); } catch (Exception ignored) {
            // Android may restrict background activity launches on some builds.
        }
        InCallActivity.notifyUiChanged();
    }

    @Override public synchronized void onCallRemoved(Call call) {
        if (call != null) {
            try { call.unregisterCallback(callback); } catch (Exception ignored) { }
            trackedCalls.remove(call);
        }
        chooseCurrentCall();
        InCallActivity.notifyUiChanged();
        super.onCallRemoved(call);
    }
}
