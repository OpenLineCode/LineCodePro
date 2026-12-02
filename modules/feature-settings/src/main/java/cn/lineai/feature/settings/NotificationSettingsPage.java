package cn.lineai.feature.settings;

import android.content.Context;

import java.util.function.Consumer;

import cn.lineai.core.model.UiPreferences.Field;
import cn.lineai.core.service.SettingsAction;
import cn.lineai.ui.i18n.R;
import cn.lineai.ui.kit.Icons;
import cn.lineai.ui.kit.PreferenceRow;
import cn.lineai.ui.kit.SettingsPage;
import cn.lineai.ui.kit.SettingsSection;
import cn.lineai.ui.tokens.Tokens;

/**
 * Notification switches for task transitions: completion, interruption and confirmation.
 *
 * <p>Every switch dispatches a {@link SettingsAction.Change}; the page itself is stateless and
 * reflects whatever the latest {@link SettingsState} says. Turning a switch on while the system
 * permission is missing asks the host for it, so an enabled switch is not silently ineffective.</p>
 */
public final class NotificationSettingsPage extends SettingsPage implements SettingsStateView {

    /** Host callbacks for the system notification permission. */
    public interface Listener {
        /**
         * Returns whether the app may currently post system notifications.
         *
         * @return true when the permission is granted and notifications are enabled
         */
        boolean notificationsEnabled();

        /** Requests the runtime notification permission from the hosting activity. */
        void onRequestNotificationPermission();

        /** Opens the Android notification settings of this app. */
        void onOpenNotificationSettings();
    }

    private final PreferenceRow completed;
    private final PreferenceRow interrupted;
    private final PreferenceRow confirmation;

    /**
     * Builds the notification page with the three event switches and the permission entry.
     *
     * @param context Android context used to inflate views
     * @param tokens design tokens for the current theme
     * @param back action invoked when the user navigates back
     * @param dispatch consumer receiving settings actions for every switch
     * @param listener host callbacks for the notification permission
     */
    public NotificationSettingsPage(Context context, Tokens tokens, Runnable back,
                                    Consumer<SettingsAction> dispatch, Listener listener) {
        super(context, R.string.screen_notification_title, tokens, back);
        SettingsSection events = section(R.string.screen_notification_section_events);
        completed = toggle(events, Icons.CIRCLE_CHECK, R.string.screen_notification_complete_label,
                R.string.screen_notification_complete_desc, Field.NOTIFY_TASK_COMPLETE,
                dispatch, listener, true);
        interrupted = toggle(events, Icons.CIRCLE_ALERT,
                R.string.screen_notification_interrupted_label,
                R.string.screen_notification_interrupted_desc, Field.NOTIFY_TASK_INTERRUPTED,
                dispatch, listener, true);
        confirmation = toggle(events, Icons.SHIELD_CHECK,
                R.string.screen_notification_confirmation_label,
                R.string.screen_notification_confirmation_desc, Field.NOTIFY_NEEDS_CONFIRMATION,
                dispatch, listener, false);

        PreferenceRow permission = new PreferenceRow(getContext(), theme,
                PreferenceRow.Style.NAVIGATION, Icons.SHIELD,
                R.string.screen_notification_permission_label,
                R.string.screen_notification_permission_desc);
        permission.setOnClickListener(v -> listener.onOpenNotificationSettings());
        section(R.string.screen_notification_section_system).row(permission, false, 0);
    }

    /** Adds a switch row that dispatches the change and requests permission when enabling. */
    private PreferenceRow toggle(SettingsSection section, int icon, int label, int description,
                                 Field field, Consumer<SettingsAction> dispatch,
                                 Listener listener, boolean divider) {
        PreferenceRow row = new PreferenceRow(getContext(), theme, PreferenceRow.Style.SWITCH,
                icon, label, description);
        row.onToggle(value -> {
            dispatch.accept(new SettingsAction.Change(field, value.toString()));
            if (value && !listener.notificationsEnabled()) {
                listener.onRequestNotificationPermission();
            }
        });
        section.row(row, divider, 0);
        return row;
    }

    /**
     * Syncs the switches to the given state; they stay disabled until preferences load.
     *
     * @param state current settings state from the presenter
     */
    public void render(SettingsState state) {
        completed.checked(state.values.notifyTaskComplete());
        interrupted.checked(state.values.notifyTaskInterrupted());
        confirmation.checked(state.values.notifyNeedsConfirmation());
        completed.setEnabled(state.loaded);
        interrupted.setEnabled(state.loaded);
        confirmation.setEnabled(state.loaded);
    }
}
