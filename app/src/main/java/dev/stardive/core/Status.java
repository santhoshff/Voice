package dev.stardive.core;

/** What the floating status pill shows. */
public final class Status {
    public enum Phase { LISTENING, THINKING, ACTING, CONFIRMING, DONE, ERROR }

    public final Phase phase;
    public final String label, detail;
    /** Seconds left before a risky action, or 0. */
    public final int countdown;

    public Status(Phase phase, String label, String detail, int countdown) {
        this.phase = phase; this.label = label; this.detail = detail; this.countdown = countdown;
    }

    @Override public boolean equals(Object o) {
        if (!(o instanceof Status)) return false;
        Status s = (Status) o;
        return phase == s.phase && label.equals(s.label) && detail.equals(s.detail) && countdown == s.countdown;
    }
    @Override public int hashCode() { return label.hashCode() * 31 + detail.hashCode(); }
}
