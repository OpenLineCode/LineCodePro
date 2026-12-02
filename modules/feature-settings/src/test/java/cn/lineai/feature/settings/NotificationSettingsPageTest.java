package cn.lineai.feature.settings;

import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Switch;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.List;

import cn.lineai.core.model.ThemePalette;
import cn.lineai.core.model.UiPreferences;
import cn.lineai.core.service.SettingsAction;
import cn.lineai.ui.i18n.R;
import cn.lineai.ui.tokens.Tokens;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class NotificationSettingsPageTest {

    private ActivityController<Activity> controller;
    private Activity activity;
    private final List<SettingsAction> actions = new ArrayList<>();
    private boolean notificationsEnabled;
    private int permissionRequests;
    private int openedSettings;

    @Before
    public void setUp() {
        controller = Robolectric.buildActivity(Activity.class).setup();
        activity = controller.get();
        actions.clear();
        notificationsEnabled = false;
        permissionRequests = 0;
        openedSettings = 0;
    }

    @After
    public void tearDown() {
        controller.pause().stop().destroy();
    }

    @Test
    public void switchesReflectStoredPreferences() {
        NotificationSettingsPage page = page(UiPreferences.defaults()
                .with(UiPreferences.Field.NOTIFY_TASK_COMPLETE, "true")
                .with(UiPreferences.Field.NOTIFY_NEEDS_CONFIRMATION, "true"));

        List<Switch> switches = switches(page);
        assertEquals("the page owns one switch per event", 3, switches.size());
        assertTrue("completed is on", switches.get(0).isChecked());
        assertFalse("interrupted is off", switches.get(1).isChecked());
        assertTrue("confirmation is on", switches.get(2).isChecked());
    }

    @Test
    public void togglingASwitchPersistsItsField() {
        NotificationSettingsPage page = page(UiPreferences.defaults());

        switches(page).get(2).setChecked(true);

        assertEquals(1, actions.size());
        SettingsAction.Change change = (SettingsAction.Change) actions.get(0);
        assertEquals(UiPreferences.Field.NOTIFY_NEEDS_CONFIRMATION, change.field);
        assertEquals("true", change.value);
    }

    @Test
    public void enablingASwitchRequestsPermissionWhenNotificationsAreOff() {
        NotificationSettingsPage page = page(UiPreferences.defaults());

        switches(page).get(0).setChecked(true);

        assertEquals("one prompt for the enabling gesture", 1, permissionRequests);
    }

    @Test
    public void enablingASwitchSkipsThePromptWhenNotificationsAreAllowed() {
        notificationsEnabled = true;
        NotificationSettingsPage page = page(UiPreferences.defaults());

        switches(page).get(0).setChecked(true);

        assertEquals(0, permissionRequests);
    }

    @Test
    public void disablingASwitchNeverRequestsPermission() {
        NotificationSettingsPage page = page(UiPreferences.defaults()
                .with(UiPreferences.Field.NOTIFY_TASK_INTERRUPTED, "true"));

        switches(page).get(1).setChecked(false);

        assertEquals(0, permissionRequests);
    }

    @Test
    public void permissionRowOpensSystemSettings() {
        NotificationSettingsPage page = page(UiPreferences.defaults());

        View title = findText(page, activity.getString(R.string.screen_notification_permission_label));
        View clickable = title;
        while (clickable != null && !clickable.isClickable()) {
            clickable = clickable.getParent() instanceof View
                    ? (View) clickable.getParent() : null;
        }
        assertTrue("the permission row must be clickable", clickable != null);
        clickable.performClick();

        assertEquals(1, openedSettings);
    }

    private NotificationSettingsPage page(UiPreferences values) {
        NotificationSettingsPage page = new NotificationSettingsPage(activity,
                Tokens.of(ThemePalette.dark()), () -> { }, actions::add,
                new NotificationSettingsPage.Listener() {
                    @Override public boolean notificationsEnabled() {
                        return notificationsEnabled;
                    }
                    @Override public void onRequestNotificationPermission() {
                        permissionRequests++;
                    }
                    @Override public void onOpenNotificationSettings() {
                        openedSettings++;
                    }
                });
        page.render(new SettingsState(values, values, null, true, null));
        activity.setContentView(page);
        return page;
    }

    private List<Switch> switches(View root) {
        List<Switch> result = new ArrayList<>();
        collectSwitches(root, result);
        return result;
    }

    private static void collectSwitches(View root, List<Switch> out) {
        if (root instanceof Switch) {
            out.add((Switch) root);
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                collectSwitches(group.getChildAt(i), out);
            }
        }
    }

    private static View findText(View root, String expected) {
        if (root instanceof android.widget.TextView
                && ((android.widget.TextView) root).getText().toString().equals(expected)) {
            return root;
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = findText(group.getChildAt(i), expected);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }
}
