package cn.lineai.feature.settings;

import android.content.Context;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

import cn.lineai.ui.i18n.R;
import cn.lineai.ui.kit.IconButton;
import cn.lineai.ui.kit.Icons;
import cn.lineai.ui.kit.Ui;
import cn.lineai.ui.tokens.ThemeBinder;
import cn.lineai.ui.tokens.Tokens;

/**
 * Vertical, collapsible outline of a tutorial document.
 *
 * <p>The old chapter strip scrolled sideways and only listed level-two headings; this view renders
 * the Markdown heading tree instead: roots sit flush left and subheadings hang from a guide line so
 * the hierarchy is visible without a horizontal gesture. The tree body is capped at a share of the
 * screen and scrolls on its own, so a long table of contents never pushes the tutorial text away.</p>
 */
final class TutorialOutline extends LinearLayout {

    /** Notified when a chapter is chosen. */
    interface Listener {
        /**
         * Handles a chapter tap.
         *
         * @param title full heading text, as it appears in the rendered document
         */
        void onSectionSelected(String title);
    }

    private static final int ROOT_ROW_DP = 40;
    private static final int CHILD_ROW_DP = 34;
    private static final float BODY_HEIGHT_FRACTION = 0.42f;

    private final ThemeBinder theme;
    private final TextView title;
    private final TextView count;
    private final IconButton toggle;
    private final TextView expandAll;
    private final LinearLayout body;
    private final ScrollView bodyScroll;
    private final List<Boolean> open = new ArrayList<>();
    private List<TutorialSections.Node> roots = new ArrayList<>();
    private Listener listener;
    private boolean expanded = true;

    /**
     * Creates an empty outline; call {@link #setDocument} to populate it.
     *
     * @param context hosting context
     * @param theme binder forwarding palette swaps to this view
     */
    TutorialOutline(Context context, ThemeBinder theme) {
        super(context);
        this.theme = theme;
        setOrientation(VERTICAL);

        LinearLayout header = new LinearLayout(context);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setOrientation(HORIZONTAL);
        header.setClickable(true);
        header.setOnClickListener(v -> togglePanel());
        Ui.padding(header, 12, 0, 8, 0);
        toggle = new IconButton(context, Icons.CHEVRON_DOWN);
        toggle.setIconSizeDp(16, 16);
        toggle.setClickable(false);
        header.addView(toggle, new LayoutParams(Ui.dp(context, 16), Ui.dp(context, 16)));
        title = Ui.bold(context, "", Tokens.FONT_MD, 0);
        LayoutParams titleParams = new LayoutParams(LayoutParams.WRAP_CONTENT, -2);
        titleParams.leftMargin = Ui.dp(context, 8);
        header.addView(title, titleParams);
        count = Ui.text(context, "", Tokens.FONT_XS, 0, Typeface.NORMAL);
        LayoutParams countParams = new LayoutParams(0, -2, 1f);
        countParams.leftMargin = Ui.dp(context, 8);
        header.addView(count, countParams);
        expandAll = Ui.medium(context, "", Tokens.FONT_XS, 0);
        expandAll.setGravity(Gravity.CENTER_VERTICAL);
        expandAll.setClickable(true);
        expandAll.setPadding(Ui.dp(context, 10), Ui.dp(context, 8),
                Ui.dp(context, 10), Ui.dp(context, 8));
        expandAll.setOnClickListener(v -> toggleAll());
        header.addView(expandAll, new LayoutParams(-2, -2));
        addView(header, new LayoutParams(-1, Ui.dp(context, ROOT_ROW_DP)));

        body = new LinearLayout(context);
        body.setOrientation(VERTICAL);
        int cap = (int) (getResources().getDisplayMetrics().heightPixels * BODY_HEIGHT_FRACTION);
        bodyScroll = new CappedScrollView(context, cap);
        bodyScroll.setVerticalScrollBarEnabled(false);
        bodyScroll.setFillViewport(false);
        bodyScroll.addView(body, new ScrollView.LayoutParams(-1, -2));
        addView(bodyScroll, new LayoutParams(-1, -2));
        theme.bind(this::applyTokens);
    }

    /**
     * Replaces the outline content and resets the expansion state.
     *
     * @param roots top-level headings of the active document
     * @param listener receiver for chapter taps
     */
    void setDocument(List<TutorialSections.Node> roots, Listener listener) {
        this.roots = roots == null ? new ArrayList<>() : roots;
        this.listener = listener;
        open.clear();
        for (int i = 0; i < this.roots.size(); i++) open.add(i == 0);
        render();
    }

    /** Applies the palette to the panel chrome and every row. */
    private void applyTokens(Tokens tokens) {
        setBackground(Ui.roundedStroke(getContext(), tokens.surfaceElevated, 14, tokens.borderLight));
        title.setTextColor(tokens.text);
        count.setTextColor(tokens.textTertiary);
        expandAll.setTextColor(tokens.accent);
        toggle.setIconColor(tokens.textSecondary);
        render();
    }

