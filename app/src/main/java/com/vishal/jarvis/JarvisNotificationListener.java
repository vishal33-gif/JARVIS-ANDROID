package com.vishal.jarvis;

import android.app.Notification;
import android.app.RemoteInput;
import android.content.Intent;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Stores visible notification text locally for JARVIS to read only after
 * the user explicitly asks. It never speaks automatically on arrival.
 */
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

    private static final java.util.Set<String> REPLY_APPS = new java.util.HashSet<>(java.util.Arrays.asList(
            "com.whatsapp", "com.google.android.apps.messaging", "com.android.messaging",
            "org.telegram.messenger", "org.thoughtcrime.securesms", "com.facebook.orca",
            "com.instagram.android", "com.discord"));

    @Override
    public void onCreate() {
        super.onCreate();
        activeInstance = this;
    }

    public static String getLatestMessageKey() {
        JarvisNotificationListener service = activeInstance;
        if (service == null) return null;
        synchronized (service) {
            if (service.latestReplyAction == null || service.latestRemoteInputs == null
                    || System.currentTimeMillis() - service.latestReplyTimestamp > 15 * 60 * 1000L) return null;
            return service.latestReplyKey;
        }
    }

    public static boolean replyToLatestMessage(String replyText) {
        String key = getLatestMessageKey();
        return key != null && replyToMessageKey(key, replyText);
    }

    public static boolean replyToMessageKey(String expectedKey, String replyText) {
        JarvisNotificationListener service = activeInstance;
        return service != null && service.sendReplyForKey(expectedKey, null, replyText);
    }

    public static boolean replyToMessageKey(String expectedKey, String expectedContext, String replyText) {
        JarvisNotificationListener service = activeInstance;
        return service != null && service.sendReplyForKey(expectedKey, expectedContext, replyText);
    }

    public static void clearLatestReplyAction() {
        JarvisNotificationListener service = activeInstance;
        if (service != null) {
            synchronized (service) {
                service.latestReplyAction = null;
                service.latestRemoteInputs = null;
                service.latestReplyKey = "";
                service.latestReplyApp = "";
                service.latestReplyTitle = "";
                service.latestReplyText = "";
                service.latestReplyTimestamp = 0L;
            }
        }
    }

    public static String getLatestMessageContext() {
        return getLatestMessageContext(null);
    }

    public static String getLatestMessageContext(String expectedKey) {
        JarvisNotificationListener service = activeInstance;
        if (service == null) return null;
        synchronized (service) {
            if (service.latestReplyAction == null || service.latestRemoteInputs == null
                    || (expectedKey != null && !expectedKey.equals(service.latestReplyKey))
                    || System.currentTimeMillis() - service.latestReplyTimestamp > 15 * 60 * 1000L) return null;
            return "App: " + service.latestReplyApp + "\nSender/title: " + service.latestReplyTitle
                    + "\nVisible message: " + service.latestReplyText;
        }
    }

    private synchronized boolean sendReplyForKey(String expectedKey, String expectedContext, String replyText) {
        String currentContext = "App: " + latestReplyApp + "\nSender/title: " + latestReplyTitle
                + "\nVisible message: " + latestReplyText;
        if (expectedKey == null || !expectedKey.equals(latestReplyKey)
                || (expectedContext != null && !expectedContext.equals(currentContext))
                || replyText == null || replyText.trim().isEmpty() || latestReplyAction == null
                || latestRemoteInputs == null || System.currentTimeMillis() - latestReplyTimestamp > 15 * 60 * 1000L) {
            return false;
        }
        // Confirm the original notification is still active; never redirect an AI reply
        // to a newer notification that arrived while the draft was being generated.
        boolean stillActive = false;
        try {
            StatusBarNotification[] active = getActiveNotifications();
            if (active != null) for (StatusBarNotification notification : active) {
                if (notification != null && expectedKey.equals(notification.getKey())) {
                    stillActive = true;
                    break;
                }
            }
        } catch (Exception ignored) { }
        if (!stillActive) return false;
        try {
            Intent fillIn = new Intent();
            Bundle results = new Bundle();
            boolean hasFreeForm = false;
            for (RemoteInput input : latestRemoteInputs) {
                if (input != null && input.getAllowFreeFormInput()) {
                    results.putCharSequence(input.getResultKey(), replyText.trim());
                    hasFreeForm = true;
                }
            }
            if (!hasFreeForm) return false;
            RemoteInput.addResultsToIntent(latestRemoteInputs, fillIn, results);
            latestReplyAction.actionIntent.send(this, 0, fillIn);
            latestReplyAction = null;
            latestRemoteInputs = null;
            latestReplyKey = "";
            latestReplyApp = "";
            latestReplyTitle = "";
            latestReplyText = "";
            latestReplyTimestamp = 0L;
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
    public void onNotificationPosted(StatusBarNotification sbn, RankingMap rankingMap) {
        handleNotificationPosted(sbn);
    }

    private void handleNotificationPosted(StatusBarNotification sbn) {
        if (sbn == null || sbn.getPackageName() == null || sbn.getNotification() == null) return;
        // Queue visible notifications regardless of the manual-read toggle.
        // The toggle gates only explicit reading/reply commands, never capture.
        Notification n = sbn.getNotification();
        if (REPLY_APPS.contains(sbn.getPackageName())) {
            synchronized (this) {
                latestReplyAction = null;
                latestRemoteInputs = null;
                latestReplyKey = "";
                latestReplyApp = "";
                latestReplyTitle = "";
                latestReplyText = "";
                latestReplyTimestamp = 0L;
            }
        }
        if ((n.flags & (Notification.FLAG_ONGOING_EVENT | Notification.FLAG_GROUP_SUMMARY
                | Notification.FLAG_FOREGROUND_SERVICE)) != 0) return;

        Bundle extras = n.extras;
        if (extras == null) return;
        String title = clean(extras.getCharSequence(Notification.EXTRA_TITLE));
        String text = clean(extras.getCharSequence(Notification.EXTRA_BIG_TEXT));
        if (text.isEmpty()) text = clean(extras.getCharSequence(Notification.EXTRA_TEXT));
        if (text.isEmpty() && extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES) != null) {
            CharSequence[] lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
            StringBuilder joined = new StringBuilder();
            for (CharSequence line : lines) {
                String part = clean(line);
                if (!part.isEmpty()) {
                    if (joined.length() > 0) joined.append(". ");
                    joined.append(part);
                }
            }
            text = joined.toString();
        }
        if (title.isEmpty() && text.isEmpty()) return;
        if (title.length() > 180) title = title.substring(0, 180);
        if (text.length() > 600) text = text.substring(0, 600);

        // Do not retain likely one-time codes, banking or payment alerts.
        String sensitive = (title + " " + text).toLowerCase(java.util.Locale.ROOT);
        if (sensitive.matches("(?s).*(otp|one[- ]time password|verification( code)?|auth(entication)? code|two[- ]factor|2fa|2[- ]step|security|login|sign[- ]?in|pin code|access code|password|passcode|payment|bank|upi|transaction|debit|credit|card alert|netbanking|wallet|withdrawal|cash withdrawal|refund|purchase alert|balance|transfer|ઓટીપી|બેંક|પેમેન્ટ|વ્યવહાર|કાર્ડ|પાસવર્ડ|સુરક્ષા કોડ|ખાતામાંથી|ओटीपी|बैंक|भुगतान|पेमेंट|लेनदेन|डेबिट|क्रेडिट|कार्ड|पासवर्ड|सुरक्षा|लॉगिन|प्रवेश|सत्यापन|पिन|निकासी|रिफंड|बैलेंस|ट्रांसफर|खाता).*")) return;

        if (REPLY_APPS.contains(sbn.getPackageName()) && n.actions != null) {
            synchronized (this) {
                latestReplyAction = null;
                latestRemoteInputs = null;
                for (Notification.Action action : n.actions) {
                    if (action == null || action.actionIntent == null || action.getRemoteInputs() == null) continue;
                    for (RemoteInput input : action.getRemoteInputs()) {
                        if (input != null && input.getAllowFreeFormInput()) {
                            latestReplyAction = action;
                            latestRemoteInputs = action.getRemoteInputs();
                            latestReplyTimestamp = System.currentTimeMillis();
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
                    getPackageManager().getApplicationInfo(sbn.getPackageName(), 0)).toString();
        } catch (Exception ignored) { appName = sbn.getPackageName(); }
        synchronized (this) {
            if (sbn.getKey().equals(latestReplyKey)) latestReplyApp = appName;
        }

        synchronized (JarvisNotificationListener.class) {
            try {
                JSONArray old = new JSONArray(getSharedPreferences(PREFS, MODE_PRIVATE)
                        .getString(QUEUE_KEY, "[]"));
                JSONArray next = new JSONArray();
                // Keep only recent entries and avoid duplicate notifications.
                for (int i = Math.max(0, old.length() - (MAX_QUEUE - 1)); i < old.length(); i++) {
                    JSONObject item = old.optJSONObject(i);
                    if (item != null && !sbn.getKey().equals(item.optString("key"))) next.put(item);
                }
                JSONObject item = new JSONObject();
                item.put("key", sbn.getKey());
                item.put("app", appName);
                item.put("package", sbn.getPackageName());
                item.put("title", title);
                item.put("text", text);
                item.put("time", System.currentTimeMillis());
                next.put(item);
                getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                        .putString(QUEUE_KEY, next.toString()).apply();
            } catch (Exception ignored) { }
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
    public void onNotificationRemoved(StatusBarNotification sbn, RankingMap rankingMap) {
        handleNotificationRemoved(sbn);
    }

    private void handleNotificationRemoved(StatusBarNotification sbn) {
        synchronized (this) {
            if (sbn != null && sbn.getKey().equals(latestReplyKey)) {
                latestReplyAction = null;
                latestRemoteInputs = null;
                latestReplyKey = "";
                latestReplyApp = "";
                latestReplyTitle = "";
                latestReplyText = "";
                latestReplyTimestamp = 0L;
            }
        }
    }

    @Override public void onDestroy() {
        if (activeInstance == this) activeInstance = null;
        synchronized (this) {
            latestReplyAction = null;
            latestRemoteInputs = null;
            latestReplyKey = "";
            latestReplyApp = "";
            latestReplyTitle = "";
            latestReplyText = "";
            latestReplyTimestamp = 0L;
        }
        super.onDestroy();
    }
}
