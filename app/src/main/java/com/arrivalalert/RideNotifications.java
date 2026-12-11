package com.arrivalalert;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import com.arrivalalert.core.RideEstimator.Phase;
import com.arrivalalert.core.RideEstimator.Snapshot;
import com.arrivalalert.core.RidePlan;

final class RideNotifications {
    static final int MONITOR_ID = 11;
    static final String MONITOR_CHANNEL = "subway_monitor";
    static final String ARRIVAL_CHANNEL = "subway_arrival";
    static final String ACTION_SHOW_RIDE = "com.arrivalalert.SHOW_RIDE";
    // Keep the previous tap action so existing pending intents still open the trip.
    static final String ACTION_SHOW_STOPS = "com.arrivalalert.SHOW_TIMETABLE";
    private static final int ARRIVAL_ID = 12;
    private static final String ARRIVAL_GROUP = "com.arrivalalert.ARRIVAL_CARDS";
    private static final int PENDING_FLAGS = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;

    private RideNotifications() {}

    static void ensureChannels(Context context) {
        NotificationManager manager = manager(context);
        if (manager.getNotificationChannel(MONITOR_CHANNEL) == null) {
            NotificationChannel monitor = new NotificationChannel(MONITOR_CHANNEL, "行程监测",
                    NotificationManager.IMPORTANCE_LOW);
            monitor.setDescription("监测期间显示最近估算站，点开查看行程站序。");
            monitor.setSound(null, null);
            monitor.enableVibration(false);
            monitor.setShowBadge(false);
            manager.createNotificationChannel(monitor);
        }
        String description = "到站时显示静音卡片，不控制行程的震动或语音报站。";
        NotificationChannel arrival = manager.getNotificationChannel(ARRIVAL_CHANNEL);
        if (arrival == null) {
            arrival = new NotificationChannel(ARRIVAL_CHANNEL, "到站提醒", NotificationManager.IMPORTANCE_HIGH);
            arrival.setSound(null, null);
            arrival.enableVibration(false);
        } else if (description.equals(arrival.getDescription())) {
            return;
        }
        arrival.setDescription(description);
        manager.createNotificationChannel(arrival);
    }

    static Notification monitoring(Context context, RidePlan plan, Snapshot snapshot) {
        String title = "地铁行程监测";
        String text = "正在准备加速度计…";
        String detail = text;
        if (plan != null) {
            int station = snapshot == null ? plan.origin() : snapshot.stationIndex();
            Phase phase = snapshot == null ? null : snapshot.phase();
            boolean uncertain = phase == Phase.NEEDS_CALIBRATION;
            title = context.getString(R.string.ride_station_current, RideText.indexedStation(plan.line(), station));
            text = plan.line().name() + " · 剩 " + plan.remainingStops(station) + " 站";
            if (uncertain) text += " · 待校准";
            else if (phase == Phase.WAITING) text += " · 等待信号";
            String status = phase == null ? "正在准备加速度计…" : RideText.phase(phase);
            if (uncertain) status = RideText.issue(snapshot.issue());
            else if (phase == Phase.WAITING) status = RideText.WAITING_ADVICE;
            detail = text + "\n" + status + "\n点此查看行程站序。";
        }
        PendingIntent stop = PendingIntent.getService(context, 13, RideService.stopIntent(context), PENDING_FLAGS);
        Notification.Builder builder = new Notification.Builder(context, MONITOR_CHANNEL)
                .setSmallIcon(R.drawable.ic_station)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(detail))
                .setContentIntent(openScreen(context, ACTION_SHOW_STOPS, 15))
                .setCategory(Notification.CATEGORY_SERVICE)
                .setGroup(MONITOR_CHANNEL)
                .setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .addAction(new Notification.Action.Builder(null, "结束监测", stop).build());
        if (Build.VERSION.SDK_INT >= 31) {
            builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        }
        return builder.build();
    }

    static void updateMonitor(Context context, RidePlan plan, Snapshot snapshot) {
        post(context, MONITOR_CHANNEL, MONITOR_ID, monitoring(context, plan, snapshot));
    }

    static boolean notifyArrival(Context context, RidePlan plan) {
        return post(context, ARRIVAL_CHANNEL, ARRIVAL_ID, new Notification.Builder(context, ARRIVAL_CHANNEL)
                .setSmallIcon(R.drawable.ic_station)
                .setContentTitle("到站提醒 · " + plan.line().stationName(plan.target()))
                .setContentText(plan.line().name() + " · 已到提醒站，请留意下车。")
                .setCategory(Notification.CATEGORY_REMINDER)
                // Existing channels may still have sound/vibration. Only a summary could alert
                // in this group, and we deliberately post just this child (API 26+).
                .setGroup(ARRIVAL_GROUP)
                .setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY)
                .setContentIntent(openScreen(context, ACTION_SHOW_RIDE, 14))
                .setAutoCancel(true)
                .build());
    }

    @SuppressLint("MissingPermission") // canPost checks runtime permission and this notification's channel.
    private static boolean post(Context context, String channelId, int notificationId, Notification notification) {
        if (!ReminderAccess.canPost(context, channelId)) return false;
        try {
            manager(context).notify(notificationId, notification);
            return true;
        } catch (SecurityException e) {
            return false; // The user may have changed notification settings since the check.
        }
    }

    static void clearArrival(Context context) {
        manager(context).cancel(ARRIVAL_ID);
    }

    private static PendingIntent openScreen(Context context, String action, int requestCode) {
        Intent open = new Intent(context, MainActivity.class).setAction(action)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(context, requestCode, open, PENDING_FLAGS);
    }

    private static NotificationManager manager(Context context) {
        return context.getSystemService(NotificationManager.class);
    }
}
