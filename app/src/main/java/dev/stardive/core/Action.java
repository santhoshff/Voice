package dev.stardive.core;

/** One step decided by a model. */
public final class Action {
    public enum Type { TAP, TAP_POINT, TYPE, ENTER, SWIPE, BACK, HOME, OPEN, WAIT, CONFIRM, SAY, DONE }

    public final Type type;
    public final int element;
    public final double x, y;
    /** Typed text, app name, swipe direction, confirm/say/done text. */
    public final String text;
    public final double seconds;

    private Action(Type type, int element, double x, double y, String text, double seconds) {
        this.type = type; this.element = element; this.x = x; this.y = y; this.text = text; this.seconds = seconds;
    }

    public static Action of(Type t) { return new Action(t, 0, 0, 0, "", 0); }
    public static Action text(Type t, String s) { return new Action(t, 0, 0, 0, s, 0); }
    public static Action tap(int element) { return new Action(Type.TAP, element, 0, 0, "", 0); }
    public static Action tapPoint(double x, double y) { return new Action(Type.TAP_POINT, 0, x, y, "", 0); }
    public static Action waitFor(double s) { return new Action(Type.WAIT, 0, 0, 0, "", s); }

    public boolean isTap() { return type == Type.TAP || type == Type.TAP_POINT; }

    @Override public boolean equals(Object o) {
        if (!(o instanceof Action)) return false;
        Action a = (Action) o;
        return type == a.type && element == a.element && x == a.x && y == a.y && text.equals(a.text) && seconds == a.seconds;
    }
    @Override public int hashCode() { return type.hashCode() * 31 + element + text.hashCode(); }
    @Override public String toString() { return ActionLine.format(this); }
}
