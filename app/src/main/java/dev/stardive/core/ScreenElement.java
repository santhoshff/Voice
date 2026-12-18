package dev.stardive.core;

/** A control the user can see. Frames are in dp (the "points" the model is shown). */
public final class ScreenElement {
    public final int index;
    public final String kind, label, identifier;
    public final double x, y, width, height;

    public ScreenElement(int index, String kind, String label, String identifier,
                         double x, double y, double width, double height) {
        this.index = index; this.kind = kind; this.label = label; this.identifier = identifier;
        this.x = x; this.y = y; this.width = width; this.height = height;
    }

    public double centerX() { return x + width / 2; }
    public double centerY() { return y + height / 2; }
    boolean contains(double px, double py) { return px >= x && px <= x + width && py >= y && py <= y + height; }
    boolean isKey() { return kind.equals("Key"); }
    boolean isTextInput() { return kind.equals("TextField") || kind.equals("SecureTextField"); }
    boolean isToggle() { return kind.equals("Switch") || kind.equals("CheckBox"); }

    @Override public boolean equals(Object o) {
        if (!(o instanceof ScreenElement)) return false;
        ScreenElement e = (ScreenElement) o;
        return index == e.index && kind.equals(e.kind) && label.equals(e.label) && identifier.equals(e.identifier)
                && x == e.x && y == e.y && width == e.width && height == e.height;
    }
    @Override public int hashCode() { return index * 31 + label.hashCode(); }
}
