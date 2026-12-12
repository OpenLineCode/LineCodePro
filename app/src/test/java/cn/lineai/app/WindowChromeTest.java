package cn.lineai.app;

import android.app.Activity;
import android.app.Application;
import android.os.Build;
import android.view.View;
import android.view.Window;
import android.view.WindowInsetsController;
import android.widget.FrameLayout;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {29, 34, 36}, application = Application.class)
public class WindowChromeTest {
    @Test public void startupAppliesLightThemeBeforeContentIsInstalled() {
        try (ActivityController<Activity> activity = Robolectric.buildActivity(Activity.class)) {
            Window window = activity.get().getWindow();
            assertNull(window.peekDecorView());

            WindowChrome.apply(window);
            WindowChrome.applySystemBars(window, false);

            assertNotNull(window.peekDecorView());
            assertIcons(window, false);
        }
    }

    @Test public void darkThemeCanBeAppliedToAnUninitializedWindow() {
        try (ActivityController<Activity> activity = Robolectric.buildActivity(Activity.class)) {
            Window window = activity.get().getWindow();
            assertNull(window.peekDecorView());

            WindowChrome.applySystemBars(window, true);

            assertNotNull(window.peekDecorView());
            assertIcons(window, true);
        }
    }

    @Test public void themeChangesUpdateBothBarsAndPreserveWindowBehavior() {
        try (ActivityController<Activity> activity = Robolectric.buildActivity(Activity.class).setup()) {
            activity.get().setContentView(new FrameLayout(activity.get()));
            Window window = activity.get().getWindow();
            if (Build.VERSION.SDK_INT >= 30) {
                window.getInsetsController().setSystemBarsBehavior(
                        WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            } else {
                window.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
            }

            WindowChrome.applySystemBars(window, false);
            assertIcons(window, false);
            WindowChrome.applySystemBars(window, true);
            assertIcons(window, true);
            WindowChrome.applySystemBars(window, false);
            assertIcons(window, false);

            if (Build.VERSION.SDK_INT >= 30) {
                assertEquals(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE,
                        window.getInsetsController().getSystemBarsBehavior());
            } else {
                assertEquals(View.SYSTEM_UI_FLAG_LAYOUT_STABLE,
                        window.getDecorView().getSystemUiVisibility() & View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
            }
        }
    }

    private static void assertIcons(Window window, boolean dark) {
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController controller = window.getInsetsController();
            assertNotNull(controller);
            int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            assertEquals(dark ? 0 : mask, controller.getSystemBarsAppearance() & mask);
        } else {
            int mask = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            assertEquals(dark ? 0 : mask, window.getDecorView().getSystemUiVisibility() & mask);
        }
    }
}
