package dev.stardive.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** One look at the screen. */
public final class Observation {
    public final byte[] jpeg;
    public final double width, height;
    public final List<ScreenElement> elements;
    public final String app;
    public final boolean keyboardVisible;

    public Observation(byte[] jpeg, double width, double height, List<ScreenElement> elements,
                       String app, boolean keyboardVisible) {
        this.jpeg = jpeg; this.width = width; this.height = height; this.elements = elements;
        this.app = app; this.keyboardVisible = keyboardVisible;
    }

    public ScreenElement element(int index) {
        for (ScreenElement e : elements) if (e.index == index) return e;
        return null;
    }

    /** Every listed element whose frame contains the point, smallest first. */
    List<ScreenElement> elementsAt(double x, double y) {
        List<ScreenElement> hits = new ArrayList<>();
        for (ScreenElement e : elements) if (e.contains(x, y)) hits.add(e);
        Collections.sort(hits, new Comparator<ScreenElement>() {
            @Override public int compare(ScreenElement a, ScreenElement b) {
                return Double.compare(a.width * a.height, b.width * b.height);
            }
        });
        return hits;
    }

    ScreenElement elementAt(double x, double y) {
        List<ScreenElement> hits = elementsAt(x, y);
        return hits.isEmpty() ? null : hits.get(0);
    }

    ScreenElement target(Action a) {
        if (a.type == Action.Type.TAP) return element(a.element);
        if (a.type == Action.Type.TAP_POINT) return elementAt(a.x, a.y);
        return null;
    }

    /** Where a tap touches the screen, or null. */
    public double[] point(Action a) {
        if (a.type == Action.Type.TAP_POINT) return new double[] {a.x, a.y};
        if (a.type == Action.Type.TAP) {
            ScreenElement e = element(a.element);
            if (e != null) return new double[] {e.centerX(), e.centerY()};
        }
        return null;
    }

    /** Whether a point is on the keypad on screen (a calculator or dial pad). */
    boolean isOnKeypad(double x, double y) {
        double left = Double.MAX_VALUE, top = Double.MAX_VALUE, right = -1, bottom = -1;
        for (ScreenElement k : elements) {
            if (!k.isKey()) continue;
            left = Math.min(left, k.x); top = Math.min(top, k.y);
            right = Math.max(right, k.x + k.width); bottom = Math.max(bottom, k.y + k.height);
        }
        if (right < 0 || x < left || x > right || y < top || y > bottom) return false;
        ScreenElement hit = elementAt(x, y);
        if (hit == null || hit.isKey()) return true;
        return !(hit.x >= left && hit.y >= top && hit.x + hit.width <= right && hit.y + hit.height <= bottom);
    }

    /** Why the action cannot be performed here, or null. */
    String problem(Action a) {
        if (a.type == Action.Type.TAP && element(a.element) == null) return "there is no element " + a.element + " on the screen";
        if (a.type == Action.Type.TAP_POINT && (a.x < 0 || a.y < 0 || a.x > width || a.y > height)) return "the point is off the screen";
        return null;
    }
}
