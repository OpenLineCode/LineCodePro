package cn.lineai.platform;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;

import cn.lineai.core.model.UiPreferences.Field;
import cn.lineai.core.service.TaskNotifier;
import cn.lineai.data.api.SettingsStore;

/**
 * Posts one notification per task transition, gated by the stored notification switches.
 *
 * <p>Each transition owns a fixed notification id, so a repeated event replaces the previous
 * notification of the same kind instead of stacking duplicates. The channel, the runtime
 * permission and the system-wide notification toggle are checked before anything is posted; a
 * disabled switch therefore costs no permission prompt and no visible state.</p>
 */
public final class AndroidTaskNotifier implements TaskNotifier {

    private static final String CHANNEL_ID = "linecode_tasks";
    private static final int COMPLETED_NOTIFICATION_ID = 2001;
    private static final int INTERRUPTED_NOTIFICATION_ID = 2002;
    private static final int CONFIRMATION_NOTIFICATION_ID = 2003;

    private final Context context;
    private final SettingsStore settings;
    private boolean channelReady;

    /**
     * Creates the notifier over the application context and the settings store.
     *
     * @param context any context; its application context is retained
     * @param settings store holding the three notification switches
     */
    public AndroidTaskNotifier(Context context, SettingsStore settings) {
        this.context = context.getApplicationContext() == null
                ? context : context.getApplicationContext();
        this.settings = settings;
    }

    /** Posts the transition notification when its switch is on and the system allows it. */
    @Override public void notify(Kind kind) {
        if (!switchEnabled(kind)) {
            return;
        }
        NotificationManager manager =
                (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null || !permitted(manager)) {
            return;
        }
        if (!channelReady) {
            ensureChannel(manager);
            channelReady = true;
        }
        manager.notify(notificationId(kind), build(kind));
    }

    /** Reports whether the preference guarding {@code kind} is on. */
    private boolean switchEnabled(Kind kind) {
        Field field;
        if (kind == Kind.COMPLETED) {
            field = Field.NOTIFY_TASK_COMPLETE;
        } else if (kind == Kind.INTERRUPTED) {
            field = Field.NOTIFY_TASK_INTERRUPTED;
        } else {
            field = Field.NOTIFY_NEEDS_CONFIRMATION;
        }
        return Boolean.parseBoolean(settings.get(field.key, field.fallback));
    }

    /** Reports whether the app may post notifications at all. */
    private boolean permitted(NotificationManager manager) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            return false;
        }
        return manager.areNotificationsEnabled();
    }

    /** Creates the user-visible task notification channel; existing settings are preserved. */
    private void ensureChannel(NotificationManager manager) {
        NotificationChannel channel = new NotificationChannel(CHANNEL_ID,
                context.getString(R.string.notification_task_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT);
        channel.setDescription(context.getString(R.string.notification_task_channel_desc));
        manager.createNotificationChannel(channel);
    }

    /** Builds the notification for one transition with a launch intent back into the app. */
    private Notification build(Kind kind) {
        int title;
        int text;
        if (kind == Kind.COMPLETED) {
            title = R.string.notification_task_completed_title;
            text = R.string.notification_task_completed_text;
        } else if (kind == Kind.INTERRUPTED) {
            title = R.string.notification_task_interrupted_title;
            text = R.string.notification_task_interrupted_text;
        } else {
            title = R.string.notification_task_confirmation_title;
            text = R.string.notification_task_confirmation_text;
        }
        Notification.Builder builder = new Notification.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_keepalive_notification)
                .setContentTitle(context.getString(title))
                .setContentText(context.getString(text))
                .setCategory(Notification.CATEGORY_STATUS)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setAutoCancel(true);
        Intent launch = context.getPackageManager()
                .getLaunchIntentForPackage(context.getPackageName());
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            builder.setContentIntent(PendingIntent.getActivity(context, 0, launch,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        }
        return builder.build();
    }

    /** Returns the stable notification id of one transition. */
    private int notificationId(Kind kind) {
        if (kind == Kind.COMPLETED) {
            return COMPLETED_NOTIFICATION_ID;
        }
        return kind == Kind.INTERRUPTED
                ? INTERRUPTED_NOTIFICATION_ID : CONFIRMATION_NOTIFICATION_ID;
    }
}
