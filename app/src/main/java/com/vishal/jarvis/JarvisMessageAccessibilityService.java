package com.vishal.jarvis;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.Locale;

/**
 * One-shot message sender. It acts only after an explicit user command and
 * only when the selected app, visible recipient, and editable draft all match.
 */
public class JarvisMessageAccessibilityService extends AccessibilityService {
    private static final String PREFS = "jarvis_memory";
    private static final String[] SEND_LABELS = {
            "send", "send message", "મોકલો", "મેસેજ મોકલો", "भेजें", "भेजो", "send sms"
    };
    private boolean actionInProgress;

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (actionInProgress || event == null) return;
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        if (!prefs.getBoolean("message_send_armed", false)) return;

        long armedAt = prefs.getLong("message_send_created_at", 0L);
        if (armedAt == 0L || System.currentTimeMillis() - armedAt > 90_000L) {
            clearArmedMessage(prefs);
            return;
        }

        String expectedPackage = prefs.getString("message_send_package", "");
        String currentPackage = event.getPackageName() == null
                ? "" : event.getPackageName().toString();
        if (expectedPackage.isEmpty() || !expectedPackage.equals(currentPackage)) return;

        String expectedText = prefs.getString("message_send_text", "");
        String expectedRecipient = digitsOnly(
                prefs.getString("message_send_recipient", ""));
        if (expectedText.trim().isEmpty() || expectedRecipient.length() < 8) return;

        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return;

        // Fail closed: require both the intended recipient to be visible and
        // the exact message to be inside an editable compose field.
        if (!containsRecipientInHeader(root, expectedRecipient)
                || !containsExactEditableDraft(root, expectedText)) return;

        AccessibilityNodeInfo sendButton = findSendButton(root);
        if (sendButton == null || !sendButton.isEnabled()) return;

        actionInProgress = true;
        try {
            boolean clicked = sendButton.performAction(AccessibilityNodeInfo.ACTION_CLICK);
            if (clicked) {
                clearArmedMessage(prefs);
                Intent back = new Intent(this, MainActivity.class);
                back.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_CLEAR_TOP
                        | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                try { startActivity(back); } catch (Exception ignored) { }
            }
        } finally {
            actionInProgress = false;
        }
    }

    private void clearArmedMessage(SharedPreferences prefs) {
        prefs.edit().putBoolean("message_send_armed", false)
                .remove("message_send_package")
                .remove("message_send_text")
                .remove("message_send_recipient")
                .remove("message_send_created_at")
                .apply();
    }


    private boolean containsRecipientInHeader(AccessibilityNodeInfo node, String expectedDigits) {
        if (node == null) return false;
        Rect bounds = new Rect();
        node.getBoundsInScreen(bounds);
        int screenHeight = getResources().getDisplayMetrics().heightPixels;
        // Only accept the number from the conversation header area, not from
        // old message text elsewhere in the chat history.
        if (bounds.top >= 0 && bounds.top <= screenHeight * 0.38f
                && (matchesRecipient(node.getText(), expectedDigits)
                || matchesRecipient(node.getContentDescription(), expectedDigits))) return true;
        for (int i = 0; i < node.getChildCount(); i++) {
            if (containsRecipientInHeader(node.getChild(i), expectedDigits)) return true;
        }
        return false;
    }

    private boolean containsRecipient(AccessibilityNodeInfo node, String expectedDigits) {
        if (node == null) return false;
        if (matchesRecipient(node.getText(), expectedDigits)
                || matchesRecipient(node.getContentDescription(), expectedDigits)) return true;
        for (int i = 0; i < node.getChildCount(); i++) {
            if (containsRecipient(node.getChild(i), expectedDigits)) return true;
        }
        return false;
    }

    private boolean matchesRecipient(CharSequence value, String expectedDigits) {
        if (value == null) return false;
        String visible = digitsOnly(value.toString());
        if (visible.length() < 8) return false;
        // Phone UIs may display country prefixes or local formatting differently.
        int compareLength = Math.min(10, expectedDigits.length());
        return visible.endsWith(expectedDigits.substring(expectedDigits.length() - compareLength));
    }

    private boolean containsExactEditableDraft(AccessibilityNodeInfo node, String expected) {
        if (node == null) return false;
        CharSequence value = node.getText();
        boolean editable = node.isEditable()
                || "android.widget.EditText".equals(String.valueOf(node.getClassName()));
        if (editable && value != null
                && normalize(value.toString()).equals(normalize(expected))) return true;
        for (int i = 0; i < node.getChildCount(); i++) {
            if (containsExactEditableDraft(node.getChild(i), expected)) return true;
        }
        return false;
    }

    private AccessibilityNodeInfo findSendButton(AccessibilityNodeInfo node) {
        if (node == null) return null;
        String label = "";
        if (node.getText() != null) label += node.getText().toString();
        if (node.getContentDescription() != null) {
            if (!label.isEmpty()) label += " ";
            label += node.getContentDescription().toString();
        }
        String normalized = normalize(label);
        boolean exactSendLabel = false;
        for (String sendLabel : SEND_LABELS) {
            if (normalized.equals(normalize(sendLabel))) {
                exactSendLabel = true;
                break;
            }
        }
        if (exactSendLabel) {
            AccessibilityNodeInfo current = node;
            for (int depth = 0; current != null && depth < 3; depth++) {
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

    private String digitsOnly(String value) {
        return value == null ? "" : value.replaceAll("[^0-9]", "");
    }

    private String normalize(String value) {
        return value == null ? ""
                : value.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    @Override public void onInterrupt() { }
}