    /** Rebuilds the header labels and the tree body from the current state. */
    private void render() {
        Tokens tokens = theme.current();
        title.setText(getContext().getString(R.string.screen_tutorial_toc));
        count.setText(getContext().getString(R.string.screen_tutorial_toc_count,
                TutorialSections.count(roots)));
        toggle.setIconType(expanded ? Icons.CHEVRON_DOWN : Icons.CHEVRON_RIGHT);
        expandAll.setText(getContext().getString(anyOpen()
                ? R.string.screen_tutorial_collapse_all : R.string.screen_tutorial_expand_all));
        expandAll.setVisibility(expanded ? VISIBLE : GONE);
        bodyScroll.setVisibility(expanded ? VISIBLE : GONE);
        body.removeAllViews();
        if (!expanded) return;
        for (int i = 0; i < roots.size(); i++) {
            body.addView(rootRow(i, tokens), new LayoutParams(-1, Ui.dp(getContext(), ROOT_ROW_DP)));
            if (!isOpen(i)) continue;
            for (TutorialSections.Node child : roots.get(i).children) {
                body.addView(childRow(child, tokens),
                        new LayoutParams(-1, Ui.dp(getContext(), CHILD_ROW_DP)));
            }
        }
    }

    /** True when at least one root is expanded. */
    private boolean anyOpen() {
        for (int i = 0; i < open.size(); i++) if (isOpen(i)) return true;
        return false;
    }

    /** Safely reads the expansion flag of one root. */
    private boolean isOpen(int index) {
        return index < open.size() && open.get(index);
    }

    /** Expands or collapses the whole panel. */
    private void togglePanel() {
        expanded = !expanded;
        render();
    }

    /** Expands every root, or collapses every root when at least one is open. */
    private void toggleAll() {
        boolean target = !anyOpen();
        for (int i = 0; i < open.size(); i++) open.set(i, target);
        render();
    }

    /** Builds one top-level row: a disclosure arrow that expands, and a title that jumps. */
    private View rootRow(int index, Tokens tokens) {
        Context context = getContext();
        TutorialSections.Node node = roots.get(index);
        boolean hasChildren = !node.children.isEmpty();
        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setOrientation(HORIZONTAL);
        row.setClickable(true);
        row.setOnClickListener(v -> pick(node.title()));
        Ui.padding(row, 4, 0, 12, 0);
        IconButton arrow = new IconButton(context,
                isOpen(index) ? Icons.CHEVRON_DOWN : Icons.CHEVRON_RIGHT);
        arrow.setIconColor(hasChildren ? tokens.textSecondary : tokens.borderLight);
        arrow.setIconSizeDp(14, 14);
        arrow.setClickable(hasChildren);
        if (hasChildren) {
            arrow.setOnClickListener(v -> {
                open.set(index, !isOpen(index));
                render();
            });
        }
        row.addView(arrow, new LayoutParams(Ui.dp(context, 34), Ui.dp(context, 34)));
        TextView label = Ui.medium(context, node.title(), Tokens.FONT_SM, tokens.text);
        label.setSingleLine(true);
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LayoutParams labelParams = new LayoutParams(0, -2, 1f);
        row.addView(label, labelParams);
        return row;
    }

    /** Builds one nested row hanging from the vertical guide line. */
    private View childRow(TutorialSections.Node node, Tokens tokens) {
        Context context = getContext();
        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setOrientation(HORIZONTAL);
        row.setClickable(true);
        row.setOnClickListener(v -> pick(node.title()));
        View guide = new View(context);
        guide.setBackgroundColor(tokens.borderLight);
        row.addView(guide, new LayoutParams(Ui.dp(context, 1), -1));
        View bullet = new View(context);
        bullet.setBackground(Ui.rounded(context, tokens.textTertiary, 6));
        LayoutParams bulletParams = new LayoutParams(Ui.dp(context, 4), Ui.dp(context, 4));
        bulletParams.leftMargin = Ui.dp(context, 18);
        row.addView(bullet, bulletParams);
        TextView label = Ui.text(context, node.title(), Tokens.FONT_XS,
                tokens.textSecondary, Typeface.NORMAL);
        label.setSingleLine(true);
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LayoutParams labelParams = new LayoutParams(0, -2, 1f);
        labelParams.leftMargin = Ui.dp(context, 8);
        labelParams.rightMargin = Ui.dp(context, 12);
        row.addView(label, labelParams);
        return row;
    }

    /** Reports the chosen chapter to the page. */
    private void pick(String sectionTitle) {
        if (listener != null) listener.onSectionSelected(sectionTitle);
    }

    /** Scroll view that clamps its own height so a long outline cannot fill the page. */
    private static final class CappedScrollView extends ScrollView {
        private final int maxHeight;

        /** Creates the capped scroll container. */
        CappedScrollView(Context context, int maxHeight) {
            super(context);
            this.maxHeight = maxHeight;
        }

        /** Measures the body at most {@code maxHeight} tall. */
        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(maxHeight, MeasureSpec.AT_MOST));
        }
    }
}
