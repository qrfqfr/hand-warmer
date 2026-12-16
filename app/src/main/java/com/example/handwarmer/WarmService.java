package com.example.handwarmer;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import androidx.core.app.NotificationCompat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

public class WarmService extends Service {

    public static final String ACTION_START = "com.example.handwarmer.action.START";
    public static final String ACTION_STOP = "com.example.handwarmer.action.STOP";
    public static final String ACTION_PING = "com.example.handwarmer.action.PING";
    public static final String ACTION_STATE = "com.example.handwarmer.action.STATE";
    public static final String EXTRA_LEVEL = "level";
    public static final String EXTRA_RUNNING = "running";

    private static final String CHANNEL_ID = "hand_warmer";
    private static final int NOTIF_ID = 1;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final List<Thread> workers = new ArrayList<>();
    private PowerManager.WakeLock wakeLock;
    private volatile int level = 2;

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "HandWarmer::CpuLock");
        wakeLock.setReferenceCounted(false);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;
        if (ACTION_STOP.equals(action)) {
            stopWarming();
            stopForeground(true);
            stopSelf();
            broadcastState();
            return START_NOT_STICKY;
        }

        if (ACTION_PING.equals(action)) {
            broadcastState();
            if (!running.get()) {
                stopSelf();
            }
            return START_NOT_STICKY;
        }

        // START (default)
        if (intent != null && intent.hasExtra(EXTRA_LEVEL)) {
            level = clamp(intent.getIntExtra(EXTRA_LEVEL, 2), 1, 3);
        }
        if (!running.get()) {
            startForeground(NOTIF_ID, buildNotification());
            startWarming();
        } else {
            // level changed: restart workers
            restartWorkers();
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            nm.notify(NOTIF_ID, buildNotification());
        }
        broadcastState();
        return START_STICKY;
    }

    private void startWarming() {
        running.set(true);
        if (!wakeLock.isHeld()) {
            wakeLock.acquire();
        }
        restartWorkers();
    }

    private void restartWorkers() {
        // stop old workers
        running.set(false);
        for (Thread t : workers) {
            t.interrupt();
        }
        workers.clear();
        running.set(true);

        int threads = threadCountForLevel(level);
        for (int i = 0; i < threads; i++) {
            Thread t = new Thread(this::workLoop, "warmer-" + i);
            t.setPriority(Thread.NORM_PRIORITY - 1);
            t.start();
            workers.add(t);
        }
    }

    private void workLoop() {
        // Duty-cycled CPU load. This warms the device gradually by keeping CPU active.
        // We intentionally use moderate duty cycles to avoid freezing the UI.
        final int periodMs = 100;
        while (running.get() && !Thread.currentThread().isInterrupted()) {
            int workMs = workMsForLevel(level); // portion of the period spent busy
            long end = System.nanoTime() + workMs * 1_000_000L;
            double x = 0.0001;
            // busy loop: some floating point math to keep a core active
            while (System.nanoTime() < end) {
                x = Math.sin(x) * Math.cos(x + 0.1) + Math.sqrt(x * x + 1.0000001);
                if (x > 10) x = 0.0001;
            }
            int sleepMs = periodMs - workMs;
            if (sleepMs > 0) {
                try {
                    Thread.sleep(sleepMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }

    private int threadCountForLevel(int lvl) {
        int cores = Math.max(1, Runtime.getRuntime().availableProcessors());
        int want;
        switch (lvl) {
            case 1: want = 1; break;
            case 2: want = Math.max(2, cores / 2); break;
            default: want = Math.max(2, cores - 1); break; // level 3
        }
        return Math.min(want, cores);
    }

    private int workMsForLevel(int lvl) {
        // out of 100ms period
        switch (lvl) {
            case 1: return 35;
            case 2: return 60;
            default: return 85; // level 3
        }
    }

    private void stopWarming() {
        running.set(false);
        for (Thread t : workers) {
            t.interrupt();
        }
        workers.clear();
        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
        }
    }

    private void broadcastState() {
        Intent i = new Intent(ACTION_STATE);
        i.setPackage(getPackageName());
        i.putExtra(EXTRA_RUNNING, running.get());
        i.putExtra(EXTRA_LEVEL, level);
        sendBroadcast(i);
    }

    private Notification buildNotification() {
        Intent openIntent = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(
                this, 0, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));

        Intent stopIntent = new Intent(this, WarmService.class);
        stopIntent.setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(
                this, 1, stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));

        String levelName = level == 1 ? getString(R.string.level_low)
                : level == 2 ? getString(R.string.level_medium) : getString(R.string.level_high);

        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle(getString(R.string.notif_title))
                .setContentText(getString(R.string.notif_text, levelName))
                .setSmallIcon(android.R.drawable.ic_lock_idle_charging)
                .setContentIntent(pi)
                .setOngoing(true)
                .addAction(0, getString(R.string.action_stop), stopPi)
                .build();
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.notif_channel_name),
                    NotificationManager.IMPORTANCE_LOW);
            ch.setDescription(getString(R.string.notif_channel_desc));
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            nm.createNotificationChannel(ch);
        }
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    @Override
    public void onDestroy() {
        stopWarming();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
