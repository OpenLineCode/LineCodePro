package cn.lineai.feature.settings;

import java.util.ArrayList;
import java.util.List;

/**
 * Extracts the heading outline of a tutorial document for its table of contents.
 *
 * <p>Headings inside fenced code blocks are ignored so code samples cannot leak into the
 * navigation tree. Level-two headings become the tree roots and deeper headings hang beneath
 * the preceding root, which mirrors the outline of the Markdown source.</p>
 */
final class TutorialSections {

    /** One heading in document order. */
    static final class Heading {
        /** Markdown level, clamped to [{@code 2}, {@code 3}]. */
        final int level;
        /** Heading text without the leading markers. */
        final String title;

        /**
         * Creates a heading descriptor.
         *
         * @param level markdown heading level
         * @param title heading text
         */
        Heading(int level, String title) {
            this.level = level;
            this.title = title;
        }
    }

    /** One heading together with its nested subheadings. */
    static final class Node {
        /** Heading carried by this node. */
        final Heading heading;
        /** Nested subheadings, in document order. */
        final List<Node> children = new ArrayList<>();

        /**
         * Creates a node for the given heading.
         *
         * @param heading heading shown for this node
         */
        Node(Heading heading) {
            this.heading = heading;
        }

        /** Returns the heading title. */
        String title() {
            return heading.title;
        }
    }

    /** Utility class; not instantiable. */
    private TutorialSections() {
    }

    /**
     * Extracts level-two headings in document order.
     *
     * @param markdown tutorial document text; may be null
     * @return list of heading titles; empty for null or heading-free input
     */
    static List<String> parse(String markdown) {
        List<String> sections = new ArrayList<>();
        for (Heading heading : headings(markdown)) {
            if (heading.level == 2) sections.add(heading.title);
        }
        return sections;
    }

    /**
     * Builds the nested outline of a tutorial document.
     *
     * @param markdown tutorial document text; may be null
     * @return root nodes in document order; empty for null or heading-free input
     */
    static List<Node> tree(String markdown) {
        List<Node> roots = new ArrayList<>();
        Node current = null;
        for (Heading heading : headings(markdown)) {
            Node node = new Node(heading);
            if (heading.level <= 2 || current == null) {
                roots.add(node);
                if (heading.level <= 2) current = node;
            } else {
                current.children.add(node);
            }
        }
        return roots;
    }

    /**
     * Collects every heading outside fenced code blocks.
     *
     * @param markdown tutorial document text; may be null
     * @return headings ordered as they appear in the document
     */
    static List<Heading> headings(String markdown) {
        List<Heading> result = new ArrayList<>();
        if (markdown == null) return result;
        boolean inCode = false;
        for (String line : markdown.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.startsWith("```")) {
                inCode = !inCode;
                continue;
            }
            if (inCode) continue;
            int hashes = 0;
            while (hashes < trimmed.length() && trimmed.charAt(hashes) == '#') hashes++;
            if (hashes < 2 || hashes >= trimmed.length() || trimmed.charAt(hashes) != ' ') continue;
            String title = trimmed.substring(hashes).trim();
            if (title.isEmpty()) continue;
            result.add(new Heading(Math.min(hashes, 3), title));
        }
        return result;
    }

    /**
     * Shortens a chapter title for compact display by dropping the numbering prefix and any
     * full-width-colon lead-in.
     *
     * @param title full section title
     * @return shortened display title
     */
    static String shortTitle(String title) {
        int dot = title.indexOf('.');
        String rest = dot >= 0 ? title.substring(dot + 1).trim() : title;
        int colon = rest.indexOf('：');
        return colon >= 0 ? rest.substring(colon + 1).trim() : rest;
    }

    /** Returns the number of headings carried by every root of the given outline. */
    static int count(List<Node> roots) {
        int total = 0;
        for (Node root : roots) total += 1 + root.children.size();
        return total;
    }
}
