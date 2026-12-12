package com.vishal.jarvis;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.os.Bundle;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.Locale;

/** One-shot message sending. It acts only on a user-armed message and exact text. */
public class JarvisMessageAccessibilityService extends AccessibilityService {
    private static final String PREFS = "jarvis_memory";
    private static final String[] SEND_LABELS = {
            "send", "send message", "મોકલો", "મેસેજ મોકલો", "भेजें", "भेजो", "send sms"
    };
    private boolean actionInProgress;

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (actionInProgress || event == null || getRootInActiveWindow() == null) return;
        android.content.SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        if (!prefs.getBoolean("message_send_armed", false)) return;

        long armedAt = prefs.getLong("message_send_created_at", 0L);
        if (armedAt == 0L || System.currentTimeMillis() - armedAt > 90_000L) {
            prefs.edit().putBoolean("message_send_armed", false).remove("message_send_package")
                    .remove("message_send_text").remove("message_send_created_at").apply();
            return;
        }
        String expectedPackage = prefs.getString("message_send_package", "");
        String currentPackage = event.getPackageName() == null ? "" : event.getPackageName().toString();
        if (expectedPackage.isEmpty() || !expectedPackage.equals(currentPackage)) return;

        String expectedText = prefs.getString("message_send_text", "");
        if (expectedText.trim().isEmpty()) return;

        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null || !containsExactMessage(root, expectedText)) return;

        AccessibilityNodeInfo sendButton = findSendButton(root);
        if (sendButton == null || !sendButton.isEnabled()) return;
        actionInProgress = true;
        boolean clicked = sendButton.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        if (clicked) {
            prefs.edit().putBoolean("message_send_armed", false)
                    .remove("message_send_package").remove("message_send_text")
                    .remove("message_send_created_at").apply();
            Intent back = new Intent(this, MainActivity.class);
            back.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            try { startActivity(back); } catch (Exception ignored) { }
        }
        actionInProgress = false;
    }

    private boolean containsExactMessage(AccessibilityNodeInfo node, String expected) {
        if (node == null) return false;
        CharSequence value = node.getText();
        if (value != null && normalize(value.toString()).equals(normalize(expected))) return true;
        for (int i = 0; i < node.getChildCount(); i++) {
            if (containsExactMessage(node.getChild(i), expected)) return true;
        }
        return false;
    }

    private AccessibilityNodeInfo findSendButton(AccessibilityNodeInfo node) {
        if (node == null) return null;
        String label = "";
        if (node.getText() != null) label += node.getText().toString() + " ";
        if (node.getContentDescription() != null) label += node.getContentDescription().toString();
        String normalized = normalize(label);
        boolean looksLikeSend = false;
        for (String sendLabel : SEND_LABELS) {
            if (normalized.contains(normalize(sendLabel))) { looksLikeSend = true; break; }
        }
        if (looksLikeSend) {
            AccessibilityNodeInfo current = node;
            for (int depth = 0; current != null && depth < 4; depth++) {
                if (current.isClickable() && current.isEnabled()) return current;
                current = current.getParent();
            }
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo found = findSendButton(node.getChild(i));
            if (found != null) return found;
        }
        return null;
    }

    private String normalize(String value) {
        return value == null ? "" : value.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    @Override public void onInterrupt() { }
}
