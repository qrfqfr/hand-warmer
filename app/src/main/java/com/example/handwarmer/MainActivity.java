package com.example.handwarmer;

import android.Manifest;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

public class MainActivity extends AppCompatActivity {

    private TextView statusText;
    private TextView tempText;
    private TextView levelValue;
    private TextView batteryText;
    private SeekBar levelSeek;
    private Button toggleButton;
    private Button keepScreenButton;

    private boolean running = false;
    private boolean keepScreenOn = true;
    private int level = 2; // 1..3

    private final ActivityResultLauncher<String> notifPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                if (granted) {
                    startWarmService();
                } else {
                    Toast.makeText(this, R.string.notif_permission_needed, Toast.LENGTH_LONG).show();
                }
            });

    private final BroadcastReceiver batteryReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            int temperatureTenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1);
            int levelRaw = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
            if (temperatureTenths > 0) {
                float c = temperatureTenths / 10f;
                tempText.setText(getString(R.string.battery_temp, c));
            }
            if (levelRaw >= 0 && scale > 0) {
                int pct = Math.round(levelRaw * 100f / scale);
                batteryText.setText(getString(R.string.battery_level, pct));
            }
        }
    };

    private final BroadcastReceiver stateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (WarmService.ACTION_STATE.equals(intent.getAction())) {
                running = intent.getBooleanExtra(WarmService.EXTRA_RUNNING, false);
                level = intent.getIntExtra(WarmService.EXTRA_LEVEL, level);
                levelSeek.setProgress(level - 1);
                updateUi();
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        statusText = findViewById(R.id.statusText);
        tempText = findViewById(R.id.tempText);
        levelValue = findViewById(R.id.levelValue);
        batteryText = findViewById(R.id.batteryText);
        levelSeek = findViewById(R.id.levelSeek);
        toggleButton = findViewById(R.id.toggleButton);
        keepScreenButton = findViewById(R.id.keepScreenButton);

        levelSeek.setMax(2); // 0..2 -> levels 1..3
        levelSeek.setProgress(level - 1);
        updateLevelLabel();

        levelSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                level = progress + 1;
                updateLevelLabel();
                if (running) {
                    // Restart service with new level
                    startWarmService();
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) { }
            @Override public void onStopTrackingTouch(SeekBar seekBar) { }
        });

        toggleButton.setOnClickListener(v -> {
            if (running) {
                stopWarmService();
            } else {
                ensurePermissionAndStart();
            }
        });

        keepScreenButton.setOnClickListener(v -> {
            keepScreenOn = !keepScreenOn;
            applyKeepScreen();
            updateUi();
        });

        applyKeepScreen();
        updateUi();
    }

    private void ensurePermissionAndStart() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS);
                return;
            }
        }
        startWarmService();
    }

    private void startWarmService() {
        Intent i = new Intent(this, WarmService.class);
        i.setAction(WarmService.ACTION_START);
        i.putExtra(WarmService.EXTRA_LEVEL, level);
        ContextCompat.startForegroundService(this, i);
        running = true;
        updateUi();
    }

    private void stopWarmService() {
        Intent i = new Intent(this, WarmService.class);
        i.setAction(WarmService.ACTION_STOP);
        startService(i);
        running = false;
        updateUi();
    }

    private void applyKeepScreen() {
        if (keepScreenOn) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    private void updateLevelLabel() {
        String name;
        if (level == 1) name = getString(R.string.level_low);
        else if (level == 2) name = getString(R.string.level_medium);
        else name = getString(R.string.level_high);
        levelValue.setText(name);
    }

    private void updateUi() {
        updateLevelLabel();
        statusText.setText(running ? R.string.status_on : R.string.status_off);
        toggleButton.setText(running ? R.string.action_stop : R.string.action_start);
        keepScreenButton.setText(keepScreenOn ? R.string.keep_screen_on : R.string.keep_screen_off);
    }

    @Override
    protected void onStart() {
        super.onStart();
        registerReceiver(batteryReceiver, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        IntentFilter f = new IntentFilter(WarmService.ACTION_STATE);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(stateReceiver, f, RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(stateReceiver, f);
        }
        // ask service for current state
        Intent ping = new Intent(this, WarmService.class);
        ping.setAction(WarmService.ACTION_PING);
        startService(ping);
    }

    @Override
    protected void onStop() {
        super.onStop();
        try { unregisterReceiver(batteryReceiver); } catch (Exception ignored) { }
        try { unregisterReceiver(stateReceiver); } catch (Exception ignored) { }
    }
}
