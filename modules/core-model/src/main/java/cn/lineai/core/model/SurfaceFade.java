package cn.lineai.core.model;

/**
 * Fades the panel fills of a palette so a user backdrop image shows through the UI.
 *
 * <p>Only surfaces that sit directly over the window are faded: the page background, the three
 * surface tiers, the input field, both message bubbles and the code panel. Text, borders, accent
 * and state colours stay fully opaque, so contrast survives any transparency setting. A minimum
 * alpha keeps a readable backing behind the text instead of letting it float on the raw image.</p>
 */
public final class SurfaceFade {

    /** Lowest alpha a faded surface keeps, so text still has a readable backing. */
    private static final int MIN_ALPHA = 20;
    /** Highest transparency the UI renders, in percent. */
    private static final int MAX_PERCENT = 100;

    /** Utility class; the fade is a pure function. */
    private SurfaceFade() {
    }

    /**
     * Returns a copy of {@code base} with its panel fills faded.
     *
     * @param base palette to copy; null yields null so a failed load cannot blank the UI
     * @param percent requested transparency, {@code 0} (opaque) to {@code 100} (nearly clear)
     * @return the unchanged palette when no fade is requested, otherwise a faded copy
     */
    public static ThemePalette apply(ThemePalette base, int percent) {
        if (base == null) return null;
        int clamped = Math.max(0, Math.min(MAX_PERCENT, percent));
        if (clamped == 0) return base;
        float keep = (MAX_PERCENT - clamped) / (float) MAX_PERCENT;
        ThemePalette.Builder builder = new ThemePalette.Builder(base);
        builder.set(ThemePalette.KEY_BG, fade(base.bg, keep));
        builder.set(ThemePalette.KEY_SURFACE, fade(base.surface, keep));
        builder.set(ThemePalette.KEY_SURFACE_ELEVATED, fade(base.surfaceElevated, keep));
        builder.set(ThemePalette.KEY_SURFACE_LIGHT, fade(base.surfaceLight, keep));
        builder.set(ThemePalette.KEY_INPUT_BG, fade(base.inputBg, keep));
        builder.set(ThemePalette.KEY_USER_BUBBLE, fade(base.userBubble, keep));
        builder.set(ThemePalette.KEY_AI_BUBBLE, fade(base.aiBubble, keep));
        builder.set(ThemePalette.KEY_CODE_BG, fade(base.codeBg, keep));
        return builder.build();
    }

    /** Scales the alpha of one colour, never dropping below the readable floor. */
    private static int fade(int color, float keep) {
        int alpha = (color >>> 24) & 0xFF;
        int faded = Math.max(MIN_ALPHA, Math.round(alpha * keep));
        return (faded << 24) | (color & 0x00FFFFFF);
    }
}
