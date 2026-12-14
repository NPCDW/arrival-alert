package com.arrivalalert;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.media.AudioAttributes;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.os.VibrationAttributes;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.Log;

import com.arrivalalert.ArrivalAlerts.Cue;
import com.arrivalalert.core.MetroLine;
import com.arrivalalert.core.RideEstimator;
import com.arrivalalert.core.RideEstimator.Snapshot;
import com.arrivalalert.core.RidePlan;
import com.arrivalalert.core.RidePlan.Direction;

public final class RideService extends Service implements SensorEventListener {
    private static final String START = "com.arrivalalert.START_RIDE";
    private static final String STOP = "com.arrivalalert.STOP_RIDE";
    private static final String CALIBRATE = "com.arrivalalert.CALIBRATE_RIDE";
    private static final String CONFIRM_CRUISING = "com.arrivalalert.CONFIRM_CRUISING";
    private static final String STRATEGY = "strategy";
    private static final String LINE = "line";
    private static final String ORIGIN = "origin";
    private static final String TARGET = "target";
    private static final String DIRECTION = "direction";
    private static final String STATION = "station";
    private static final String PLAN = "plan_snapshot";
    private static final long FOUR_HOURS_MS = 4 * 60 * 60 * 1000L;
    private static final long ARRIVAL_PULSE_MS = 420;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable heartbeat = this::tick;
    private SensorManager sensors;
    private PowerManager.WakeLock wakeLock;
    private ReminderStrategy strategy;
    private RidePlan plan;
    private RideEstimator estimator;
    private Snapshot lastSnapshot;
    private ArrivalAlerts alerts;
    private ArrivalAnnouncement announcement;
    private long deadlineMs;
    private boolean finishing;

    static void start(Context context, ReminderStrategy strategy, RidePlan plan) {
        RideMonitor.State current = RideMonitor.current();
        if (current != null && current.isActive()) return;
        Intent intent = new Intent(context, RideService.class).setAction(START)
                .putExtra(STRATEGY, strategy.id)
                .putExtra(LINE, plan.line().id())
                .putExtra(ORIGIN, plan.origin())
                .putExtra(TARGET, plan.target())
                .putExtra(DIRECTION, plan.direction().name())
                .putExtra(PLAN, RouteCodec.encodePlan(plan));
        RideMonitor.publish(new RideMonitor.State(plan, strategy, RideMonitor.Mode.STARTING, null, null));
        try {
            if (context.startForegroundService(intent) != null) return;
        } catch (IllegalStateException | SecurityException e) {
            Log.w("RideService", "Could not start foreground monitoring", e);
        }
        RideMonitor.publish(new RideMonitor.State(plan, strategy, RideMonitor.Mode.FAILED, null,
                "无法启动后台监测。请保持应用打开后重试。"));
    }

    static Intent stopIntent(Context context) {
        return new Intent(context, RideService.class).setAction(STOP);
    }

    static boolean requestStop(Context context) {
        return send(context, stopIntent(context));
    }

    static boolean requestCalibration(Context context, int station) {
        return send(context, new Intent(context, RideService.class).setAction(CALIBRATE)
                .putExtra(STATION, station));
    }

    static boolean requestCruising(Context context) {
        return send(context, new Intent(context, RideService.class).setAction(CONFIRM_CRUISING));
    }

