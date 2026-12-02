package cn.lineai.runtime;

import android.app.Activity;
import android.app.NotificationManager;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.view.View;

import cn.lineai.feature.settings.NotificationSettingsPage;

/**
 * Builds the notification settings page and supplies its system permission plumbing.
 *
 * <p>The page only reports the user's enabling gesture; this host decides whether the runtime
 * permission must be requested and how the Android notification settings are opened.</p>
 */
final class NotificationPageFactory {

    private static final int NOTIFICATION_REQUEST = 7303;

    /** Utility class; not instantiable. */
    private NotificationPageFactory() { }

    /**
     * Creates the notification page over the shared settings state.
     *
     * @param host page host providing the activity, theme, navigation and settings dispatcher
     * @return the rendered notification settings page
     */
    static View create(PageHost host) {
        NotificationSettingsPage page = new NotificationSettingsPage(host.activity(),
                host.tokens(), host.navigation()::back, host.graph().preferences()::dispatch,
                new NotificationSettingsPage.Listener() {
                    @Override public boolean notificationsEnabled() {
                        return permitted(host.activity());
                    }
                    @Override public void onRequestNotificationPermission() {
                        request(host.activity());
                    }
                    @Override public void onOpenNotificationSettings() {
                        openSettings(host);
                    }
                });
        page.render(host.graph().preferences().state());
        return page;
    }

    /** Reports whether the app may post notifications on this device and Android version. */
    private static boolean permitted(Activity activity) {
        NotificationManager manager =
                (NotificationManager) activity.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null || !manager.areNotificationsEnabled()) {
            return false;
        }
        return Build.VERSION.SDK_INT < 33
                || activity.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED;
    }

    /** Requests the runtime notification permission on Android 13 and newer. */
    private static void request(Activity activity) {
        if (Build.VERSION.SDK_INT >= 33) {
            activity.requestPermissions(new String[] {
                    android.Manifest.permission.POST_NOTIFICATIONS}, NOTIFICATION_REQUEST);
        }
    }

    /** Opens this app's notification settings screen, falling back to the host message. */
    private static void openSettings(PageHost host) {
        Intent intent = new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS);
        intent.putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,
                host.activity().getPackageName());
        try {
            host.activity().startActivity(intent);
        } catch (ActivityNotFoundException error) {
            host.unavailable();
        }
    }
}
