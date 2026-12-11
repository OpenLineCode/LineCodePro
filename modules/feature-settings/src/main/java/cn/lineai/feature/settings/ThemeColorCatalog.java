package cn.lineai.feature.settings;

import cn.lineai.core.model.ThemePalette;
import cn.lineai.ui.i18n.R;

/**
 * Catalogue driving the custom-theme editor: the editable palette keys with their labels and the
 * starter swatches offered for whichever key is active.
 *
 * <p>Kept apart from the page so the editor screen stays inside the file-size budget and so the
 * colour table can be reviewed without reading the view code.</p>
 */
final class ThemeColorCatalog {

    /** One editable palette key with its label and description resources. */
    static final class Field {
        final String key;
        final int label;
        final int description;

        /** Creates a field descriptor. */
        Field(String key, int label, int description) {
            this.key = key;
            this.label = label;
            this.description = description;
        }
    }

    /** Editable palette keys in display order. */
    static final Field[] FIELDS = {
            new Field(ThemePalette.KEY_BG, R.string.screen_theme_color_background,
                    R.string.screen_theme_color_background_desc),
            new Field(ThemePalette.KEY_SURFACE, R.string.screen_theme_color_surface,
                    R.string.screen_theme_color_surface_desc),
            new Field(ThemePalette.KEY_SURFACE_ELEVATED, R.string.screen_theme_color_panel,
                    R.string.screen_theme_color_panel_desc),
            new Field(ThemePalette.KEY_SURFACE_LIGHT, R.string.screen_theme_color_panel_light,
                    R.string.screen_theme_color_panel_light_desc),
            new Field(ThemePalette.KEY_INPUT_BG, R.string.screen_theme_color_input,
                    R.string.screen_theme_color_input_desc),
            new Field(ThemePalette.KEY_TEXT, R.string.screen_theme_color_text,
                    R.string.screen_theme_color_text_desc),
            new Field(ThemePalette.KEY_TEXT_SECONDARY, R.string.screen_theme_color_text_secondary,
                    R.string.screen_theme_color_text_secondary_desc),
            new Field(ThemePalette.KEY_TEXT_TERTIARY, R.string.screen_theme_color_text_tertiary,
                    R.string.screen_theme_color_text_tertiary_desc),
            new Field(ThemePalette.KEY_TEXT_ON_COLOR, R.string.screen_theme_color_text_on_color,
                    R.string.screen_theme_color_text_on_color_desc),
            new Field(ThemePalette.KEY_ACCENT, R.string.screen_theme_color_accent,
                    R.string.screen_theme_color_accent_desc),
            new Field(ThemePalette.KEY_USER_BUBBLE, R.string.screen_theme_color_user_bubble,
                    R.string.screen_theme_color_user_bubble_desc),
            new Field(ThemePalette.KEY_AI_BUBBLE, R.string.screen_theme_color_ai_bubble,
                    R.string.screen_theme_color_ai_bubble_desc),
            new Field(ThemePalette.KEY_BORDER, R.string.screen_theme_color_border,
                    R.string.screen_theme_color_border_desc),
            new Field(ThemePalette.KEY_BORDER_LIGHT, R.string.screen_theme_color_border_light,
                    R.string.screen_theme_color_border_light_desc),
            new Field(ThemePalette.KEY_CODE_BG, R.string.screen_theme_color_code_background,
                    R.string.screen_theme_color_code_background_desc),
            new Field(ThemePalette.KEY_CODE_BORDER, R.string.screen_theme_color_code_border,
                    R.string.screen_theme_color_code_border_desc),
            new Field(ThemePalette.KEY_DANGER, R.string.screen_theme_color_danger,
                    R.string.screen_theme_color_danger_desc),
            new Field(ThemePalette.KEY_WARNING, R.string.screen_theme_color_warning,
                    R.string.screen_theme_color_warning_desc),
            new Field(ThemePalette.KEY_SUCCESS, R.string.screen_theme_color_success,
                    R.string.screen_theme_color_success_desc)
    };

    /** Quick-pick swatches shown under the field being edited. */
    static final String[] SWATCHES = {
            "#F4EFE6", "#FBF7EF", "#EEE5D8", "#E7DCCA",
            "#2B2118", "#6C5A49", "#9B8976", "#D97757",
            "#B86F50", "#EFE4D4", "#DDD0BF", "#6A7F46",
            "#0A0A0A", "#1C1C1E", "#FFFFFF", "#0A84FF",
            "#1E1E1E", "#252526", "#007ACC", "#D4D4D4",
            "#0D1117", "#161B22", "#2F81F7", "#E6EDF3",
            "#282828", "#FABD2F", "#EBDBB2", "#458588",
            "#64D2FF", "#FFD60A", "#30D158", "#FF453A"
    };

    /** Utility class; not instantiable. */
    private ThemeColorCatalog() {
    }
}
