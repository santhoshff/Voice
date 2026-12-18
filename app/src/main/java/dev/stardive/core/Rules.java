package dev.stardive.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** The deterministic rules: local commands, transcript comparison, the risk gate and screen trust. */
public final class Rules {
    private Rules() {}

    // ---- Local commands (never reach the model) ----

    public enum Command { STOP, HOME, BACK, SCROLL_DOWN, SCROLL_UP }

    private static final Set<String> FILLER = new HashSet<>(Arrays.asList("please", "ok", "okay", "now", "just", "um", "uh"));

    public static Command command(String utterance) {
        List<String> words = new ArrayList<>();
        for (String w : transcriptWords(utterance))
            if (!FILLER.contains(w) && (words.isEmpty() || !words.get(words.size() - 1).equals(w))) words.add(w);
        switch (String.join(" ", words)) {
            case "stop": case "stop it": case "cancel": case "cancel it": case "cancel that":
            case "never mind": case "nevermind": return Command.STOP;
            case "home": case "go home": return Command.HOME;
            case "back": case "go back": return Command.BACK; // Android has a universal back; iOS does not.
            case "scroll down": return Command.SCROLL_DOWN;
            case "scroll up": return Command.SCROLL_UP;
            default: return null;
        }
    }

    // ---- Transcripts ----

    static List<String> transcriptWords(String text) {
        List<String> words = new ArrayList<>();
        for (String w : text.toLowerCase(Locale.ROOT).replace("'", "").replace("\u2019", "").split("[^\\p{L}\\p{M}\\p{N}]+"))
            if (!w.isEmpty()) words.add(w);
        return words;
    }

    static boolean sameWords(String a, String b) { return transcriptWords(a).equals(transcriptWords(b)); }

    /** Whether {@code later} says everything {@code earlier} did; its last word may have been cut off. */
    static boolean extendsTranscript(String later, String earlier) {
        List<String> e = transcriptWords(earlier), l = transcriptWords(later);
        if (e.isEmpty()) return true;
        int last = e.size() - 1;
        return l.size() >= e.size() && l.get(last).startsWith(e.get(last)) && l.subList(0, last).equals(e.subList(0, last));
    }

    static boolean endsInside(String transcript, String name) {
        List<String> t = transcriptWords(transcript);
        if (t.isEmpty()) return false;
        String last = t.get(t.size() - 1);
        for (String w : transcriptWords(name)) if (w.startsWith(last) || last.startsWith(w)) return true;
        return false;
    }

    // ---- Risk gate ----

    private static final int LONGEST_CONTROL_NAME = 6;
    private static final String[] COMMITTING = {"send", "resend", "post", "repost", "reply", "tweet", "retweet", "publish",
            "submit", "pay", "buy", "purchase", "subscribe", "donate", "checkout", "transfer", "confirm",
            "place order", "order now", "complete order"};
    private static final String[] DELETING = {"delete", "remove", "erase", "trash", "uninstall"};
    private static final String[] MESSAGING = {"message", "imessage", "reply", "comment", "chat", "send", "post", "tweet"};

    /** What is about to happen when the action needs a countdown; otherwise null. */
    public static String risk(Action action, Observation seen) {
        if (action.isTap()) {
            ScreenElement target = seen.target(action);
            double[] p = seen.point(action);
            if (target == null || p == null || neverRisky(target)) return null;
            for (ScreenElement e : seen.elementsAt(p[0], p[1]))
                if (!neverRisky(e) && (names(e, COMMITTING) || names(e, DELETING)))
                    return "Tap " + (e.label.isEmpty() ? e.identifier : e.label);
            return null;
        }
        if (action.type == Action.Type.ENTER) {
            for (ScreenElement e : seen.elements)
                if (!e.isToggle() && names(e, e.isTextInput() ? MESSAGING : COMMITTING)) return "Send with the Return key";
        }
        return null;
    }

    private static boolean neverRisky(ScreenElement e) { return e.isKey() || e.isTextInput() || e.isToggle(); }

    private static boolean names(ScreenElement e, String[] vocabulary) {
        List<String> label = words(e.label);
        boolean labelIsName = label.size() <= LONGEST_CONTROL_NAME || e.isTextInput();
        return (labelIsName && mentions(label, vocabulary)) || mentions(words(e.identifier), vocabulary);
    }

    private static boolean mentions(List<String> words, String[] phrases) {
        String joined = " " + String.join(" ", words) + " ";
        for (String p : phrases) if (joined.contains(" " + p + " ")) return true;
        return false;
    }

    /** Lower-case words, split at punctuation, spaces and camel-case humps. */
    static List<String> words(String text) {
        List<String> words = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean wasLower = false;
        for (char c : text.toCharArray()) {
            boolean word = Character.isLetterOrDigit(c);
            if (current.length() > 0 && (!word || (Character.isUpperCase(c) && wasLower))) {
                words.add(current.toString());
                current.setLength(0);
            }
            if (word) current.append(Character.toLowerCase(c));
            wasLower = Character.isLowerCase(c);
        }
        if (current.length() > 0) words.add(current.toString());
        return words;
    }

    // ---- Screen trust: how much of what the model saw still holds during a batch ----

    enum Trust {
        AS_OBSERVED, FOCUS_ONLY, UNKNOWN;

        boolean permits(Action a) {
            return this == AS_OBSERVED
                    || (this == FOCUS_ONLY && (a.type == Action.Type.TYPE || a.type == Action.Type.ENTER));
        }

        Trust after(Action a, Observation seen) {
            switch (a.type) {
                case WAIT: case CONFIRM: case SAY: case DONE: return this;
                case TYPE: return FOCUS_ONLY;
                case TAP: {
                    ScreenElement e = seen.element(a.element);
                    if (e == null) return UNKNOWN;
                    if (e.isKey()) return this;
                    return e.isTextInput() ? FOCUS_ONLY : UNKNOWN;
                }
                case TAP_POINT: {
                    if (seen.isOnKeypad(a.x, a.y)) return this;
                    ScreenElement e = seen.elementAt(a.x, a.y);
                    return e != null && e.isTextInput() ? FOCUS_ONLY : UNKNOWN;
                }
                default: return UNKNOWN;
            }
        }
    }
}
