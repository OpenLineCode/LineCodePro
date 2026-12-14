package cn.lineai.feature.settings;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import cn.lineai.ui.i18n.R;
import cn.lineai.ui.kit.Icons;
import cn.lineai.ui.kit.PreferenceRow;
import cn.lineai.ui.kit.SettingsPage;
import cn.lineai.ui.kit.SettingsSection;
import cn.lineai.ui.kit.Ui;
import cn.lineai.ui.tokens.Tokens;

/**
 * Backdrop image and panel translucency controls.
 *
 * <p>The transparency control pairs a slider with an exact numeric field: the slider previews the
 * change on every tick while the field carries the committed value, and both stay in sync without
 * fighting the caret. Writes are deferred to the end of a drag, to the editor action, to focus loss
 * and to page disposal, so dragging across the range cannot flood the settings store.</p>
 */
public final class AppearanceSettingsPage extends SettingsPage {

    /** Host callbacks for the backdrop picker and the display preferences. */
    public interface Listener {
        /** Opens the system image picker for a new backdrop. */
        void pickBackdrop();

        /** Deletes the current backdrop image and clears the preference. */
        void clearBackdrop();

        /** Previews a transparency value without persisting it. */
        void onPreview(int percent);

        /** Persists a transparency value and re-renders the app. */
        void onTransparency(int percent);

        /** Persists the frosted-glass flag and re-renders the app. */
        void onFrosted(boolean frosted);
    }

    private static final int MAX_TRANSPARENCY = 100;
    /** Minimum gap between live previews, in milliseconds. */
    private static final long PREVIEW_INTERVAL_MS = 80;

    private final Listener listener;
    private final ThemePreferences preferences;
    private final PreferenceRow backdropRow;
    private final PreferenceRow removeRow;
    private final PreferenceRow frostedRow;
    private final SeekBar slider;
    private final EditText input;
    private TextView hint;
    private int transparency;
    private boolean syncing;
    private boolean dirty;
    private long lastPreviewMs;

    /**
     * Builds the appearance page.
     *
     * @param context hosting context
     * @param tokens palette snapshot for the initial render
     * @param back action invoked when the user navigates back
     * @param preferences current backdrop settings, including asynchronous picker changes
     * @param listener host callbacks for the picker and the display preferences
     */
    public AppearanceSettingsPage(Context context, Tokens tokens, Runnable back,
                                  ThemePreferences preferences, Listener listener) {
        super(context, R.string.screen_appearance_title, tokens, back);
        this.listener = listener;
        this.preferences = preferences;
        Ui.padding(content, 0, 8, 0, 100);

        SettingsSection backdrop = section(R.string.screen_appearance_backdrop_section);
        backdropRow = new PreferenceRow(context, theme, PreferenceRow.Style.ACTION,
                Icons.IMAGE, R.string.screen_appearance_backdrop_title,
                R.string.screen_appearance_backdrop_desc);
        backdropRow.setOnClickListener(v -> listener.pickBackdrop());
        backdrop.row(backdropRow, true, 0);
        removeRow = new PreferenceRow(context, theme, PreferenceRow.Style.ACTION,
                Icons.TRASH_2, R.string.screen_appearance_backdrop_remove,
                R.string.screen_appearance_backdrop_remove_desc);
        removeRow.setOnClickListener(v -> listener.clearBackdrop());
        backdrop.row(removeRow, false, 0);

        SettingsSection display = section(R.string.screen_appearance_display_section);
        slider = new SeekBar(context);
        slider.setMax(MAX_TRANSPARENCY);
        input = buildInput();
        display.row(buildTransparencyRow(), true, 0);
        frostedRow = new PreferenceRow(context, theme, PreferenceRow.Style.SWITCH,
                Icons.SPARKLES, R.string.screen_appearance_frosted_title,
                R.string.screen_appearance_frosted_desc);
        frostedRow.onToggle(listener::onFrosted);
        display.row(frostedRow, false, 0);

        theme.bind(t -> refreshBackdropState());
        bindSlider();
        bindInput();
    }

    /** Imports and removals update the controls, but a live preview owns its pending value. */
    private void refreshBackdropState() {
        boolean present = !preferences.backdropPath().isEmpty();
        backdropRow.descriptionText(getContext().getString(present
                ? R.string.screen_appearance_backdrop_set
                : R.string.screen_appearance_backdrop_none));
        removeRow.setVisibility(present ? View.VISIBLE : View.GONE);
        frostedRow.checked(preferences.frosted());
        if (!dirty) syncTransparency(preferences.transparency());
    }

