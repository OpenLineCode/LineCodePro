package cn.lineai.feature.settings;

import java.util.LinkedHashMap;
import java.util.Map;

import cn.lineai.core.kernel.time.Scheduler;
import cn.lineai.core.model.SurfaceFade;
import cn.lineai.core.model.ThemePalette;
import cn.lineai.data.api.SettingsStore;

/** Reads and writes the theme mode plus the custom palette in the settings store. */
public final class ThemePreferences {

    public static final String MODE_KEY = "ui.themeMode";
    /** Settings key storing the file path of the user backdrop image; empty when unset. */
    public static final String BACKDROP_KEY = "ui.backdropImage";
    /** Settings key storing the panel transparency percentage, {@code 0} to {@code 100}. */
    public static final String TRANSPARENCY_KEY = "ui.backdropTransparency";
    /** Settings key storing whether the backdrop is blurred (frosted glass). */
    public static final String FROSTED_KEY = "ui.backdropFrosted";
    private static final String COLOR_PREFIX = "ui.custom.";
    private static final int MAX_TRANSPARENCY = 100;

    private final SettingsStore settings;
    private final Scheduler scheduler;
    private int backdropRevision;

    /**
     * Creates a theme preference facade.
     *
     * @param settings backing key-value store
     * @param scheduler scheduler used to run persistence on I/O and callbacks on the main thread
     */
    public ThemePreferences(SettingsStore settings, Scheduler scheduler) {
        this.settings = settings;
        this.scheduler = scheduler;
    }

    /**
     * Returns the persisted theme mode, normalized to a supported mode identifier.
     *
     * @return one of the {@link ThemePalette} mode constants
     */
    public String mode() {
        return ThemePalette.normalizeMode(settings.get(MODE_KEY, ThemePalette.MODE_SYSTEM));
    }

    /**
     * Loads the persisted custom palette, keeping only values that parse as hex colors.
     *
     * @return map of editable palette keys to hex color strings; empty when unset
     */
    public Map<String, String> customColors() {
        Map<String, String> colors = new LinkedHashMap<>();
        for (String key : ThemePalette.EDITABLE_KEYS) {
            String value = settings.get(COLOR_PREFIX + key, "");
            if (ThemePalette.isHexColor(value)) colors.put(key, value);
        }
        return colors;
    }

    /**
     * Resolves a concrete palette for the requested mode.
     *
     * <p>Custom mode applies the stored color overrides; system mode delegates to the configured
     * day/night flag; all other modes map to their built-in palette.</p>
     *
     * @param mode requested theme mode identifier
     * @param colors custom palette overrides used only in custom mode
     * @param night day/night flag consulted for system mode
     * @return the palette to render with
     */
    public ThemePalette resolve(String mode, Map<String, String> colors, boolean night) {
        String normalized = ThemePalette.normalizeMode(mode);
        if (ThemePalette.MODE_CUSTOM.equals(normalized)) {
            return ThemePalette.customDefault().withCustomColors(colors);
        }
        if (ThemePalette.MODE_SYSTEM.equals(normalized)) {
            return night ? ThemePalette.dark() : ThemePalette.light();
        }
        return ThemePalette.forMode(normalized);
    }

    /**
     * Resolves the palette for the currently persisted mode and colors.
     *
     * @param night day/night flag consulted for system mode
     * @return the palette to render with at startup
     */
    public ThemePalette initial(boolean night) {
        return tinted(night);
    }

    /**
     * Resolves the persisted palette and applies the stored panel transparency.
     *
     * @param night day/night flag consulted for system mode
     * @return the palette the UI should render with right now
     */
    public ThemePalette tinted(boolean night) {
        return preview(transparency(), night);
    }

