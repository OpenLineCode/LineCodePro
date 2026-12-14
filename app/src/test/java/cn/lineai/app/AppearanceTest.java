package cn.lineai.app;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.net.Uri;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.SeekBar;

import cn.lineai.core.mvi.nav.Params;
import cn.lineai.feature.chat.ChatComposer;
import cn.lineai.feature.chat.ChatExportActions;
import cn.lineai.feature.chat.ChatScreenView;
import cn.lineai.feature.settings.AppearanceSettingsPage;
import cn.lineai.feature.settings.SettingsScreens;
import cn.lineai.runtime.ArchiveActions;
import cn.lineai.runtime.NextApp;
import cn.lineai.runtime.SafActions;
import cn.lineai.ui.kit.BackdropView;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;
import java.util.function.BooleanSupplier;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowActivity;
import org.robolectric.shadows.ShadowPausedLooper;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

/** Verifies that backdrop selection and navigation stay isolated from the chat surface. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = NextApp.class)
public class AppearanceTest {
    @Test public void documentPickersHaveDistinctRequestCodes() throws IllegalAccessException {
        Map<Integer, String> codes = new HashMap<>();
        for (Class<?> flow : new Class<?>[] {ArchiveActions.class, ChatExportActions.class, SafActions.class}) {
            for (Field field : flow.getFields()) {
                if (!field.getName().startsWith("REQUEST_")) continue;
                assertNull(field.getName(), codes.put(field.getInt(null), field.getName()));
            }
        }
    }

    @Test public void translucentSettingsHideChatUntilReturningToRoot() {
        try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity activity = controller.get();
            ViewGroup content = activity.findViewById(android.R.id.content);
            ChatScreenView chat = find(content, ChatScreenView.class);
            ChatComposer composer = find(chat, ChatComposer.class);
            composer.setDraft("Unsent draft");
            assertTrue(chat.isShown());
            activity.onOpenSettings();
            assertFalse(chat.isShown());
            activity.navigation().push(SettingsScreens.APPEARANCE.key(Params.Empty.INSTANCE), false);
            activity.graph().theme().apply(activity.graph().themePreferences().preview(90, false));
            assertFalse(chat.isShown());
            activity.navigation().back();
            assertFalse(chat.isShown());
            activity.navigation().back();
            assertSame(chat, find(content, ChatScreenView.class));
            assertTrue(chat.isShown());
            assertEquals("Unsent draft", composer.draft());
        }
    }

    @Test public void selectingReplacingAndClearingUpdatesTheVisibleBackdropAndControls() {
        try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity activity = controller.get();
            activity.navigation().push(SettingsScreens.APPEARANCE.key(Params.Empty.INSTANCE), false);
            ViewGroup content = activity.findViewById(android.R.id.content);
            BackdropView layer = find(content, BackdropView.class);
            AppearanceSettingsPage page = find(content, AppearanceSettingsPage.class);
            SeekBar slider = find(page, SeekBar.class);
            EditText input = find(page, EditText.class);
            assertFalse(layer.isShown());
            selectImage(activity, 12);
            await(layer::isShown);
            assertEquals(12, ((BitmapDrawable) layer.getDrawable()).getBitmap().getWidth());
            assertEquals(35, slider.getProgress());
            assertEquals("35", input.getText().toString());

            input.setText("72");
            assertEquals(72, slider.getProgress());
            input.onEditorAction(EditorInfo.IME_ACTION_DONE);
            await(() -> activity.graph().themePreferences().transparency() == 72);
            activity.onActivityResult(SafActions.REQUEST_BACKDROP, Activity.RESULT_CANCELED, null);
            assertTrue(layer.isShown());
            selectImage(activity, 24);
            await(() -> ((BitmapDrawable) layer.getDrawable()).getBitmap().getWidth() == 24);
            assertEquals(72, slider.getProgress());
            assertEquals("72", input.getText().toString());

            activity.clearBackdropImage();
            await(() -> !layer.isShown());
            assertEquals(0, slider.getProgress());
            assertEquals("0", input.getText().toString());
        }
    }

    private static void selectImage(MainActivity activity, int width) {
        activity.pickBackdropImage();
        ShadowActivity.IntentForResult picker = shadowOf(activity).getNextStartedActivityForResult();
        assertEquals("image/*", picker.intent.getType());
        assertEquals(SafActions.REQUEST_BACKDROP, picker.requestCode);
        Uri uri = Uri.parse("content://picker/image/" + width);
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        Bitmap image = Bitmap.createBitmap(width, 12, Bitmap.Config.ARGB_8888);
        assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, data));
        shadowOf(activity.getContentResolver()).registerInputStream(uri, new ByteArrayInputStream(data.toByteArray()));
        activity.onActivityResult(picker.requestCode, Activity.RESULT_OK, new Intent().setData(uri));
    }

    /** Drain main-thread callbacks while the application scheduler copies and decodes the image. */
    private static void await(BooleanSupplier ready) {
        ShadowPausedLooper main = (ShadowPausedLooper) shadowOf(Looper.getMainLooper());
        long deadline = System.nanoTime() + 5_000_000_000L;
        while (!ready.getAsBoolean() && System.nanoTime() < deadline) {
            main.poll(50);
            main.idle();
        }
        assertTrue(ready.getAsBoolean());
    }

    private static <T extends View> T find(View root, Class<T> type) {
        if (type.isInstance(root)) return type.cast(root);
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                T found = find(group.getChildAt(i), type);
                if (found != null) return found;
            }
        }
        return null;
    }
}
