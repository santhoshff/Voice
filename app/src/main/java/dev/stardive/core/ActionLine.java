package dev.stardive.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads and writes actions in the line format. Port of ActionLine.swift and ActionLineParser.swift. */
public final class ActionLine {
    private static final Pattern BULLET = Pattern.compile(
            "^(?:[-*•‣◦·–—>]+|(?:step\\s*)?\\(?\\d{1,3}\\s*[.):]\\)?)\\s*", Pattern.CASE_INSENSITIVE);
    private static final Pattern ELEMENT = Pattern.compile("^[#\\[<]?\\s*(\\d+)\\s*[\\]>]?(.*)$");
    private static final Pattern POINT = Pattern.compile(
            "^\\[?\\s*(?:x\\s*[:=]\\s*)?(-?\\d+(?:\\.\\d+)?)\\s*(?:,\\s*|\\s+)(?:y\\s*[:=]\\s*)?(-?\\d+(?:\\.\\d+)?)\\s*[\\])]?(.*)$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern SECONDS = Pattern.compile(
            "^(\\d+(?:\\.\\d+)?)\\s*(?:seconds|second|secs|sec|s)?(.*)$", Pattern.CASE_INSENSITIVE);
    private static final String DOUBLE_QUOTES = "\"\u201C\u201D\u201E";
    private static final String SINGLE_QUOTES = "'\u2018\u2019";
    private static final List<String> KEYWORDS = Arrays.asList(
            "tap", "type", "enter", "swipe", "back", "home", "open", "wait", "confirm", "say", "done");

    public static Action parse(String line) {
        String text = stripDecorations(line);
        int n = 0;
        while (n < text.length() && (isAsciiLetter(text.charAt(n)) || text.charAt(n) == '_' || text.charAt(n) == '-')) n++;
        if (n == 0) return null;
        String keyword = text.substring(0, n).toLowerCase(Locale.ROOT);
        String rest = text.substring(n);
        if (!rest.isEmpty() && (Character.isLetterOrDigit(rest.charAt(0)) || rest.charAt(0) == '_')) return null;
        String arg = rest.trim();
        if (arg.startsWith(":")) arg = arg.substring(1).trim();
        if (arg.startsWith("(") && arg.lastIndexOf(')') > 0) arg = arg.substring(1, arg.lastIndexOf(')')).trim();

        switch (keyword) {
            case "tap": {
                Action p = point(arg);
                if (p != null) return p;
                Matcher m = ELEMENT.matcher(arg);
                if (!m.matches() || !isNote(m.group(2)) || m.group(1).length() > 6) return null;
                int e = Integer.parseInt(m.group(1));
                return e >= 1 ? Action.tap(e) : null;
            }
            case "tap_xy": case "tap-xy": case "tapxy": return point(arg);
            case "type": {
                String q = quoted(arg);
                return q == null ? null : Action.text(Action.Type.TYPE, q);
            }
            case "enter": return isNote(arg) ? Action.of(Action.Type.ENTER) : null;
            case "back": return isNote(arg) ? Action.of(Action.Type.BACK) : null;
            case "home": return isNote(arg) ? Action.of(Action.Type.HOME) : null;
            case "swipe": return swipe(arg);
            case "open": case "say": {
                String t = textArgument(arg);
                if (t == null || t.isEmpty()) return null;
                return Action.text(keyword.equals("open") ? Action.Type.OPEN : Action.Type.SAY, t);
            }
            case "confirm": case "done": {
                String t = textArgument(arg);
                if (t == null) return null;
                return Action.text(keyword.equals("done") ? Action.Type.DONE : Action.Type.CONFIRM, t);
            }
            case "wait": {
                if (isNote(arg)) return Action.waitFor(1);
                Matcher m = SECONDS.matcher(arg);
                return m.matches() && isNote(m.group(2)) ? Action.waitFor(Double.parseDouble(m.group(1))) : null;
            }
            default: return null;
        }
    }

    public static String format(Action a) {
        switch (a.type) {
            case TAP: return "tap " + a.element;
            case TAP_POINT: return "tap_xy " + number(a.x) + " " + number(a.y);
            case TYPE: return "type " + quote(a.text);
            case SWIPE: return "swipe " + a.text;
            case OPEN: return "open " + quote(a.text);
            case WAIT: return "wait " + number(a.seconds);
            case CONFIRM: return "confirm " + quote(a.text);
            case SAY: return "say " + quote(a.text);
            case DONE: return a.text.isEmpty() ? "done" : "done " + quote(a.text);
            default: return a.type.name().toLowerCase(Locale.ROOT);
        }
    }

    /** The actions on one line, including several run together or separated by "," or ";". */
    static List<Action> actionsOnLine(String line) {
        Action whole = parse(line);
        List<Action> result = new ArrayList<>();
        if (whole != null && carriesText(whole)) { result.add(whole); return result; }
        List<String> pieces = split(line);
        if (pieces.size() > 1) {
            for (String p : pieces) {
                Action a = parse(p);
                if (a != null) result.add(a);
            }
            if (result.size() == pieces.size()) return result;
            result.clear();
        }
        if (whole != null) result.add(whole);
        return result;
    }