    /**
     * Resolves the persisted palette with an arbitrary transparency, without persisting it.
     *
     * <p>Used by the transparency slider for live previews: the mode and custom colours still come
     * from the store, only the transparency is taken from the caller.</p>
     *
     * @param percent transparency to preview, {@code 0} to {@code 100}
     * @param night day/night flag consulted for system mode
     * @return the palette the UI should render with while dragging
     */
    public ThemePalette preview(int percent, boolean night) {
        return SurfaceFade.apply(resolve(mode(), customColors(), night), percent);
    }

    /**
     * Returns the stored panel transparency.
     *
     * @return percentage from {@code 0} (opaque panels) to {@code 100} (nearly clear)
     */
    public int transparency() {
        return clamp(settings.get(TRANSPARENCY_KEY, "0"));
    }

    /**
     * Returns the stored backdrop image path.
     *
     * @return absolute file path, or the empty string when no backdrop is set
     */
    public String backdropPath() {
        return settings.get(BACKDROP_KEY, "");
    }

    /** Main-thread cache revision for replacements that reuse the same private file path. */
    public int backdropRevision() {
        return backdropRevision;
    }

    /**
     * Returns whether the backdrop is blurred.
     *
     * @return true when the frosted-glass treatment is enabled
     */
    public boolean frosted() {
        return Boolean.parseBoolean(settings.get(FROSTED_KEY, "false"));
    }

    /**
     * Persists the theme mode asynchronously and reports completion on the main thread.
     *
     * @param mode theme mode to persist; unrecognized values normalize to system
     * @param done callback executed on the main thread after the write completes
     */
    public void saveMode(String mode, Runnable done) {
        scheduler.io(() -> {
            settings.put(MODE_KEY, ThemePalette.normalizeMode(mode));
            scheduler.main(done);
        });
    }

    /**
     * Persists the custom palette asynchronously and switches the theme mode to custom, matching
     * the legacy editor behavior.
     *
     * @param colors hex color overrides keyed by editable palette key; invalid entries are skipped
     * @param done callback executed on the main thread after the write completes
     */
    public void saveColors(Map<String, String> colors, Runnable done) {
        scheduler.io(() -> {
            for (String key : ThemePalette.EDITABLE_KEYS) {
                String value = colors.get(key);
                if (ThemePalette.isHexColor(value)) settings.put(COLOR_PREFIX + key, value);
            }
            settings.put(MODE_KEY, ThemePalette.MODE_CUSTOM);
            scheduler.main(done);
        });
    }

    /**
     * Persists the panel transparency.
     *
     * @param percent percentage from {@code 0} to {@code 100}; values outside the range are clamped
     * @param done callback executed on the main thread after the write completes
     */
    public void saveTransparency(int percent, Runnable done) {
        scheduler.io(() -> {
            settings.put(TRANSPARENCY_KEY, Integer.toString(clamp(Integer.toString(percent))));
            scheduler.main(done);
        });
    }

    /**
     * Persists the backdrop image path, the frosted flag and the transparency in one write.
     *
     * @param path absolute file path, or the empty string to clear the backdrop
     * @param frosted whether the backdrop is blurred
     * @param percent transparency to store alongside the image
     * @param done callback executed on the main thread after the write completes
     */
    public void saveBackdrop(String path, boolean frosted, int percent, Runnable done) {
        scheduler.io(() -> {
            settings.put(BACKDROP_KEY, path == null ? "" : path);
            settings.put(FROSTED_KEY, Boolean.toString(frosted));
            settings.put(TRANSPARENCY_KEY, Integer.toString(clamp(Integer.toString(percent))));
            scheduler.main(() -> {
                backdropRevision++;
                done.run();
            });
        });
    }

    /** Parses a stored percentage, clamping it into the supported range. */
    private static int clamp(String raw) {
        int value;
        try {
            value = Integer.parseInt(raw == null ? "" : raw.trim());
        } catch (NumberFormatException error) {
            return 0;
        }
        return Math.max(0, Math.min(MAX_TRANSPARENCY, value));
    }
}
