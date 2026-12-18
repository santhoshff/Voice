package dev.stardive.core;

import java.util.ArrayList;
import java.util.List;

/** Chooses which nodes of the screen tree the model is shown, and numbers them in tree order. */
public final class ElementList {
    /** A node of the platform's accessibility tree, already in dp. */
    public static final class Node {
        public String kind = "Other", label = "", identifier = "";
        public double x, y, width, height;
        public boolean visible = true;
        public final List<Node> children = new ArrayList<>();
    }

    private static final class Entry {
        String kind, label, identifier;
        double x, y, w, h;
    }

    public static List<ScreenElement> from(List<Node> roots, double screenWidth, double screenHeight) {
        List<Entry> listed = new ArrayList<>();
        for (Node root : roots) walk(root, null, listed, screenWidth, screenHeight);
        markKeys(listed);
        List<ScreenElement> result = new ArrayList<>();
        for (Entry e : listed)
            result.add(new ScreenElement(result.size() + 1, e.kind, e.label, e.identifier, e.x, e.y, e.w, e.h));
        return result;
    }

    private static void walk(Node node, String enclosingLabel, List<Entry> listed, double sw, double sh) {
        String inherited = enclosingLabel;
        double left = Math.max(0, node.x), top = Math.max(0, node.y);
        double right = Math.min(sw, node.x + node.width), bottom = Math.min(sh, node.y + node.height);
        if (node.visible && !node.kind.equals("Other") && right - left >= 4 && bottom - top >= 4) {
            String label = oneLine(node.label);
            // Android often puts a row's text in children of an unlabelled clickable container.
            if (label.isEmpty() && node.kind.equals("Cell")) label = gather(node);
            boolean redundant = enclosingLabel != null
                    && (node.kind.equals("Image") || (node.kind.equals("StaticText") && says(label, enclosingLabel)));
            boolean duplicate = false;
            for (Entry e : listed)
                if (e.label.equals(label) && e.x == left && e.y == top && e.w == right - left && e.h == bottom - top) duplicate = true;
            if (!redundant && !duplicate && (!label.isEmpty() || !node.identifier.isEmpty())) {
                Entry e = new Entry();
                e.kind = node.kind; e.label = label; e.identifier = node.identifier;
                e.x = left; e.y = top; e.w = right - left; e.h = bottom - top;
                listed.add(e);
                inherited = label;
            }
        }
        for (Node child : node.children) walk(child, inherited, listed, sw, sh);
    }

    private static String gather(Node node) {
        List<String> parts = new ArrayList<>();
        collect(node, parts);
        String text = String.join(", ", parts);
        return text.length() > 120 ? text.substring(0, 120) : text;
    }

    private static void collect(Node node, List<String> parts) {
        for (Node c : node.children) {
            boolean text = c.kind.equals("StaticText") || c.kind.equals("Image") || c.kind.equals("Other");
            if (!text || !c.visible) continue;
            String l = oneLine(c.label);
            if (!l.isEmpty() && !parts.contains(l)) parts.add(l);
            collect(c, parts);
        }
    }

    /** Single-character buttons in number are a keypad: its taps can be sent together. */
    private static void markKeys(List<Entry> listed) {
        List<Entry> keys = new ArrayList<>();
        int digits = 0;
        for (Entry e : listed) {
            if (!e.kind.equals("Button") || e.label.length() != 1) continue;
            keys.add(e);
            if (Character.isDigit(e.label.charAt(0))) digits++;
        }
        if (digits >= 8) for (Entry e : keys) e.kind = "Key";
    }

    private static boolean says(String text, String label) {
        return !text.isEmpty() && (text.equals(label) || label.startsWith(text + ", ") || label.endsWith(", " + text)
                || label.contains(", " + text + ", "));
    }

    private static String oneLine(String s) { return s.replaceAll("\\s*[\\r\\n]+\\s*", " ").trim(); }
}