    /** Builds the numeric field that mirrors the slider. */
    private EditText buildInput() {
        Context context = getContext();
        EditText field = new EditText(context);
        field.setTextSize(Tokens.FONT_MD);
        field.setSingleLine(true);
        field.setGravity(Gravity.CENTER);
        field.setTypeface(Typeface.MONOSPACE);
        field.setSelectAllOnFocus(true);
        field.setFilters(new InputFilter[] {new InputFilter.LengthFilter(3)});
        field.setInputType(InputType.TYPE_CLASS_NUMBER);
        field.setImeOptions(EditorInfo.IME_ACTION_DONE);
        return field;
    }

    /** Builds the row holding the transparency title, the exact field and the slider. */
    private View buildTransparencyRow() {
        Context context = getContext();
        LinearLayout panel = new LinearLayout(context);
        panel.setOrientation(LinearLayout.VERTICAL);
        Ui.padding(panel, 16, 12, 16, 8);

        LinearLayout head = new LinearLayout(context);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = Ui.medium(context, context.getString(
                R.string.screen_appearance_transparency_title), Tokens.FONT_MD, 0);
        head.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        head.addView(input, new LinearLayout.LayoutParams(Ui.dp(context, 64), Ui.dp(context, 40)));
        TextView unit = Ui.medium(context, context.getString(
                R.string.screen_appearance_transparency_unit), Tokens.FONT_SM, 0);
        LinearLayout.LayoutParams unitParams = new LinearLayout.LayoutParams(-2, -2);
        unitParams.leftMargin = Ui.dp(context, 6);
        head.addView(unit, unitParams);
        panel.addView(head, new LinearLayout.LayoutParams(-1, -2));

        hint = Ui.text(context, context.getString(R.string.screen_appearance_transparency_desc),
                Tokens.FONT_XS, 0, Typeface.NORMAL);
        hint.setLineSpacing(Ui.dp(context, 2), 1f);
        LinearLayout.LayoutParams hintParams = new LinearLayout.LayoutParams(-1, -2);
        hintParams.topMargin = Ui.dp(context, 2);
        panel.addView(hint, hintParams);

        LinearLayout.LayoutParams sliderParams = new LinearLayout.LayoutParams(-1, -2);
        sliderParams.topMargin = Ui.dp(context, 8);
        panel.addView(slider, sliderParams);
        theme.bind(t -> {
            title.setTextColor(t.text);
            unit.setTextColor(t.textSecondary);
            hint.setTextColor(t.textSecondary);
            slider.setProgressTintList(ColorStateList.valueOf(t.accent));
            slider.setThumbTintList(ColorStateList.valueOf(t.accent));
            input.setTextColor(t.text);
            input.setBackground(Ui.roundedStroke(context, t.surfaceLight, 8, t.borderLight));
        });
        return panel;
    }

    /** Wires the slider: previews while dragging and commits when the finger lifts. */
    private void bindSlider() {
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
                if (!fromUser || syncing) return;
                apply(value);
            }

            @Override public void onStartTrackingTouch(SeekBar bar) {
                // Nothing to prepare: the preview starts on the first tick.
            }

            @Override public void onStopTrackingTouch(SeekBar bar) {
                commit();
            }
        });
    }

    /** Wires the numeric field: clamps on the fly and commits when editing finishes. */
    private void bindInput() {
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }

            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }

            @Override public void afterTextChanged(Editable s) {
                if (syncing) return;
                apply(parse(s.toString()));
            }
        });
        input.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_DONE) return false;
            commit();
            view.clearFocus();
            return true;
        });
        input.setOnFocusChangeListener((view, hasFocus) -> {
            if (!hasFocus) commit();
        });
    }

    /** Mirrors both user edits and stored values without feeding changes back to the listener. */
    private void syncTransparency(int value) {
        transparency = clamp(value);
        syncing = true;
        if (slider.getProgress() != transparency) slider.setProgress(transparency);
        String text = Integer.toString(transparency);
        if (!text.contentEquals(input.getText())) input.setText(text);
        syncing = false;
    }

    /** Applies one transparency value to the widgets and previews it. */
    private void apply(int value) {
        syncTransparency(value);
        dirty = true;
        // A palette repaint restyles the whole screen, so throttle the live preview: about a dozen
        // updates a second still feels continuous and keeps dragging cheap on long conversations.
        long now = android.os.SystemClock.uptimeMillis();
        if (now - lastPreviewMs < PREVIEW_INTERVAL_MS) return;
        lastPreviewMs = now;
        listener.onPreview(transparency);
    }

    /** Persists the pending value, if any, so dragging never floods the settings store. */
    private void commit() {
        if (!dirty) return;
        dirty = false;
        listener.onTransparency(transparency);
    }

    /** Persists a pending value before the page is discarded. */
    @Override public void dispose() {
        commit();
    }

    /** Parses a numeric string, treating garbage as zero. */
    private static int parse(String text) {
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException error) {
            return 0;
        }
    }

    /** Clamps a requested percentage into the supported range. */
    private static int clamp(int value) {
        return Math.max(0, Math.min(MAX_TRANSPARENCY, value));
    }
}
