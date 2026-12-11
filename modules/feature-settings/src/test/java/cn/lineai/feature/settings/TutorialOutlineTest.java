package cn.lineai.feature.settings;

import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.List;

import cn.lineai.core.model.ThemePalette;
import cn.lineai.ui.tokens.ThemeBinder;
import cn.lineai.ui.tokens.Tokens;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class TutorialOutlineTest {

    private static final String MARKDOWN = "## 1. Start\n### First run\n### Permissions\n## 2. Models\n";

    private ActivityController<Activity> controller;
    private Activity activity;

    @Before
    public void setUp() {
        controller = Robolectric.buildActivity(Activity.class).setup();
        activity = controller.get();
    }

    @After
    public void tearDown() {
        controller.pause().stop().destroy();
    }

    @Test
    public void rendersRootsAndTheChildrenOfTheFirstChapter() {
        TutorialOutline outline = newOutline();
        assertEquals("1. Start", firstRowText(outline, 0));
        assertEquals("First run", firstRowText(outline, 1));
        assertEquals("Permissions", firstRowText(outline, 2));
        assertEquals("2. Models", firstRowText(outline, 3));
    }

    @Test
    public void tappingAChildReportsTheFullHeadingTitle() {
        TutorialOutline outline = newOutline();
        List<String> picked = new ArrayList<>();
        outline.setDocument(TutorialSections.tree(MARKDOWN), picked::add);
        activity.setContentView(outline);
        layout(outline);

        findClickable(outline, "First run").performClick();

        assertEquals(1, picked.size());
        assertEquals("First run", picked.get(0));
    }

    @Test
    public void tappingARootWithoutChildrenReportsItsHeading() {
        TutorialOutline outline = newOutline();
        List<String> picked = new ArrayList<>();
        outline.setDocument(TutorialSections.tree(MARKDOWN), picked::add);
        activity.setContentView(outline);
        layout(outline);

        findClickable(outline, "2. Models").performClick();

        assertEquals("2. Models", picked.get(0));
    }

    private TutorialOutline newOutline() {
        TutorialOutline outline = new TutorialOutline(activity,
                new ThemeBinder(Tokens.of(ThemePalette.dark())));
        outline.setDocument(TutorialSections.tree(MARKDOWN), title -> { });
        activity.setContentView(outline);
        layout(outline);
        return outline;
    }

    private void layout(View root) {
        root.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(2400, View.MeasureSpec.AT_MOST));
        root.layout(0, 0, 1080, root.getMeasuredHeight());
    }

    /** Texts of the tree rows in render order, skipping the panel header. */
    private static String firstRowText(TutorialOutline outline, int index) {
        List<TextView> rows = new ArrayList<>();
        collectRows(body(outline), rows);
        return rows.get(index).getText().toString();
    }

    /** Returns the scrollable body that holds the tree rows. */
    private static View body(TutorialOutline outline) {
        for (int i = 0; i < outline.getChildCount(); i++) {
            View child = outline.getChildAt(i);
            if (child instanceof android.widget.ScrollView) {
                return ((ViewGroup) child).getChildAt(0);
            }
        }
        throw new AssertionError("outline has no body");
    }

    /** Finds the clickable row whose label matches, so the tap lands on the row, not the glyph. */
    private static View findClickable(View root, String text) {
        View found = search(root, text);
        if (found == null) throw new AssertionError("no clickable row labelled " + text);
        return found;
    }

    /** Depth-first search for a clickable view whose label text matches exactly. */
    private static View search(View root, String text) {
        if (!(root instanceof ViewGroup)) return null;
        if (root.isClickable() && text.equals(label(root))) return root;
        ViewGroup group = (ViewGroup) root;
        for (int i = 0; i < group.getChildCount(); i++) {
            View found = search(group.getChildAt(i), text);
            if (found != null) return found;
        }
        return null;
    }

    /** Concatenated text of a row's label children. */
    private static String label(View row) {
        List<TextView> texts = new ArrayList<>();
        collectText(row, texts);
        StringBuilder out = new StringBuilder();
        for (TextView view : texts) out.append(view.getText());
        return out.toString();
    }

    private static void collectRows(View root, List<TextView> out) {
        ViewGroup group = (ViewGroup) root;
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child instanceof ViewGroup && child.isClickable()) {
                List<TextView> texts = new ArrayList<>();
                collectText(child, texts);
                if (!texts.isEmpty()) {
                    out.add(texts.get(0));
                    continue;
                }
            }
            if (child instanceof ViewGroup) collectRows(child, out);
        }
    }

    private static void collectText(View root, List<TextView> out) {
        if (root instanceof TextView) {
            out.add((TextView) root);
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                collectText(group.getChildAt(i), out);
            }
        }
    }

    @Test
    public void zeroChildrenRootsAreStillRendered() {
        TutorialOutline outline = newOutline();
        assertTrue(firstRowText(outline, 3).length() > 0);
    }
}
