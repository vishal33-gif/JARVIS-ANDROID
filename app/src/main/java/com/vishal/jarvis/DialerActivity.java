package com.vishal.jarvis;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.telecom.TelecomManager;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/** Minimal dial-pad UI required for Android's default dialer role. */
public class DialerActivity extends Activity {
    private static final int CALL_PERMISSION_REQUEST = 41;
    private EditText number;
    private String pendingNumber = "";

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(24, 32, 24, 24);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setBackgroundColor(0xFF071426);

        TextView title = new TextView(this);
        title.setText("JARVIS PHONE");
        title.setTextColor(0xFF72E7FF);
        title.setTextSize(24);
        root.addView(title);

        number = new EditText(this);
        number.setSingleLine(true);
        number.setTextColor(0xFFFFFFFF);
        number.setHintTextColor(0xFF9AABBB);
        number.setHint("Phone number");
        root.addView(number, new LinearLayout.LayoutParams(-1, -2));

        Uri incoming = getIntent() == null ? null : getIntent().getData();
        if (incoming != null && incoming.getSchemeSpecificPart() != null)
            number.setText(incoming.getSchemeSpecificPart());

        GridLayout keys = new GridLayout(this);
        keys.setColumnCount(3);
        String[] labels = {"1","2","3","4","5","6","7","8","9","*","0","#"};
        for (String label : labels) {
            Button key = new Button(this);
            key.setText(label);
            key.setOnClickListener(v -> {
                int start = number.getSelectionStart();
                int end = number.getSelectionEnd();
                if (start < 0 || end < 0) { start = end = number.length(); }
                number.getText().replace(Math.min(start, end), Math.max(start, end), label);
            });
            keys.addView(key, new GridLayout.LayoutParams());
        }
        root.addView(keys);

        Button erase = new Button(this);
        erase.setText("DELETE");
        erase.setOnClickListener(v -> {
            int start = number.getSelectionStart();
            int end = number.getSelectionEnd();
            if (start < 0 || end < 0) return;
            if (start != end) number.getText().delete(Math.min(start, end), Math.max(start, end));
            else if (start > 0) number.getText().delete(start - 1, start);
        });
        root.addView(erase);

        Button call = new Button(this);
        call.setText("CALL");
        call.setOnClickListener(v -> placeCall());
        root.addView(call);

        Button close = new Button(this);
        close.setText("CLOSE");
        close.setOnClickListener(v -> finish());
        root.addView(close);
        setContentView(root);
    }

    private void placeCall() {
        String value = number.getText().toString().trim();
        if (value.isEmpty()) {
            Toast.makeText(this, "Enter a phone number", Toast.LENGTH_SHORT).show();
            return;
        }
        String digits = value.replaceAll("[^0-9]", "");
        if (!value.matches("[+0-9*#(). -]+") || digits.length() < 3 || digits.length() > 20) {
            Toast.makeText(this, "Enter a valid phone number", Toast.LENGTH_SHORT).show();
            return;
        }
        if (checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
            pendingNumber = value;
            requestPermissions(new String[]{Manifest.permission.CALL_PHONE}, CALL_PERMISSION_REQUEST);
            return;
        }
        try {
            TelecomManager telecom = (TelecomManager) getSystemService(TELECOM_SERVICE);
            if (telecom == null) throw new IllegalStateException("Telecom unavailable");
            pendingNumber = "";
            telecom.placeCall(Uri.fromParts("tel", value, null), new Bundle());
        } catch (SecurityException | IllegalStateException e) {
            Toast.makeText(this, "Call could not be started. Check default phone app and permission.", Toast.LENGTH_LONG).show();
        }
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == CALL_PERMISSION_REQUEST) {
            if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
                String saved = pendingNumber;
                pendingNumber = "";
                if (!saved.isEmpty()) {
                    number.setText(saved);
                    placeCall();
                }
            } else {
                pendingNumber = "";
                Toast.makeText(this, "Call permission was not granted", Toast.LENGTH_SHORT).show();
            }
        }
    }
}
