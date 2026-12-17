package com.example.servernotifier;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.text.TextUtils;

/** Stores the user-configured endpoint in the app's private SharedPreferences. */
final class ConfigStore {
    static final String EXTRA_SERVER_URL = "server_url";
    static final String EXTRA_TOKEN = "token";

    private static final String PREFS_NAME = "notifier_config";
    private static final String KEY_SERVER_URL = "server_url";
    private static final String KEY_TOKEN = "token";
    private static final String KEY_ENABLED = "enabled";

    private final SharedPreferences prefs;

    ConfigStore(Context context) {
        prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    String getServerUrl() {
        return prefs.getString(KEY_SERVER_URL, "");
    }

    String getToken() {
        return prefs.getString(KEY_TOKEN, "");
    }

    boolean isConfigured() {
        return isValidWebSocketUrl(getServerUrl());
    }

    boolean isEnabled() {
        return prefs.getBoolean(KEY_ENABLED, false);
    }

    void saveAndEnable(String serverUrl, String token) {
        prefs.edit()
                .putString(KEY_SERVER_URL, serverUrl)
                .putString(KEY_TOKEN, token == null ? "" : token)
                .putBoolean(KEY_ENABLED, true)
                .apply();
    }

    void setEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_ENABLED, enabled).apply();
    }

    static boolean isValidWebSocketUrl(String value) {
        if (value == null) {
            return false;
        }
        String candidate = value.trim();
        if (candidate.isEmpty()) {
            return false;
        }
        try {
            Uri uri = Uri.parse(candidate);
            String scheme = uri.getScheme();
            return ("ws".equalsIgnoreCase(scheme) || "wss".equalsIgnoreCase(scheme))
                    && !TextUtils.isEmpty(uri.getHost());
        } catch (RuntimeException e) {
            return false;
        }
    }
}
