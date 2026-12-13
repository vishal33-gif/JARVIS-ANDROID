
package com.vishal.jarvis;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.telecom.TelecomManager;
import android.view.Gravity;
import android.widget.Button;
import android.widget.EditText;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

public class DialerActivity extends Activity {

    private static final int CALL_PERMISSION_REQUEST = 41;

    private EditText number;
    private boolean waitingForPermission;

    @Override
    public void onCreate(Bundle state) {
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
        number.setInputType(
                android.text.InputType.TYPE_CLASS_PHONE
        );
        number.setTextColor(0xFFFFFFFF);
        number.setHintTextColor(0xFF9AABBB);
        number.setHint("Phone number");

        root.addView(
                number,
                new LinearLayout.LayoutParams(-1, -2)
        );

        Uri incoming = getIntent() == null
                ? null : getIntent().getData();

        if (incoming != null
                && incoming.getSchemeSpecificPart() != null) {
            number.setText(incoming.getSchemeSpecificPart());
        }

        GridLayout keys = new GridLayout(this);
        keys.setColumnCount(3);

        String[] labels = {
                "1", "2", "3",
                "4", "5", "6",
                "7", "8", "9",
                "*", "0", "#"
        };

        for (String label : labels) {
            Button key = new Button(this);
            key.setText(label);
            key.setOnClickListener(v -> number.append(label));
            keys.addView(key);
        }

        root.addView(keys);

        Button erase = new Button(this);
        erase.setText("DELETE");
        erase.setOnClickListener(v -> {
            int start = number.getSelectionStart();

            if (start > 0) {
                number.getText().delete(start - 1, start);
            }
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

        String digits = value.replaceAll("[^0-9]", "");

        if (digits.length() < 3) {
            Toast.makeText(
                    this,
                    "Enter a valid phone number",
                    Toast.LENGTH_SHORT
            ).show();
            return;
        }

        if (checkSelfPermission(Manifest.permission.CALL_PHONE)
                != PackageManager.PERMISSION_GRANTED) {

            waitingForPermission = true;

            requestPermissions(
                    new String[]{Manifest.permission.CALL_PHONE},
                    CALL_PERMISSION_REQUEST
            );
            return;
        }

        startCall(value);
    }

    private void startCall(String value) {
        try {
            TelecomManager telecom =
                    (TelecomManager) getSystemService(TELECOM_SERVICE);

            if (telecom == null) {
                throw new IllegalStateException();
            }

            telecom.placeCall(
                    Uri.fromParts("tel", value, null),
                    new Bundle()
            );

            finish();

        } catch (SecurityException | IllegalStateException e) {
            Toast.makeText(
                    this,
                    "Call could not be started. Check default phone app and permission.",
                    Toast.LENGTH_LONG
            ).show();
        }
    }

    @Override
    public void onRequestPermissionsResult(
            int requestCode,
            String[] permissions,
            int[] results) {

        super.onRequestPermissionsResult(
                requestCode, permissions, results
        );

        if (requestCode == CALL_PERMISSION_REQUEST
                && waitingForPermission
                && results.length > 0
                && results[0] == PackageManager.PERMISSION_GRANTED) {

            waitingForPermission = false;
            placeCall();

        } else if (requestCode == CALL_PERMISSION_REQUEST) {
            waitingForPermission = false;

            Toast.makeText(
                    this,
                    "Call permission denied",
                    Toast.LENGTH_SHORT
            ).show();
        }
    }
}
