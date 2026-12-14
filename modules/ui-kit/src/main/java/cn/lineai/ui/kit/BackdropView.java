package cn.lineai.ui.kit;

import android.content.Context;
import android.graphics.Bitmap;
import android.util.AttributeSet;
import android.widget.ImageView;

/**
 * Full-bleed backdrop layer drawn behind the chat and every settings page.
 *
 * <p>The layer remembers the last requested source key, so a theme change that does not
 * touch the backdrop image never re-decodes megabytes of pixels. Callers decode on a background
 * thread and hand the finished bitmap over on the main thread through {@link #show}.</p>
 */
public final class BackdropView extends ImageView {

    private String sourceKey = "";

    /**
     * Creates the layer, hidden until an image arrives.
     *
     * @param context hosting context
     */
    public BackdropView(Context context) {
        this(context, null);
    }

    /**
     * Creates the layer from an inflated tag.
     *
     * @param context hosting context
     * @param attributes inflater attributes, unused
     */
    public BackdropView(Context context, AttributeSet attributes) {
        super(context, attributes);
        setScaleType(ScaleType.CENTER_CROP);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setVisibility(GONE);
    }

    /**
     * Claims the latest request before decoding so repeated live previews share one load.
     *
     * @param key identifier combining the image path, frosted flag and revision
     * @return true when the caller should load the new source
     */
    public boolean beginLoad(String key) {
        if (key.equals(sourceKey)) return false;
        sourceKey = key;
        return true;
    }

    /**
     * Shows or clears the latest backdrop, ignoring decodes superseded by another request.
     *
     * @param bitmap decoded image, or null to clear the backdrop
     * @param key identifier of the source the bitmap came from
     */
    public void show(Bitmap bitmap, String key) {
        if (!key.equals(sourceKey)) return;
        setImageBitmap(bitmap);
        setVisibility(bitmap == null ? GONE : VISIBLE);
    }
}
