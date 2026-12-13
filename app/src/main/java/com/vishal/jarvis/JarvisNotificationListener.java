package com.vishal.jarvis;

import android.app.Notification;
import android.app.RemoteInput;
import android.content.Intent;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import org.json.JSONArray;
import org.json.JSONObject;

public class JarvisNotificationListener extends NotificationListenerService {
    private static final String PREFS = "jarvis_memory";
    private static final String QUEUE_KEY = "pending_notifications";
    private static final int MAX_QUEUE = 12;
    private static volatile JarvisNotificationListener activeInstance;

    private Notification.Action latestReplyAction;
    private RemoteInput[] latestRemoteInputs;
    private long latestReplyTimestamp;
    private String latestReplyKey = "";
    private String latestReplyApp = "";
    private String latestReplyTitle = "";
    private String latestReplyText = "";

    private static final java.util.Set<String> REPLY_APPS =
            new java.util.HashSet<>(java.util.Arrays.asList(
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

    private void clearReplyData() {
        latestReplyAction = null;
        latestRemoteInputs = null;
        latestReplyKey = "";
        latestReplyApp = "";
        latestReplyTitle = "";
        latestReplyText = "";
        latestReplyTimestamp = 0L;
    }

    public static String getLatestMessageContext() {
        JarvisNotificationListener service = activeInstance;
        if (service == null) return null;

        synchronized (service) {
            if (service.latestReplyAction == null
                    || service.latestRemoteInputs == null
                    || System.currentTimeMillis() - service.latestReplyTimestamp
                    > 15 * 60 * 1000L) {
                return null;
            }

            return "App: " + service.latestReplyApp
                    + "\nSender/title: " + service.latestReplyTitle
                    + "\nVisible message: " + service.latestReplyText;
        }
    }

    private synchronized boolean sendLatestReply(String replyText) {
        if (replyText == null || replyText.trim().isEmpty()
                || latestReplyAction == null
                || latestRemoteInputs == null
                || System.currentTimeMillis() - latestReplyTimestamp
                > 15 * 60 * 1000L) {
            return false;
        }

        try {
            Intent fillIn = new Intent();
            Bundle results = new Bundle();
            boolean hasFreeForm = false;

            for (RemoteInput input : latestRemoteInputs) {
                if (input != null && input.getAllowFreeFormInput()) {
                    results.putCharSequence(
                            input.getResultKey(), replyText.trim());
                    hasFreeForm = true;
                }
            }

            if (!hasFreeForm) return false;

            RemoteInput.addResultsToIntent(
                    latestRemoteInputs, fillIn, results);

            latestReplyAction.actionIntent.send(this, 0, fillIn);
            clearReplyData();

            return true;

        } catch (Exception ignored) {
            return false;
        }
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        handleNotificationPosted(sbn);
    }

    @Override
    public void onNotificationPosted(
            StatusBarNotification sbn, RankingMap rankingMap) {
        handleNotificationPosted(sbn);
    }

    private void handleNotificationPosted(StatusBarNotification sbn) {

        if (sbn == null || sbn.getPackageName() == null
                || sbn.getNotification() == null) {
            return;
        }

        // IMPORTANT:
        // Do not check notification_announcements_enabled here.
        // Notifications must be queued even when automatic announcements are OFF.

        Notification n = sbn.getNotification();

        if (REPLY_APPS.contains(sbn.getPackageName())) {
            synchronized (this) {
                clearReplyData();
            }
        }

        if ((n.flags & (Notification.FLAG_ONGOING_EVENT
                | Notification.FLAG_GROUP_SUMMARY
                | Notification.FLAG_FOREGROUND_SERVICE)) != 0) {
            return;
        }

        Bundle extras = n.extras;
        if (extras == null) return;

        String title = clean(
                extras.getCharSequence(Notification.EXTRA_TITLE));

        String text = clean(
                extras.getCharSequence(Notification.EXTRA_BIG_TEXT));

        if (text.isEmpty()) {
            text = clean(
                    extras.getCharSequence(Notification.EXTRA_TEXT));
        }

        if (text.isEmpty()
                && extras.getCharSequenceArray(
                Notification.EXTRA_TEXT_LINES) != null) {

            CharSequence[] lines =
                    extras.getCharSequenceArray(
                            Notification.EXTRA_TEXT_LINES);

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

        if (title.isEmpty() && text.isEmpty()) return;

        if (title.length() > 180) {
            title = title.substring(0, 180);
        }

        if (text.length() > 600) {
            text = text.substring(0, 600);
        }

        // Do not retain likely OTP, banking or payment alerts.
        String sensitive =
                (title + " " + text).toLowerCase(
                        java.util.Locale.ROOT);

        if (sensitive.matches(
                "(?s).*(otp|one[- ]time password|verification code"
                        + "|security code|payment|bank|upi"
                        + "|ઓટીપી|બેંક|પેમેન્ટ).*")) {
            return;
        }

        // Save supported quick-reply action for explicit user commands.
        if (REPLY_APPS.contains(sbn.getPackageName())
                && n.actions != null) {

            synchronized (this) {
                clearReplyData();

                for (Notification.Action action : n.actions) {

                    if (action == null
                            || action.actionIntent == null
                            || action.getRemoteInputs() == null) {
                        continue;
                    }

                    for (RemoteInput input : action.getRemoteInputs()) {

                        if (input != null
                                && input.getAllowFreeFormInput()) {

                            latestReplyAction = action;
                            latestRemoteInputs = action.getRemoteInputs();
                            latestReplyTimestamp =
                                    System.currentTimeMillis();

                            latestReplyKey = sbn.getKey();
                            latestReplyApp = sbn.getPackageName();
                            latestReplyTitle = title;
                            latestReplyText = text;

                            break;
                        }
                    }

                    if (latestReplyAction != null) break;
                }
            }
        }

        String appName;

        try {
            appName = getPackageManager().getApplicationLabel(
                    getPackageManager().getApplicationInfo(
                            sbn.getPackageName(), 0)
            ).toString();

        } catch (Exception ignored) {
            appName = sbn.getPackageName();
        }

        synchronized (this) {
            if (sbn.getKey().equals(latestReplyKey)) {
                latestReplyApp = appName;
            }
        }

        // Store visible notification text locally.
        synchronized (JarvisNotificationListener.class) {
            try {
                JSONArray old = new JSONArray(
                        getSharedPreferences(PREFS, MODE_PRIVATE)
                                .getString(QUEUE_KEY, "[]"));

                JSONArray next = new JSONArray();

                // Keep recent entries and avoid duplicates.
                for (int i = Math.max(
                        0, old.length() - (MAX_QUEUE - 1));
                     i < old.length(); i++) {

                    JSONObject item = old.optJSONObject(i);

                    if (item != null
                            && !sbn.getKey().equals(
                            item.optString("key"))) {
                        next.put(item);
                    }
                }

                JSONObject item = new JSONObject();

                item.put("key", sbn.getKey());
                item.put("app", appName);
                item.put("package", sbn.getPackageName());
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

        return value.toString()
                .replaceAll("\\s+", " ")
                .trim();
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        handleNotificationRemoved(sbn);
    }

    @Override
    public void onNotificationRemoved(
            StatusBarNotification sbn, RankingMap rankingMap) {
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
