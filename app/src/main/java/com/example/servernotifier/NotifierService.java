package com.example.servernotifier;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Arrays;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okio.ByteString;

/**
 * Keeps a WebSocket open and turns every received text message into a separate
 * high-priority notification. The service reconnects forever with a capped
 * exponential back-off and is restarted by the boot receiver when enabled.
 */
public final class NotifierService extends Service {
    private static final String TAG = "NotifierService";
    static final String ACTION_START = "com.example.servernotifier.action.START";
    static final String ACTION_STOP = "com.example.servernotifier.action.STOP";

    private static final String CHANNEL_MESSAGES = "server_messages";
    private static final String CHANNEL_SERVICE = "service_status";
    private static final int SERVICE_NOTIFICATION_ID = 1;
    private static final int STOP_ACTION_REQUEST_CODE = 2;
    private static final int MESSAGE_NOTIFICATION_ID_BASE = 1000;
    private static final int MAX_RECONNECT_DELAY_SECONDS = 30;

    private Handler handler;
    private ConfigStore config;
    private NotificationManager notificationManager;
    private OkHttpClient httpClient;
    private WebSocket webSocket;
    private long generation = 0L;
    private int reconnectAttempt = 0;
    private boolean running = false;
    private int nextMessageId = MESSAGE_NOTIFICATION_ID_BASE;

