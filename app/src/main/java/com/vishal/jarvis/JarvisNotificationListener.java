
package com.vishal.jarvis;

import android.app.Notification;
import android.app.RemoteInput;
import android.content.Intent;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

public class JarvisNotificationListener extends NotificationListenerService {

    private static final String PREFS = "jarvis_memory";
    private static final String QUEUE_KEY = "pending_notifications";
    private static final int MAX_QUEUE = 12;
    private static final long REPLY_EXPIRY = 15 * 60 * 1000L;

    private static volatile JarvisNotificationListener activeInstance;

    private Notification.Action latestReplyAction;
    private RemoteInput[] latestRemoteInputs;
    private long latestReplyTimestamp;
    private String latestReplyKey = "";
    private String latestReplyApp = "";
    private String latestReplyTitle = "";
    private String latestReplyText = "";

    private static final Set<String> REPLY_APPS = new HashSet<>(Arrays.asList(
            "com.whatsapp",
            "com.google.android.apps.messaging",
            "com.android.messaging",
            "org.telegram.messenger",
            "org.thoughtcrime.securesms",
            "com.facebook.orca",
            "com.instagram.android",
            "com.discord"
    ));

    @Override
    public void onCreate() {
        super.onCreate();
        activeInstance = this;
    }

    public static boolean replyToLatestMessage(String replyText) {
        JarvisNotificationListener service = activeInstance;
        return service != null && service.sendLatestReply(replyText);
    }

    public static void clearLatestReplyAction() {
        JarvisNotificationListener service = activeInstance;
        if (service != null) {
            synchronized (service) {
                service.clearReplyData();
            }
        }
    }

    public static String getLatestMessageContext() {
        JarvisNotificationListener service = activeInstance;
        if (service == null) return null;

        synchronized (service) {
            if (!service.isReplyValid()) return null;

            return "App: " + service.latestReplyApp
                    + "\nSender/title: " + service.latestReplyTitle
                    + "\nVisible message: " + service.latestReplyText;
        }
    }

    private boolean isReplyValid() {
        return latestReplyAction != null
                && latestRemoteInputs != null
                && !latestReplyKey.isEmpty()
                && System.currentTimeMillis() - latestReplyTimestamp <= REPLY_EXPIRY;
    }

    private boolean isLatestNotificationActive() {
        if (latestReplyKey.isEmpty()) return false;

        try {
            StatusBarNotification[] active = getActiveNotifications();
            if (active == null) return false;

            for (StatusBarNotification notification : active) {
                if (notification != null
                        && latestReplyKey.equals(notification.getKey())) {
                    return true;
                }
            }
        } catch (Exception ignored) {
        }

        return false;
    }

    private synchronized boolean sendLatestReply(String replyText) {
        if (replyText == null || replyText.trim().isEmpty()
                || !isReplyValid()
                || !isLatestNotificationActive()) {
            clearReplyData();
            return false;
        }

        try {
            Bundle results = new Bundle();
            boolean hasFreeForm = false;

            for (RemoteInput input : latestRemoteInputs) {
                if (input != null && input.getAllowFreeFormInput()) {
                    results.putCharSequence(
                            input.getResultKey(),
                            replyText.trim()
                    );
                    hasFreeForm = true;
                }
            }

            if (!hasFreeForm) return false;

            Intent fillIn = new Intent();

            RemoteInput.addResultsToIntent(
                    latestRemoteInputs,
                    fillIn,
                    results
            );

            latestReplyAction.actionIntent.send(this, 0, fillIn);

            clearReplyData();
            return true;

        } catch (Exception ignored) {
            clearReplyData();
            return false;
        }
    }

    private void clearReplyData() {
        latestReplyAction = null;
        latestRemoteInputs = null;
        latestReplyKey = "";
        latestReplyApp = "";
        latestReplyTitle = "";
        latestReplyText = "";
        latestReplyTimestamp = 0L;
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        handleNotificationPosted(sbn);
    }

    @Override
    public void onNotificationPosted(
            StatusBarNotification sbn,
            RankingMap rankingMap
    ) {
        handleNotificationPosted(sbn);
    }

