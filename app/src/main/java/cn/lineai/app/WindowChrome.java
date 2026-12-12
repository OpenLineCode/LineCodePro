package cn.lineai.app;

import android.graphics.Color;
import android.os.Build;
import android.view.View;
import android.view.Window;
import android.widget.FrameLayout;

/**
 * Edge-to-edge window chrome for the shell activity.
 *
 * <p>The app draws its own background, so both system bars become transparent and the content is
 * allowed to run under them. Keeping the two configurations here leaves the activity to the shell
 * wiring and keeps it inside the source budget.</p>
 */
final class WindowChrome {

    /** Utility class; the configuration is static. */
    private WindowChrome() {
    }

    /**
     * Makes the window draw edge to edge with transparent system bars.
     *
     * @param window activity window to configure
     */
    static void apply(Window window) {
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false);
        } else {
            window.getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        }
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 29) {
            window.setNavigationBarContrastEnforced(false);
            window.setStatusBarContrastEnforced(false);
        }
    }

    /**
     * Picks light or dark system-bar icons to match the active palette.
     *
     * <p>The manifest booleans only follow the system night mode, so a light in-app theme on a dark
     * device would otherwise draw white icons on a near-white bar. Every theme switch calls this
     * again to keep the bars readable.</p>
     *
     * @param window activity window whose bars should be retinted
     * @param dark true when the active palette is dark, which needs light icons
     */
    static void applySystemBars(Window window, boolean dark) {
        // PhoneWindow.getInsetsController() dereferences the decor even before setContentView().
        View decor = window.getDecorView();
        if (Build.VERSION.SDK_INT >= 30) {
            android.view.WindowInsetsController controller = window.getInsetsController();
            if (controller == null) return;
            int mask = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            controller.setSystemBarsAppearance(dark ? 0 : mask, mask);
            return;
        }
        int flags = decor.getSystemUiVisibility();
        int light = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        decor.setSystemUiVisibility(dark ? flags & ~light : flags | light);
    }

    /**
     * Pads the overlay for system bars and the keyboard on every API level.
     *
     * @param overlay full-screen container holding the pushed pages
     */
    static void installInsets(FrameLayout overlay) {
        overlay.setOnApplyWindowInsetsListener((view, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(
                        android.view.WindowInsets.Type.systemBars()
                                | android.view.WindowInsets.Type.displayCutout());
                android.graphics.Insets ime = insets.getInsets(android.view.WindowInsets.Type.ime());
                overlay.setPadding(bars.left, bars.top, bars.right,
                        Math.max(bars.bottom, ime.bottom));
            } else {
                overlay.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                        insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            }
            return insets;
        });
    }
}