    private final Runnable reconnectRunnable = new Runnable() {
        @Override
        public void run() {
            if (running) {
                connect();
            }
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        handler = new Handler(Looper.getMainLooper());
        config = new ConfigStore(this);
        notificationManager = getSystemService(NotificationManager.class);
        createNotificationChannels();

        httpClient = new OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(0, TimeUnit.MILLISECONDS)
                .writeTimeout(15, TimeUnit.SECONDS)
                .pingInterval(20, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
                .build();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;

        if (ACTION_STOP.equals(action)) {
            config.setEnabled(false);
            stopEverything();
            stopSelf();
            return START_NOT_STICKY;
        }

        if (!config.isConfigured() || !config.isEnabled()) {
            stopEverything();
            stopSelf();
            return START_NOT_STICKY;
        }

        running = true;
        Notification initial = buildServiceNotification(getString(R.string.status_connecting));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                    SERVICE_NOTIFICATION_ID,
                    initial,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(SERVICE_NOTIFICATION_ID, initial);
        }

        connect();
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void connect() {
        if (!running) {
            return;
        }
        handler.removeCallbacks(reconnectRunnable);

        // Any callback from an older socket is ignored from now on.
        final long myGeneration = ++generation;
        WebSocket previous = webSocket;
        webSocket = null;
        if (previous != null) {
            previous.cancel();
        }

        Request.Builder requestBuilder;
        try {
            requestBuilder = new Request.Builder().url(config.getServerUrl());
        } catch (IllegalArgumentException e) {
            Log.e(TAG, "Invalid server URL");
            running = false;
            updateServiceNotification(getString(R.string.status_invalid_config));
            stopSelf();
            return;
        }

        String token = config.getToken();
        if (!TextUtils.isEmpty(token)) {
            requestBuilder.header("Authorization", "Bearer " + token);
        }

        Log.i(TAG, "Connecting to server");
        updateServiceNotification(getString(R.string.status_connecting));

        WebSocketListener listener = new WebSocketListener() {
            @Override
            public void onOpen(WebSocket socket, Response response) {
                handler.post(() -> {
                    if (!running || myGeneration != generation) {
                        socket.cancel();
                        return;
                    }
                    webSocket = socket;
                    reconnectAttempt = 0;
                    Log.i(TAG, "Connected");
                    updateServiceNotification(getString(R.string.status_connected));
                });
            }

            @Override
            public void onMessage(WebSocket socket, String text) {
                handler.post(() -> {
                    if (running && myGeneration == generation) {
                        showMessageNotification(text);
                    }
                });
            }

            @Override
            public void onMessage(WebSocket socket, ByteString bytes) {
                onMessage(socket, bytes.utf8());
            }

            @Override
            public void onClosing(WebSocket socket, int code, String reason) {
                socket.close(1000, null);
            }

            @Override
            public void onClosed(WebSocket socket, int code, String reason) {
                handler.post(() -> onSocketEnded(myGeneration));
            }

            @Override
            public void onFailure(WebSocket socket, Throwable t, Response response) {
                Log.w(TAG, "WebSocket failure: " + t.getClass().getSimpleName());
                handler.post(() -> onSocketEnded(myGeneration));
            }
        };

        webSocket = httpClient.newWebSocket(requestBuilder.build(), listener);
    }

    private void onSocketEnded(long myGeneration) {
        if (!running || myGeneration != generation) {
            return;
        }

        // Invalidate this round so a close and a failure cannot both schedule.
        generation++;
        webSocket = null;

        long delaySeconds = Math.min(
                MAX_RECONNECT_DELAY_SECONDS,
                1L << Math.min(reconnectAttempt, 5));
        reconnectAttempt++;

        Log.w(TAG, "Connection lost; retrying in " + delaySeconds + "s");
        updateServiceNotification(
                getString(R.string.status_reconnecting, (int) delaySeconds));
        handler.postDelayed(reconnectRunnable, delaySeconds * 1000L);
    }

    private void createNotificationChannels() {
        NotificationChannel messages = new NotificationChannel(
                CHANNEL_MESSAGES,
                getString(R.string.channel_messages_name),
                NotificationManager.IMPORTANCE_HIGH);
        messages.setDescription(getString(R.string.channel_messages_description));
        messages.enableVibration(true);
        messages.setShowBadge(true);

        NotificationChannel service = new NotificationChannel(
                CHANNEL_SERVICE,
                getString(R.string.channel_service_name),
                NotificationManager.IMPORTANCE_LOW);
        service.setDescription(getString(R.string.channel_service_description));
        service.setShowBadge(false);
        service.enableVibration(false);
        service.setSound(null, null);

        notificationManager.createNotificationChannels(Arrays.asList(messages, service));
    }

    private Notification buildServiceNotification(String status) {
        Intent stopIntent = new Intent(this, NotifierService.class)
                .setAction(ACTION_STOP);
        PendingIntent stopPendingIntent = PendingIntent.getService(
                this,
                STOP_ACTION_REQUEST_CODE,
                stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Action stopAction = new Notification.Action.Builder(
                Icon.createWithResource(this, R.drawable.ic_notification),
                getString(R.string.action_stop),
                stopPendingIntent).build();

        Notification.Builder builder = new Notification.Builder(this, CHANNEL_SERVICE)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(getString(R.string.service_notification_title))
                .setContentText(status)
                .setStyle(new Notification.BigTextStyle().bigText(status))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setCategory(Notification.CATEGORY_SERVICE)
                .addAction(stopAction);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        }
        return builder.build();
    }

    private void updateServiceNotification(String status) {
        if (notificationManager != null) {
            notificationManager.notify(
                    SERVICE_NOTIFICATION_ID,
                    buildServiceNotification(status));
        }
    }

    private void showMessageNotification(String text) {
        String defaultTitle = getString(R.string.message_default_title);
        String title = defaultTitle;
        String body = text == null ? "" : text.trim();

        // Contract: plain text is the body; an optional JSON object can set
        // "title" and one of "body", "message", "content" or "text".
        if (body.startsWith("{")) {
            try {
                JSONObject json = new JSONObject(body);
                String jsonTitle = firstNonBlank(json, "title");
                if (jsonTitle != null) {
                    title = jsonTitle;
                }
                String jsonBody = firstNonBlank(json, "body", "message", "content", "text");
                if (jsonBody != null) {
                    body = jsonBody;
                }
            } catch (JSONException ignored) {
                // Not valid JSON: show the original text as the message.
            }
        }

        if (body.isEmpty() && defaultTitle.equals(title)) {
            body = getString(R.string.empty_message);
        }
        title = clip(title, 120);
        body = clip(body, 4000);

        Notification notification = new Notification.Builder(this, CHANNEL_MESSAGES)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title)
                .setContentText(clip(body, 300))
                .setStyle(new Notification.BigTextStyle().bigText(body))
                .setAutoCancel(true)
                .setCategory(Notification.CATEGORY_MESSAGE)
                .setPriority(Notification.PRIORITY_HIGH)
                .setShowWhen(true)
                .setWhen(System.currentTimeMillis())
                .build();

        notificationManager.notify(nextMessageId++, notification);
        Log.i(TAG, "Notification posted");
    }

    private static String firstNonBlank(JSONObject json, String... keys) {
        for (String key : keys) {
            Object value = json.opt(key);
            if (value instanceof String) {
                String text = ((String) value).trim();
                if (!text.isEmpty()) {
                    return text;
                }
            } else if (value instanceof Number || value instanceof Boolean) {
                return String.valueOf(value);
            }
        }
        return null;
    }

    private static String clip(String value, int maxLength) {
        if (value == null) {
            return "";
        }
        if (value.length() <= maxLength) {
            return value;
        }
        return value.substring(0, maxLength) + "…";
    }

    private void stopEverything() {
        running = false;
        generation++;
        handler.removeCallbacksAndMessages(null);
        WebSocket socket = webSocket;
        webSocket = null;
        if (socket != null) {
            socket.cancel();
        }
        stopForeground(STOP_FOREGROUND_REMOVE);
    }

    @Override
    public void onDestroy() {
        stopEverything();
        if (httpClient != null) {
            httpClient.dispatcher().executorService().shutdown();
            httpClient.connectionPool().evictAll();
        }
        super.onDestroy();
    }
}