    private void handleNotificationPosted(StatusBarNotification sbn) {
        if (sbn == null
                || sbn.getPackageName() == null
                || sbn.getNotification() == null) {
            return;
        }

        Notification notification = sbn.getNotification();
        String packageName = sbn.getPackageName();

        if (REPLY_APPS.contains(packageName)) {
            synchronized (this) {
                clearReplyData();
            }
        }

        if ((notification.flags & (
                Notification.FLAG_ONGOING_EVENT
                        | Notification.FLAG_GROUP_SUMMARY
                        | Notification.FLAG_FOREGROUND_SERVICE
        )) != 0) {
            return;
        }

        Bundle extras = notification.extras;
        if (extras == null) return;

        String title = clean(
                extras.getCharSequence(Notification.EXTRA_TITLE)
        );

        String text = clean(
                extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
        );

        if (text.isEmpty()) {
            text = clean(
                    extras.getCharSequence(Notification.EXTRA_TEXT)
            );
        }

        if (text.isEmpty()) {
            CharSequence[] lines =
                    extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);

            if (lines != null) {
                StringBuilder joined = new StringBuilder();

                for (CharSequence line : lines) {
                    String part = clean(line);

                    if (!part.isEmpty()) {
                        if (joined.length() > 0) {
                            joined.append(". ");
                        }
                        joined.append(part);
                    }
                }

                text = joined.toString();
            }
        }

        if (title.isEmpty() && text.isEmpty()) return;

        if (title.length() > 180) {
            title = title.substring(0, 180);
        }

        if (text.length() > 600) {
            text = text.substring(0, 600);
        }

        String sensitive = (title + " " + text)
                .toLowerCase(Locale.ROOT);

        if (sensitive.matches(
                "(?s).*(otp|one[- ]time password|verification code"
                        + "|security code|payment|bank|upi"
                        + "|ઓટીપી|બેંક|પેમેન્ટ).*"
        )) {
            return;
        }

        String appName;

        try {
            appName = getPackageManager().getApplicationLabel(
                    getPackageManager().getApplicationInfo(packageName, 0)
            ).toString();
        } catch (Exception ignored) {
            appName = packageName;
        }

        if (REPLY_APPS.contains(packageName)
                && notification.actions != null) {

            synchronized (this) {
                for (Notification.Action action : notification.actions) {
                    if (action == null
                            || action.actionIntent == null
                            || action.getRemoteInputs() == null) {
                        continue;
                    }

                    boolean supportsTextReply = false;

                    for (RemoteInput input : action.getRemoteInputs()) {
                        if (input != null && input.getAllowFreeFormInput()) {
                            supportsTextReply = true;
                            break;
                        }
                    }

                    if (supportsTextReply) {
                        latestReplyAction = action;
                        latestRemoteInputs = action.getRemoteInputs();
                        latestReplyTimestamp = System.currentTimeMillis();
                        latestReplyKey = sbn.getKey();
                        latestReplyApp = appName;
                        latestReplyTitle = title;
                        latestReplyText = text;
                        break;
                    }
                }
            }
        }

        // Save visible notifications even when manual reading is OFF.
        // This service never speaks automatically.
        synchronized (JarvisNotificationListener.class) {
            try {
                JSONArray old = new JSONArray(
                        getSharedPreferences(PREFS, MODE_PRIVATE)
                                .getString(QUEUE_KEY, "[]")
                );

                JSONArray next = new JSONArray();

                for (int i = Math.max(0, old.length() - (MAX_QUEUE - 1));
                     i < old.length(); i++) {

                    JSONObject item = old.optJSONObject(i);

                    if (item != null
                            && !sbn.getKey().equals(item.optString("key"))) {
                        next.put(item);
                    }
                }

                JSONObject item = new JSONObject();
                item.put("key", sbn.getKey());
                item.put("app", appName);
                item.put("package", packageName);
                item.put("title", title);
                item.put("text", text);
                item.put("time", System.currentTimeMillis());

                next.put(item);

                getSharedPreferences(PREFS, MODE_PRIVATE)
                        .edit()
                        .putString(QUEUE_KEY, next.toString())
                        .apply();

            } catch (Exception ignored) {
            }
        }
    }

    private String clean(CharSequence value) {
        if (value == null) return "";
        return value.toString().replaceAll("\\s+", " ").trim();
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        handleNotificationRemoved(sbn);
    }

    @Override
    public void onNotificationRemoved(
            StatusBarNotification sbn,
            RankingMap rankingMap
    ) {
        handleNotificationRemoved(sbn);
    }

    private void handleNotificationRemoved(StatusBarNotification sbn) {
        synchronized (this) {
            if (sbn != null
                    && sbn.getKey().equals(latestReplyKey)) {
                clearReplyData();
            }
        }
    }

    @Override
    public void onDestroy() {
        if (activeInstance == this) {
            activeInstance = null;
        }

        synchronized (this) {
            clearReplyData();
        }

        super.onDestroy();
    }
}
    
