package cn.lineai.runtime;

import android.app.Activity;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

import cn.lineai.core.kernel.time.Scheduler;
import cn.lineai.feature.settings.ThemePreferences;
import cn.lineai.ui.i18n.R;
import cn.lineai.ui.kit.BackdropView;

/**
 * Backdrop image storage and loading for the custom-background feature.
 *
 * <p>Picked images are copied into app storage instead of keeping a content URI, so the backdrop
 * survives a revoked SAF grant and the file can be deleted without touching the gallery. Decoding
 * happens on the io scheduler: a photo scaled down before it reaches the layer keeps memory flat,
 * and the frosted treatment is a much smaller decode upscaled by the view rather than a per-frame
 * blur.</p>
 */
public final class BackdropActions {

    /** Stored file name of the imported backdrop, inside the app files directory. */
    private static final String FILE_NAME = "backdrop.img";
    /** Transparency applied when the user picks an image while the slider sits at zero. */
    private static final int DEFAULT_TRANSPARENCY = 35;
    /** Longest edge the decoded backdrop keeps; larger images are sampled down. */
    private static final int MAX_EDGE_PX = 1080;
    /** Divisor applied to the sample size for the frosted treatment. */
    private static final int FROST_FACTOR = 8;

    /** Utility class; the flows are static. */
    private BackdropActions() {
    }

    /**
     * Copies a picked image into app storage and activates it.
     *
     * @param host host providing the activity, graph and scheduler
     * @param uri document chosen in the system picker
     */
    static void importImage(PageHost host, Uri uri) {
        Activity activity = host.activity();
        Scheduler scheduler = host.graph().scheduler();
        File target = new File(activity.getFilesDir(), FILE_NAME);
        scheduler.io(() -> {
            try (InputStream input = activity.getContentResolver().openInputStream(uri);
                 OutputStream output = new FileOutputStream(target)) {
                if (input == null) throw new IOException("picker returned no stream");
                byte[] buffer = new byte[8192];
                int read;
                while ((read = input.read(buffer)) != -1) output.write(buffer, 0, read);
            } catch (IOException | RuntimeException error) {
                scheduler.main(() -> Toast.makeText(activity, R.string.backdrop_import_failed,
                        Toast.LENGTH_LONG).show());
                return;
            }
            ThemePreferences theme = host.graph().themePreferences();
            int transparency = theme.transparency() == 0 ? DEFAULT_TRANSPARENCY
                    : theme.transparency();
            theme.saveBackdrop(target.getAbsolutePath(), theme.frosted(), transparency,
                    () -> apply(host));
        });
    }

    /**
     * Deletes the stored backdrop image and returns the UI to an opaque background.
     *
     * @param host host providing the activity, graph and scheduler
     */
    public static void clear(PageHost host) {
        ThemePreferences theme = host.graph().themePreferences();
        File file = new File(host.activity().getFilesDir(), FILE_NAME);
        host.graph().scheduler().io(() -> {
            if (file.exists() && !file.delete()) {
                // Nothing to recover: the preference is cleared either way and the stale file is
                // overwritten by the next import.
                android.util.Log.w("LineCodeBackdrop", "cannot delete " + file.getAbsolutePath());
            }
            theme.saveBackdrop("", false, 0, () -> apply(host));
        });
    }

    /**
     * Loads the persisted backdrop into the layer, skipping the decode when it is already shown.
     *
     * @param host host providing the activity, graph and scheduler
     * @param layer layer to fill; may be null while the shell is closing
     */
    public static void load(PageHost host, BackdropView layer) {
        if (layer == null) return;
        ThemePreferences theme = host.graph().themePreferences();
        String path = theme.backdropPath();
        boolean frosted = theme.frosted();
        String key = path + '|' + frosted + '|' + theme.backdropRevision();
        if (!layer.beginLoad(key)) return;
        if (path.isEmpty()) {
            layer.show(null, key);
            return;
        }
        File file = new File(path);
        Scheduler scheduler = host.graph().scheduler();
        scheduler.io(() -> {
            Bitmap bitmap = decode(file, frosted);
            scheduler.main(() -> layer.show(bitmap, key));
        });
    }

    /** Republishes the palette so every surface reflects the stored preferences. */
    private static void apply(PageHost host) {
        boolean night = (host.activity().getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        host.graph().theme().apply(host.graph().themePreferences().tinted(night));
    }

    /** Decodes the stored image at a size that suits the screen, optionally pre-frosted. */
    private static Bitmap decode(File file, boolean frosted) {
        if (!file.isFile()) return null;
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
        int longest = Math.max(bounds.outWidth, bounds.outHeight);
        int sample = 1;
        while (longest / sample > MAX_EDGE_PX) sample *= 2;
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = frosted ? sample * FROST_FACTOR : sample;
        options.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap decoded = BitmapFactory.decodeFile(file.getAbsolutePath(), options);
        if (decoded == null && frosted) {
            options.inSampleSize = sample;
            decoded = BitmapFactory.decodeFile(file.getAbsolutePath(), options);
        }
        return decoded;
    }
}