    private static boolean carriesText(Action a) {
        switch (a.type) {
            case TYPE: case SAY: case OPEN: case CONFIRM: case DONE: return true;
            default: return false;
        }
    }

    private static List<String> split(String line) {
        List<String> pieces = new ArrayList<>();
        int start = 0, i = 0;
        while (i < line.length()) {
            char c = line.charAt(i);
            int next = i + 1;
            if (c == ',' || c == ';') {
                while (next < line.length() && Character.isWhitespace(line.charAt(next))) next++;
            } else if (!Character.isDigit(c)) {
                i = next;
                continue;
            }
            int end = next;
            while (end < line.length() && Character.isLetter(line.charAt(end))) end++;
            if (next < line.length() && KEYWORDS.contains(line.substring(next, end).toLowerCase(Locale.ROOT))) {
                pieces.add(line.substring(start, next));
                start = next;
            }
            i = next;
        }
        pieces.add(line.substring(start));
        return pieces;
    }

    private static Action point(String arg) {
        Matcher m = POINT.matcher(arg);
        if (!m.matches() || !isNote(m.group(3))) return null;
        return Action.tapPoint(Double.parseDouble(m.group(1)), Double.parseDouble(m.group(2)));
    }

    private static Action swipe(String arg) {
        int i = 0;
        while (i < arg.length() && isQuote(arg.charAt(i))) i++;
        int end = i;
        while (end < arg.length() && Character.isLetter(arg.charAt(end))) end++;
        String word = arg.substring(i, end).toLowerCase(Locale.ROOT);
        while (end < arg.length() && isQuote(arg.charAt(end))) end++;
        if (!Arrays.asList("up", "down", "left", "right").contains(word) || !isNote(arg.substring(end))) return null;
        return Action.text(Action.Type.SWIPE, word);
    }

    private static String textArgument(String arg) {
        if (!arg.isEmpty() && isQuote(arg.charAt(0))) return quoted(arg);
        int end = arg.length();
        while (end > 0 && (Character.isWhitespace(arg.charAt(end - 1)) || ".,;:!".indexOf(arg.charAt(end - 1)) >= 0)) end--;
        return arg.substring(0, end);
    }

    private static String quoted(String arg) {
        if (arg.isEmpty() || !isQuote(arg.charAt(0))) return null;
        String closers = DOUBLE_QUOTES.indexOf(arg.charAt(0)) >= 0 ? DOUBLE_QUOTES : SINGLE_QUOTES;
        String body = arg.substring(1);
        int end = body.length();
        boolean escaped = false;
        for (int i = 0; i < body.length(); i++) {
            if (escaped) { escaped = false; continue; }
            if (body.charAt(i) == '\\') escaped = true;
            else if (closers.indexOf(body.charAt(i)) >= 0) end = i;
        }
        body = body.substring(0, end);
        StringBuilder out = new StringBuilder();
        escaped = false;
        for (char c : body.toCharArray()) {
            if (!escaped) {
                if (c == '\\') escaped = true; else out.append(c);
                continue;
            }
            escaped = false;
            if (c == 'n') out.append('\n');
            else if (c == '\\' || isQuote(c)) out.append(c);
            else out.append('\\').append(c);
        }
        if (escaped) out.append('\\');
        return out.toString();
    }

    private static String stripDecorations(String line) {
        String text = line.trim();
        while (true) {
            int before = text.length();
            Matcher m = BULLET.matcher(text);
            if (m.find()) text = text.substring(m.end());
            int s = 0, e = text.length();
            while (s < e && isDecoration(text.charAt(s))) s++;
            while (e > s && isDecoration(text.charAt(e - 1))) e--;
            text = text.substring(s, e);
            if (text.length() == before) return text;
        }
    }

    private static boolean isDecoration(char c) { return c == '`' || c == '*' || Character.isWhitespace(c); }
    private static boolean isAsciiLetter(char c) { return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z'); }
    private static boolean isQuote(char c) { return DOUBLE_QUOTES.indexOf(c) >= 0 || SINGLE_QUOTES.indexOf(c) >= 0; }

    private static boolean isNote(String rest) {
        String t = rest.trim();
        return t.isEmpty() || !Character.isLetterOrDigit(t.charAt(0));
    }

    static String number(double v) {
        return v == Math.rint(v) && Math.abs(v) < 1e15 ? String.valueOf((long) v) : String.valueOf(v);
    }

    private static String quote(String s) {
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\"";
    }

    /** Turns streamed text into actions as each line completes. */
    public static final class Stream {
        private final StringBuilder pending = new StringBuilder();

        public List<Action> feed(String delta) {
            pending.append(delta);
            List<Action> actions = new ArrayList<>();
            int i = 0;
            while (i < pending.length()) {
                char c = pending.charAt(i);
                if (c == '\n' || c == '\r') {
                    actions.addAll(actionsOnLine(pending.substring(0, i)));
                    pending.delete(0, i + 1);
                    i = 0;
                } else i++;
            }
            return actions;
        }

        public List<Action> finish() {
            List<Action> actions = actionsOnLine(pending.toString());
            pending.setLength(0);
            return actions;
        }
    }
}
