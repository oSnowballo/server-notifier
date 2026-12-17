package com.example.servernotifier;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.widget.Toast;

/**
 * Invisible entry point. It accepts a server URL (and optional token) through
 * Intent extras, asks for notification permission when needed, starts the
 * foreground listener, and immediately finishes. There is no app screen.
 */
public final class MainActivity extends Activity {
    private static final int REQUEST_NOTIFICATIONS = 100;

    private boolean waitingForPermission;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        ConfigStore config = new ConfigStore(this);
        Intent intent = getIntent();
        String serverUrl = intent != null
                ? intent.getStringExtra(ConfigStore.EXTRA_SERVER_URL)
                : null;

        if (serverUrl != null) {
            String trimmedUrl = serverUrl.trim();
            if (!ConfigStore.isValidWebSocketUrl(trimmedUrl)) {
                Toast.makeText(this, R.string.invalid_url, Toast.LENGTH_LONG).show();
                finish();
                return;
            }
            String token = intent.getStringExtra(ConfigStore.EXTRA_TOKEN);
            config.saveAndEnable(trimmedUrl, token == null ? "" : token.trim());
        }

        if (!config.isConfigured()) {
            Toast.makeText(this, R.string.not_configured, Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        config.setEnabled(true);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            waitingForPermission = true;
            requestPermissions(
                    new String[]{Manifest.permission.POST_NOTIFICATIONS},
                    REQUEST_NOTIFICATIONS);
        } else {
            startNotifierAndFinish();
        }
    }

    @Override
    public void onRequestPermissionsResult(
            int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQUEST_NOTIFICATIONS) {
            return;
        }
        waitingForPermission = false;
        boolean granted = grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        if (!granted) {
            Toast.makeText(this, R.string.permission_denied, Toast.LENGTH_LONG).show();
        }
        startNotifierAndFinish();
    }

    private void startNotifierAndFinish() {
        if (waitingForPermission) {
            return;
        }
        try {
            Intent service = new Intent(this, NotifierService.class)
                    .setAction(NotifierService.ACTION_START);
            startForegroundService(service);
        } catch (RuntimeException e) {
            Toast.makeText(this, R.string.start_failed, Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        finishAndRemoveTask();
    }
}
