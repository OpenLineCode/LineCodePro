package cn.lineai.feature.settings;

import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class TutorialSectionsTest {

    @Test public void skipsHeadingsInsideFencesAndKeepsOrder() {
        String markdown = "# Intro\n## 1. Start\n```\n## not a section\n```\n## 2. 设置详解：模型管理\n";
        List<String> sections = TutorialSections.parse(markdown);
        assertEquals(2, sections.size());
        assertEquals("1. Start", sections.get(0));
        assertEquals("2. 设置详解：模型管理", sections.get(1));
    }

    @Test public void shortTitleDropsNumberAndPrefix() {
        assertEquals("模型管理", TutorialSections.shortTitle("2. 设置详解：模型管理"));
        assertEquals("Start", TutorialSections.shortTitle("1. Start"));
        assertEquals("Plain", TutorialSections.shortTitle("Plain"));
    }

    @Test public void emptyMarkdownYieldsNoSections() {
        assertTrue(TutorialSections.parse(null).isEmpty());
        assertTrue(TutorialSections.parse("").isEmpty());
    }

    @Test public void treeNestsLevelThreeHeadingsUnderTheirParent() {
        String markdown = "# Title\n## 0. Base\n### What is it\n### What is a key\n"
                + "## 1. Setup\n### First run\n";
        List<TutorialSections.Node> roots = TutorialSections.tree(markdown);
        assertEquals(2, roots.size());
        assertEquals("0. Base", roots.get(0).title());
        assertEquals(2, roots.get(0).children.size());
        assertEquals("What is it", roots.get(0).children.get(0).title());
        assertEquals("What is a key", roots.get(0).children.get(1).title());
        assertEquals("1. Setup", roots.get(1).title());
        assertEquals(1, roots.get(1).children.size());
        assertEquals(5, TutorialSections.count(roots));
    }

    @Test public void treeIgnoresFencedHeadings() {
        String markdown = "## A\n```\n### hidden\n## hidden too\n```\n### B\n";
        List<TutorialSections.Node> roots = TutorialSections.tree(markdown);
        assertEquals(1, roots.size());
        assertEquals(1, roots.get(0).children.size());
        assertEquals("B", roots.get(0).children.get(0).title());
    }

    @Test public void orphanSubheadingBecomesItsOwnRoot() {
        List<TutorialSections.Node> roots = TutorialSections.tree("### Lonely\n");
        assertEquals(1, roots.size());
        assertEquals("Lonely", roots.get(0).title());
        assertTrue(roots.get(0).children.isEmpty());
    }
}
