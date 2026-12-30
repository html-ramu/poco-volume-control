package com.ramu.volumecontrol;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.database.ContentObserver;
import android.graphics.PixelFormat;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

public class FloatingVolumeService extends Service {

    public static final String PREFS_NAME = "volume_overlay_prefs";
    public static final String KEY_ENABLED = "overlay_enabled";
    public static final String KEY_SIDE = "overlay_side"; // "left" or "right"
    public static final String KEY_Y_POS = "overlay_y";
    public static final String ACTION_UPDATE_SIDE = "com.ramu.volumecontrol.ACTION_UPDATE_SIDE";
    public static final String EXTRA_SIDE = "extra_side";

    private static final String CHANNEL_ID = "volume_overlay_channel";
    private static final int NOTIFICATION_ID = 1001;

    public static boolean isRunning = false;

    private WindowManager windowManager;
    private WindowManager.LayoutParams layoutParams;
    private View overlayView;
    private View collapsedHandle;
    private View expandedPanel;

    private AudioManager audioManager;
    private ContentObserver volumeObserver;
    private SharedPreferences prefs;

    private SeekBar seekMedia, seekRing, seekAlarm;
    private TextView txtMedia, txtRing, txtAlarm;

    private boolean isExpanded = false;
    private String currentSide = "right";
    private int savedY = 300;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        currentSide = prefs.getString(KEY_SIDE, "right");
        savedY = prefs.getInt(KEY_Y_POS, 300);

        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);

        startAsForeground();

        if (!Settings.canDrawOverlays(this)) {
            stopSelf();
            return;
        }

        setupOverlayView();
        isRunning = true;

        volumeObserver = new ContentObserver(new Handler(Looper.getMainLooper())) {
            @Override
            public void onChange(boolean selfChange) {
                refreshOverlayVolumes();
            }
        };
        getContentResolver().registerContentObserver(
                Settings.System.CONTENT_URI,
                true,
                volumeObserver
        );
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_UPDATE_SIDE.equals(intent.getAction())) {
            String newSide = intent.getStringExtra(EXTRA_SIDE);
            if ("left".equals(newSide) || "right".equals(newSide)) {
                currentSide = newSide;
                prefs.edit().putString(KEY_SIDE, currentSide).apply();
                applySideLayout();
            }
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        isRunning = false;
        if (volumeObserver != null) {
            getContentResolver().unregisterContentObserver(volumeObserver);
        }
        if (overlayView != null && windowManager != null) {
            try {
                windowManager.removeView(overlayView);
            } catch (Exception ignored) { }
            overlayView = null;
        }
    }

    private void startAsForeground() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID,
                    "Floating Volume Control",
                    NotificationManager.IMPORTANCE_MIN
            );
            channel.setDescription("Keeps the side volume control button active over other apps");
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) {
                nm.createNotificationChannel(channel);
            }
        }

        Intent openIntent = new Intent(this, MainActivity.class);
        PendingIntent pendingIntent = PendingIntent.getActivity(
                this,
                0,
                openIntent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT
        );

        Notification.Builder builder = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);

        Notification notification = builder
                .setContentTitle("Volume Control Active")
                .setContentText("Side volume button is docked on screen")
                .setSmallIcon(android.R.drawable.ic_lock_silent_mode_off)
                .setContentIntent(pendingIntent)
                .setOngoing(true)
                .build();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            );
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    private void setupOverlayView() {
        overlayView = LayoutInflater.from(this).inflate(R.layout.overlay_volume, null);
        collapsedHandle = overlayView.findViewById(R.id.collapsedHandle);
        expandedPanel = overlayView.findViewById(R.id.expandedPanel);

        int windowType = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;

        layoutParams = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                windowType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT
        );

        layoutParams.gravity = Gravity.TOP | ("left".equals(currentSide) ? Gravity.LEFT : Gravity.RIGHT);
        layoutParams.x = 0;
        layoutParams.y = savedY;

        setupHandleTouch();
        setupPanelControls();
        updateHandleDrawable();

        windowManager.addView(overlayView, layoutParams);
        refreshOverlayVolumes();
    }

    private void setupHandleTouch() {
        final float density = getResources().getDisplayMetrics().density;
        final float tapSlop = 10f * density;

        collapsedHandle.setOnTouchListener(new View.OnTouchListener() {
            private int initialY;
            private float initialTouchX;
            private float initialTouchY;
            private boolean moved;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        initialY = layoutParams.y;
                        initialTouchX = event.getRawX();
                        initialTouchY = event.getRawY();
                        moved = false;
                        return true;

                    case MotionEvent.ACTION_MOVE:
                        float dx = event.getRawX() - initialTouchX;
                        float dy = event.getRawY() - initialTouchY;
                        if (Math.abs(dx) > tapSlop || Math.abs(dy) > tapSlop) {
                            moved = true;
                        }
                        if (moved) {
                            int newY = Math.max(80, initialY + (int) dy);
                            layoutParams.y = newY;
                            windowManager.updateViewLayout(overlayView, layoutParams);
                        }
                        return true;

                    case MotionEvent.ACTION_UP:
                        if (!moved) {
                            expandPanel();
                        } else {
                            DisplayMetrics dm = getResources().getDisplayMetrics();
                            currentSide = (event.getRawX() < dm.widthPixels / 2f) ? "left" : "right";
                            savedY = layoutParams.y;
                            prefs.edit()
                                    .putString(KEY_SIDE, currentSide)
                                    .putInt(KEY_Y_POS, savedY)
                                    .apply();
                            applySideLayout();
                        }
                        return true;
                }
                return false;
            }
        });
    }

    private void setupPanelControls() {
        Button btnClose = overlayView.findViewById(R.id.ovBtnClose);
        btnClose.setOnClickListener(v -> collapsePanel());

        Button btnSwitchSide = overlayView.findViewById(R.id.ovBtnSwitchSide);
        btnSwitchSide.setOnClickListener(v -> {
            currentSide = "right".equals(currentSide) ? "left" : "right";
            prefs.edit().putString(KEY_SIDE, currentSide).apply();
            applySideLayout();
            v.announceForAccessibility("Moved volume panel to " + currentSide + " side");
        });

        seekMedia = overlayView.findViewById(R.id.ovSeekMedia);
        txtMedia = overlayView.findViewById(R.id.ovTxtMedia);
        bindStream(
                AudioManager.STREAM_MUSIC,
                "Media",
                seekMedia,
                txtMedia,
                overlayView.findViewById(R.id.ovBtnMediaDown),
                overlayView.findViewById(R.id.ovBtnMediaUp)
        );

        seekRing = overlayView.findViewById(R.id.ovSeekRing);
        txtRing = overlayView.findViewById(R.id.ovTxtRing);
        bindStream(
                AudioManager.STREAM_RING,
                "Ringtone",
                seekRing,
                txtRing,
                overlayView.findViewById(R.id.ovBtnRingDown),
                overlayView.findViewById(R.id.ovBtnRingUp)
        );

        seekAlarm = overlayView.findViewById(R.id.ovSeekAlarm);
        txtAlarm = overlayView.findViewById(R.id.ovTxtAlarm);
        bindStream(
                AudioManager.STREAM_ALARM,
                "Alarm",
                seekAlarm,
                txtAlarm,
                overlayView.findViewById(R.id.ovBtnAlarmDown),
                overlayView.findViewById(R.id.ovBtnAlarmUp)
        );

        Button btnSystem = overlayView.findViewById(R.id.ovBtnSystemPanel);
        btnSystem.setOnClickListener(v -> {
            if (audioManager != null) {
                audioManager.adjustStreamVolume(
                        AudioManager.STREAM_MUSIC,
                        AudioManager.ADJUST_SAME,
                        AudioManager.FLAG_SHOW_UI
                );
            }
        });
    }

    private void bindStream(
            int streamType,
            String name,
            SeekBar seekBar,
            TextView label,
            Button btnDown,
            Button btnUp
    ) {
        int maxVol = audioManager.getStreamMaxVolume(streamType);
        seekBar.setMax(maxVol);

        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (fromUser) {
                    setStreamVol(streamType, name, progress, bar, label, false);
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
            int cur = audioManager.getStreamVolume(streamType);
            setStreamVol(streamType, name, Math.max(0, cur - 1), seekBar, label, true);
        });

        btnUp.setOnClickListener(v -> {
            int cur = audioManager.getStreamVolume(streamType);
            setStreamVol(streamType, name, Math.min(maxVol, cur + 1), seekBar, label, true);
        });
    }

    private void setStreamVol(
            int streamType,
            String name,
            int target,
            SeekBar seekBar,
            TextView label,
            boolean announce
    ) {
        try {
            audioManager.setStreamVolume(streamType, target, 0);
            updateStreamRow(streamType, name, seekBar, label);
            if (announce) {
                int maxVol = audioManager.getStreamMaxVolume(streamType);
                int pct = toPercent(audioManager.getStreamVolume(streamType), maxVol);
                label.announceForAccessibility(name + " volume " + pct + " percent");
            }
        } catch (SecurityException e) {
            Toast.makeText(
                    this,
                    "Do Not Disturb access needed for Ringtone volume",
                    Toast.LENGTH_LONG
            ).show();
            try {
                Intent dnd = new Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS);
                dnd.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(dnd);
            } catch (Exception ignored) { }
            refreshOverlayVolumes();
        }
    }

    private void expandPanel() {
        isExpanded = true;
        refreshOverlayVolumes();
        collapsedHandle.setVisibility(View.GONE);
        expandedPanel.setVisibility(View.VISIBLE);
        applySideLayout();
    }

    private void collapsePanel() {
        isExpanded = false;
        expandedPanel.setVisibility(View.GONE);
        collapsedHandle.setVisibility(View.VISIBLE);
        applySideLayout();
    }

    private void applySideLayout() {
        if (overlayView == null || layoutParams == null || windowManager == null) return;
        int horizGravity = "left".equals(currentSide) ? Gravity.LEFT : Gravity.RIGHT;
        if (isExpanded) {
            layoutParams.gravity = Gravity.CENTER_VERTICAL | horizGravity;
            layoutParams.x = (int) (8 * getResources().getDisplayMetrics().density);
            layoutParams.y = 0;
        } else {
            layoutParams.gravity = Gravity.TOP | horizGravity;
            layoutParams.x = 0;
            layoutParams.y = savedY;
        }
        updateHandleDrawable();
        try {
            windowManager.updateViewLayout(overlayView, layoutParams);
        } catch (Exception ignored) { }
    }

    private void updateHandleDrawable() {
        if (collapsedHandle == null) return;
        collapsedHandle.setBackgroundResource(
                "left".equals(currentSide)
                        ? R.drawable.overlay_tab_left_bg
                        : R.drawable.overlay_tab_right_bg
        );
    }

    private void refreshOverlayVolumes() {
        if (audioManager == null || seekMedia == null) return;
        updateStreamRow(AudioManager.STREAM_MUSIC, "Media", seekMedia, txtMedia);
        updateStreamRow(AudioManager.STREAM_RING, "Ringtone", seekRing, txtRing);
        updateStreamRow(AudioManager.STREAM_ALARM, "Alarm", seekAlarm, txtAlarm);
    }

    private void updateStreamRow(int streamType, String name, SeekBar seekBar, TextView label) {
        int maxVol = audioManager.getStreamMaxVolume(streamType);
        int curVol = audioManager.getStreamVolume(streamType);
        int pct = toPercent(curVol, maxVol);
        seekBar.setMax(maxVol);
        seekBar.setProgress(curVol);
        label.setText(name + ": " + curVol + " / " + maxVol + " (" + pct + "%)");
    }

    private int toPercent(int current, int max) {
        if (max <= 0) return 0;
        return Math.round((current * 100f) / max);
    }
}
