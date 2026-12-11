package com.arrivalalert;

import android.Manifest;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.hardware.Sensor;
import android.hardware.SensorManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

final class ReminderAccess {
    private ReminderAccess() {}

    static Sensor sensor(SensorManager manager, ReminderStrategy strategy) {
        return manager == null ? null : manager.getDefaultSensor(strategy.sensorType);
    }

    static boolean hasSensor(Context context, ReminderStrategy strategy) {
        return sensor(context.getSystemService(SensorManager.class), strategy) != null;
    }

    static boolean notificationPermissionMissing(Context context) {
        return Build.VERSION.SDK_INT >= 33
                && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED;
    }

    static boolean appNotificationsEnabled(Context context) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        return !notificationPermissionMissing(context) && manager != null && manager.areNotificationsEnabled();
    }

    static boolean channelEnabled(Context context, String channelId) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        NotificationChannel channel = manager == null ? null : manager.getNotificationChannel(channelId);
        return channel != null && channel.getImportance() != NotificationManager.IMPORTANCE_NONE;
    }

    static boolean canPost(Context context, String channelId) {
        return appNotificationsEnabled(context) && channelEnabled(context, channelId);
    }

    static Intent channelSettings(Context context, String channelId) {
        return new Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.getPackageName())
                .putExtra(Settings.EXTRA_CHANNEL_ID, channelId);
    }

    static Intent notificationSettings(Context context) {
        return new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.getPackageName());
    }

    static Intent appDetailsSettings(Context context) {
        return new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.getPackageName(), null));
    }
}