    private static boolean send(Context context, Intent intent) {
        try {
            return context.startService(intent) != null;
        } catch (IllegalStateException | SecurityException e) {
            Log.w("RideService", "Could not send a ride action", e);
            return false;
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (START.equals(action)) {
            if (estimator == null && !finishing) begin(intent);
        } else if (STOP.equals(action)) {
            if (estimator != null) finish(RideMonitor.Mode.STOPPED, lastSnapshot, null);
            else stopSelf();
        } else if (CALIBRATE.equals(action) && estimator != null && !finishing) {
            int station = intent.getIntExtra(STATION, -1);
            if (plan.containsStation(station)) {
                onSnapshot(estimator.calibrate(station, SystemClock.elapsedRealtime()), true);
            }
        } else if (CONFIRM_CRUISING.equals(action) && estimator != null && !finishing) {
            onSnapshot(estimator.confirmCruising(SystemClock.elapsedRealtime()));
        } else if (estimator == null) {
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    private void begin(Intent intent) {
        RideMonitor.State pending = RideMonitor.current();
        if (pending != null && pending.mode == RideMonitor.Mode.STARTING) {
            plan = pending.plan;
            strategy = pending.strategy;
        }
        try {
            RideNotifications.ensureChannels(this);
            // Android requires a foreground notification even when permission hides it from the drawer.
            startForeground(RideNotifications.MONITOR_ID, RideNotifications.monitoring(this, plan, null));
            strategy = ReminderStrategy.fromId(intent.getStringExtra(STRATEGY));
            if (strategy == null) {
                finish(RideMonitor.Mode.FAILED, null, "请重新选择线路与行程。");
                return;
            }
            String snapshot = intent.getStringExtra(PLAN);
            if (snapshot != null) {
                plan = RouteCodec.decodePlan(snapshot);
            } else {
                MetroLine savedLine = new LineStore(this).find(intent.getStringExtra(LINE));
                String direction = intent.getStringExtra(DIRECTION);
                if (savedLine == null || direction == null) {
                    finish(RideMonitor.Mode.FAILED, null, "请重新选择线路与行程。");
                    return;
                }
                plan = RouteCodec.decodePlan(RouteCodec.encodePlan(new RidePlan(savedLine,
                        intent.getIntExtra(ORIGIN, -1), Direction.valueOf(direction), intent.getIntExtra(TARGET, -1))));
            }
            MetroLine line = plan.line();
            sensors = getSystemService(SensorManager.class);
            Sensor accelerometer = ReminderAccess.sensor(sensors, strategy);
            if (accelerometer == null) {
                finish(RideMonitor.Mode.FAILED, null, "设备当前无法读取加速度计。");
                return;
            }
            long nowMs = SystemClock.elapsedRealtime();
            deadlineMs = nowMs + FOUR_HOURS_MS;
            estimator = strategy.newEstimator(plan, nowMs);
            alerts = new ArrivalAlerts(plan);

            // Non-wakeup accelerometers stop delivering samples if the CPU suspends.
            wakeLock = getSystemService(PowerManager.class)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "arrival-alert:ride");
            wakeLock.acquire(FOUR_HOURS_MS + 60_000L);
            if (!sensors.registerListener(this, accelerometer, strategy.samplePeriodMicros, 0, handler)) {
                finish(RideMonitor.Mode.FAILED, null, "设备无法开始读取加速度数据。");
                return;
            }
            announcement = new ArrivalAnnouncement(this, RideText.arrival(line.stationName(plan.target())));
            RideNotifications.clearArrival(this);
            onSnapshot(estimator.snapshot());
            handler.postDelayed(heartbeat, 1000L);
        } catch (IllegalStateException | IllegalArgumentException | SecurityException e) {
            Log.w("RideService", "Could not prepare the ride", e);
            finish(RideMonitor.Mode.FAILED, null, "无法开始监测，请检查线路设置后重试。");
        }
    }

    private void tick() {
        if (estimator == null || finishing) return;
        long nowMs = SystemClock.elapsedRealtime();
        if (nowMs >= deadlineMs) {
            finish(RideMonitor.Mode.STOPPED, lastSnapshot, "已达到单次监测时限。");
            return;
        }
        onSnapshot(estimator.tick(nowMs));
        if (!finishing) handler.postDelayed(heartbeat, 1000L);
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (estimator == null || finishing || event.values.length < 3) return;
        long sampleMs = event.timestamp / 1_000_000L;
        onSnapshot(estimator.accept(sampleMs, event.values[0], event.values[1], event.values[2]));
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    private void onSnapshot(Snapshot snapshot) {
        onSnapshot(snapshot, false);
    }

    private void onSnapshot(Snapshot snapshot, boolean calibrated) {
        if (snapshot == lastSnapshot) return;
        lastSnapshot = snapshot;
        Cue cue = alerts.next(snapshot, calibrated);
        if (cue != Cue.NONE) {
            // No further samples are needed once the brake is confirmed.
            vibrate(cue);
            if (cue == Cue.AUTOMATIC) {
                announcement.playAndClose();
                announcement = null; // Playback owns cleanup while the service shuts down.
            }
            boolean sent = RideNotifications.notifyArrival(this, plan);
            finish(RideMonitor.Mode.ARRIVED, snapshot,
                    sent ? null : "已到提醒站。系统未允许显示到站通知，监测已结束。");
            return;
        }
        RideMonitor.publish(new RideMonitor.State(plan, strategy, RideMonitor.Mode.RUNNING, snapshot,
                null, estimator::motion));
        RideNotifications.updateMonitor(this, plan, snapshot);
    }

    @SuppressWarnings("deprecation") // On API 26–32 vibration usage is supplied as AudioAttributes.
    private void vibrate(Cue cue) {
        try {
            Vibrator vibrator = getSystemService(Vibrator.class);
            if (vibrator == null || !vibrator.hasVibrator()) return;
            VibrationEffect pulse = cue == Cue.AUTOMATIC
                    ? VibrationEffect.createWaveform(new long[] {0, 120, 150, ARRIVAL_PULSE_MS}, -1)
                    : VibrationEffect.createOneShot(ARRIVAL_PULSE_MS, VibrationEffect.DEFAULT_AMPLITUDE);
            if (Build.VERSION.SDK_INT >= 33) {
                vibrator.vibrate(pulse, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_NOTIFICATION));
            } else {
                vibrator.vibrate(pulse, new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION).build());
            }
        } catch (RuntimeException e) {
            Log.w("RideService", "Vibration unavailable", e);
        }
    }

    private void finish(RideMonitor.Mode mode, Snapshot snapshot, String message) {
        if (finishing) return;
        finishing = true;
        releaseResources();
        stopForeground(STOP_FOREGROUND_REMOVE);
        if (plan != null) RideMonitor.publish(new RideMonitor.State(plan, strategy, mode, snapshot, message));
        stopSelf();
    }

    private void releaseResources() {
        handler.removeCallbacks(heartbeat);
        if (sensors != null) sensors.unregisterListener(this);
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        if (announcement != null) {
            announcement.close();
            announcement = null;
        }
    }

    @Override
    public void onDestroy() {
        releaseResources();
        if (!finishing && plan != null) {
            RideMonitor.publish(new RideMonitor.State(plan, strategy, RideMonitor.Mode.STOPPED, lastSnapshot,
                    "系统已结束本次监测。"));
        }
        super.onDestroy();
    }
}
