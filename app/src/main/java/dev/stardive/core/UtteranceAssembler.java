package dev.stardive.core;

import java.util.ArrayList;
import java.util.List;

/** Turns Soniox's token stream into partials and one utterance per endpoint. */
public final class UtteranceAssembler {
    public static final class Event {
        public final boolean finished;
        public final String text;
        Event(boolean finished, String text) { this.finished = finished; this.text = text; }
    }

    public static final class Token {
        final String text;
        final boolean isFinal;
        public Token(String text, boolean isFinal) { this.text = text; this.isFinal = isFinal; }
    }

    private static final long FALLBACK_MS = 2000;
    private String finalText = "", provisional = "", shown = "";
    private long lastChange = -1;
    private boolean discarding;

    private String text() { return (finalText + provisional).trim(); }

    public List<Event> consume(List<Token> tokens, long now) {
        List<Event> events = new ArrayList<>();
        String before = text();
        provisional = "";
        for (Token t : tokens) {
            boolean marker = t.text.equals("<end>") || t.text.equals("<fin>");
            if (discarding) {
                if (t.isFinal && t.text.equals("<fin>")) discarding = false;
            } else if (marker) {
                if (t.isFinal) {
                    Event e = end(finalText);
                    if (e != null) events.add(e);
                }
            } else if (t.isFinal) {
                finalText += t.text;
            } else {
                provisional += t.text;
            }
        }
        String current = text();
        if (!current.equals(before) || lastChange < 0) lastChange = now;
        if (!current.equals(shown)) {
            shown = current;
            events.add(new Event(false, current));
        }
        return events;
    }

    /** Ends a stalled utterance; the caller then asks Soniox to finalize. */
    public Event expire(long now) {
        if (lastChange < 0 || text().isEmpty() || now - lastChange < FALLBACK_MS) return null;
        discarding = true;
        return end(finalText + provisional);
    }

    /** The stream ended or restarted: whatever is pending is the last utterance. */
    public Event finish() {
        discarding = false;
        return end(finalText + provisional);
    }

    private Event end(String raw) {
        String utterance = raw.trim();
        finalText = "";
        provisional = "";
        shown = "";
        lastChange = -1;
        for (int i = 0; i < utterance.length(); i++)
            if (Character.isLetterOrDigit(utterance.charAt(i))) return new Event(true, utterance);
        return null;
    }
}
