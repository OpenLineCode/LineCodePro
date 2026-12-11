package cn.lineai.runtime;

import android.app.Activity;
import android.widget.Toast;

import cn.lineai.core.kernel.time.Scheduler;
import cn.lineai.feature.settings.ReleaseInfo;
import cn.lineai.feature.settings.UpdateChecker;
import cn.lineai.feature.settings.UpdateDialog;
import cn.lineai.feature.settings.UpdatePreferences;
import cn.lineai.feature.settings.VersionNumbers;
import cn.lineai.ui.i18n.R;

/**
 * Manual "check for updates" flow started from the About screen.
 *
 * <p>Kept out of the settings page factory so the flow has one owner: record the opt-in, fetch the
 * release feed on io, then either show the release card or a status toast on main. Every host touch
 * after the round trip is guarded, because a slow or blocked GitHub request can outlive the activity
 * that started it.</p>
 */
public final class UpdateActions {

    /** Canonical project home; the release feed uses the same owner. */
    public static final String REPOSITORY_URL = "https://github.com/OpenLineCode/LineCodePro";

    /** Utility class; the flow is static. */
    private UpdateActions() {
    }

    /**
     * Checks the latest GitHub release and reports it to the user.
     *
     * @param host host providing the activity, graph and scheduler
     */
    public static void check(PageHost host) {
        // The manual check is the user's opt-in to update checks, so record it before the request
        // can fail; later launches may then check automatically unless reminders are muted.
        new UpdatePreferences(host.graph().settings()).setManualChecked(true);
        Toast.makeText(host.activity(), R.string.update_checking, Toast.LENGTH_SHORT).show();
        Scheduler scheduler = host.graph().scheduler();
        String current = AppInfo.versionName(host.activity());
        scheduler.io(() -> {
            ReleaseInfo release = UpdateChecker.latest();
            scheduler.main(() -> {
                if (!canPresent(host)) return;
                if (release == null) {
                    Toast.makeText(host.activity(), R.string.update_check_failed,
                            Toast.LENGTH_LONG).show();
                } else if (VersionNumbers.isNewer(release.version, current)) {
                    showRelease(host, release);
                } else {
                    Toast.makeText(host.activity(), R.string.update_up_to_date,
                            Toast.LENGTH_SHORT).show();
                }
            });
        });
    }

    /** Shows the release card, tolerating a window token that went away mid-request. */
    private static void showRelease(PageHost host, ReleaseInfo release) {
        try {
            UpdateDialog.show(host.activity(), host.tokens(), release,
                    new UpdatePreferences(host.graph().settings()),
                    () -> host.openLink(release.htmlUrl));
        } catch (RuntimeException error) {
            Toast.makeText(host.activity(), R.string.update_check_failed,
                    Toast.LENGTH_LONG).show();
        }
    }

    /** True while the host activity can still own a dialog or a toast. */
    private static boolean canPresent(PageHost host) {
        Activity activity = host.activity();
        return activity != null && !activity.isFinishing() && !activity.isDestroyed();
    }
}
