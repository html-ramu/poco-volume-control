package com.ramu.volumecontrol;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.database.ContentObserver;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.HashMap;
import java.util.Map;

public class MainActivity extends Activity {

    private AudioManager audioManager;
    private ContentObserver volumeObserver;
    private final Map<Integer, Integer> lastNonZeroVolume = new HashMap<>();

    private SeekBar seekMedia, seekRing, seekAlarm;
    private TextView txtMediaLabel, txtRingLabel, txtAlarmLabel;
    private Button btnMediaMute, btnRingMute, btnAlarmMute;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);

        seekMedia = findViewById(R.id.seekMedia);
        txtMediaLabel = findViewById(R.id.txtMediaLabel);
        btnMediaMute = findViewById(R.id.btnMediaMute);
        setupStreamControl(
                AudioManager.STREAM_MUSIC,
                "Media",
                seekMedia,
                txtMediaLabel,
                findViewById(R.id.btnMediaDown),
                findViewById(R.id.btnMediaUp),
                btnMediaMute
        );

        seekRing = findViewById(R.id.seekRing);
        txtRingLabel = findViewById(R.id.txtRingLabel);
        btnRingMute = findViewById(R.id.btnRingMute);
        setupStreamControl(
                AudioManager.STREAM_RING,
                "Ringtone",
                seekRing,
                txtRingLabel,
                findViewById(R.id.btnRingDown),
                findViewById(R.id.btnRingUp),
                btnRingMute
        );

        seekAlarm = findViewById(R.id.seekAlarm);
        txtAlarmLabel = findViewById(R.id.txtAlarmLabel);
        btnAlarmMute = findViewById(R.id.btnAlarmMute);
        setupStreamControl(
                AudioManager.STREAM_ALARM,
                "Alarm",
                seekAlarm,
                txtAlarmLabel,
                findViewById(R.id.btnAlarmDown),
                findViewById(R.id.btnAlarmUp),
                btnAlarmMute
        );

        Button btnSystemPanel = findViewById(R.id.btnSystemPanel);
        btnSystemPanel.setOnClickListener(v -> {
            if (audioManager != null) {
                audioManager.adjustStreamVolume(
                        AudioManager.STREAM_MUSIC,
                        AudioManager.ADJUST_SAME,
                        AudioManager.FLAG_SHOW_UI
                );
            }
        });

        volumeObserver = new ContentObserver(new Handler(Looper.getMainLooper())) {
            @Override
            public void onChange(boolean selfChange) {
                refreshAll();
            }
        };
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshAll();
        getContentResolver().registerContentObserver(
                Settings.System.CONTENT_URI,
                true,
                volumeObserver
        );
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (volumeObserver != null) {
            getContentResolver().unregisterContentObserver(volumeObserver);
        }
    }

    private void setupStreamControl(
            int streamType,
            String name,
            SeekBar seekBar,
            TextView label,
            Button btnDown,
            Button btnUp,
            Button btnMute
    ) {
        int maxVol = audioManager.getStreamMaxVolume(streamType);
        seekBar.setMax(maxVol);

        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (fromUser) {
                    applyVolume(streamType, name, progress, bar, label, btnMute, false);
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) { }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
                int pct = toPercent(bar.getProgress(), maxVol);
                bar.announceForAccessibility(name + " volume " + pct + " percent");
            }
        });

        btnDown.setOnClickListener(v -> {
            int current = audioManager.getStreamVolume(streamType);
            int target = Math.max(0, current - 1);
            applyVolume(streamType, name, target, seekBar, label, btnMute, true);
        });

        btnUp.setOnClickListener(v -> {
            int current = audioManager.getStreamVolume(streamType);
            int target = Math.min(maxVol, current + 1);
            applyVolume(streamType, name, target, seekBar, label, btnMute, true);
        });

        btnMute.setOnClickListener(v -> {
            int current = audioManager.getStreamVolume(streamType);
            if (current > 0) {
                lastNonZeroVolume.put(streamType, current);
                applyVolume(streamType, name, 0, seekBar, label, btnMute, true);
            } else {
                Integer saved = lastNonZeroVolume.get(streamType);
                int restore = (saved != null && saved > 0) ? saved : Math.max(1, maxVol / 2);
                applyVolume(streamType, name, restore, seekBar, label, btnMute, true);
            }
        });
    }

    private void applyVolume(
            int streamType,
            String name,
            int targetVol,
            SeekBar seekBar,
            TextView label,
            Button btnMute,
            boolean announce
    ) {
        try {
            audioManager.setStreamVolume(streamType, targetVol, 0);
            if (targetVol > 0) {
                lastNonZeroVolume.put(streamType, targetVol);
            }
            updateUiForStream(streamType, name, seekBar, label, btnMute);
            if (announce) {
                int maxVol = audioManager.getStreamMaxVolume(streamType);
                int pct = toPercent(audioManager.getStreamVolume(streamType), maxVol);
                label.announceForAccessibility(name + " volume " + pct + " percent");
            }
        } catch (SecurityException e) {
            Toast.makeText(
                    this,
                    "Do Not Disturb access needed to change Ringtone volume.",
                    Toast.LENGTH_LONG
            ).show();
            try {
                startActivity(new Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS));
            } catch (Exception ignored) { }
            refreshAll();
        }
    }

    private void refreshAll() {
        if (audioManager == null) return;
        updateUiForStream(AudioManager.STREAM_MUSIC, "Media", seekMedia, txtMediaLabel, btnMediaMute);
        updateUiForStream(AudioManager.STREAM_RING, "Ringtone", seekRing, txtRingLabel, btnRingMute);
        updateUiForStream(AudioManager.STREAM_ALARM, "Alarm", seekAlarm, txtAlarmLabel, btnAlarmMute);
    }

    private void updateUiForStream(
            int streamType,
            String name,
            SeekBar seekBar,
            TextView label,
            Button btnMute
    ) {
        int maxVol = audioManager.getStreamMaxVolume(streamType);
        int currentVol = audioManager.getStreamVolume(streamType);
        int pct = toPercent(currentVol, maxVol);

        seekBar.setMax(maxVol);
        seekBar.setProgress(currentVol);
        label.setText(name + ": " + currentVol + " / " + maxVol + " (" + pct + "%)");
        btnMute.setText(currentVol == 0 ? "Unmute" : "Mute");
    }

    private int toPercent(int current, int max) {
        if (max <= 0) return 0;
        return Math.round((current * 100f) / max);
    }
}
