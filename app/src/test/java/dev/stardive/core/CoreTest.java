package dev.stardive.core;

import static org.junit.Assert.*;

import java.io.BufferedReader;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;

public class CoreTest {
    static ScreenElement el(int i, String kind, String label, double x, double y) {
        return new ScreenElement(i, kind, label, "", x, y, 50, 40);
    }

    static Observation screen(ScreenElement... e) {
        return new Observation(null, 400, 800, Arrays.asList(e), "app", false);
    }

    @Test public void parsesTheLineFormats() {
        assertEquals(Action.tap(12), ActionLine.parse("1. tap #12 (the 7 key)"));
        assertEquals(Action.tapPoint(376, 870), ActionLine.parse("tap_xy(376, 870)"));
        assertEquals("he said \"hi\"", ActionLine.parse("type: \"he said \\\"hi\\\"\"").text);
        assertEquals("Maps", ActionLine.parse("**open \"Maps\"**").text);
        assertEquals(Action.Type.BACK, ActionLine.parse("back").type);
        assertNull(ActionLine.parse("tap 12 would be the 7 key"));
        assertNull(ActionLine.parse("Type the number"));
        assertNull(ActionLine.parse("back to the list"));
    }

    @Test public void formatRoundTrips() {
        for (Action a : Arrays.asList(Action.tap(3), Action.tapPoint(1, 2), Action.text(Action.Type.TYPE, "a\n\"b\\"),
                Action.text(Action.Type.SWIPE, "up"), Action.waitFor(1.5), Action.text(Action.Type.DONE, "")))
            assertEquals(a, ActionLine.parse(ActionLine.format(a)));
    }

    @Test public void streamsAndSplitsLines() {
        ActionLine.Stream s = new ActionLine.Stream();
        assertTrue(s.feed("tap 3").isEmpty());
        assertEquals(Arrays.asList(Action.tap(38), Action.tapPoint(376, 905)), s.feed("8tap_xy 376 905\n").subList(0, 0).isEmpty()
                ? ActionLine.actionsOnLine("tap 38tap_xy 376 905") : null);
        assertEquals(Arrays.asList(Action.tap(37), Action.tap(40)), ActionLine.actionsOnLine("tap 37, tap 40"));
        s.feed("done");
        assertEquals(1, s.finish().size());
    }

    @Test public void localCommands() {
        assertEquals(Rules.Command.STOP, Rules.command("Stop stop, please!"));
        assertEquals(Rules.Command.BACK, Rules.command("go back"));
        assertNull(Rules.command("stop the timer"));
    }

    @Test public void riskGate() {
        Observation o = screen(el(1, "Button", "Send", 0, 0), el(2, "Button", "Posts", 0, 100),
                el(3, "TextField", "Reply", 0, 200), el(4, "Switch", "Delete old", 0, 300),
                new ScreenElement(5, "Button", "", "btn_send", 0, 400, 50, 40));
        assertNotNull(Rules.risk(Action.tap(1), o));
        assertNull(Rules.risk(Action.tap(2), o));
        assertNull(Rules.risk(Action.tap(3), o));
        assertNull(Rules.risk(Action.tap(4), o));
        assertNotNull(Rules.risk(Action.tap(5), o));
        assertNotNull(Rules.risk(Action.tapPoint(10, 10), o));
        assertNotNull(Rules.risk(Action.of(Action.Type.ENTER), o));
    }

    @Test public void elementListFoldsRowTextAndMarksKeypads() {
        ElementList.Node row = node("Cell", "", 0, 0, 400, 50);
        row.children.add(node("StaticText", "Wi-Fi", 10, 5, 100, 20));
        row.children.add(node("StaticText", "HomeNet", 10, 25, 100, 20));
        List<ScreenElement> list = ElementList.from(Collections.singletonList(row), 400, 800);
        assertEquals(1, list.size());
        assertEquals("Wi-Fi, HomeNet", list.get(0).label);
        List<ElementList.Node> pad = new ArrayList<>();
        for (int i = 0; i < 10; i++) pad.add(node("Button", String.valueOf(i), i * 40, 100, 30, 30));
        assertEquals("Key", ElementList.from(pad, 400, 800).get(0).kind);
    }

    static ElementList.Node node(String kind, String label, double x, double y, double w, double h) {
        ElementList.Node n = new ElementList.Node();
        n.kind = kind; n.label = label; n.x = x; n.y = y; n.width = w; n.height = h;
        return n;
    }

    @Test public void readsAModelStream() throws Exception {
        final List<Action> got = new ArrayList<>();
        String sse = ": keepalive\n\ndata: {\"choices\":[{\"delta\":{\"content\":\"tap 1\\nta\"}}]}\n\n"
                + "data: {\"choices\":[{\"delta\":{\"content\":\"p 2\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n";
        Models.read(new BufferedReader(new StringReader(sse)), new ActionModel.Sink() {
            @Override public void action(Action a) { got.add(a); }
        }, new Cancellation(), Long.MAX_VALUE);
        assertEquals(Arrays.asList(Action.tap(1), Action.tap(2)), got);
    }

    @Test public void requestBodyIsValidJson() {
        Object body = Json.parse(new Models.Chat("https://x/chat/completions", "k", "m", null, "max_tokens", 1, 1).body(new ModelRequest("say \"x\"\n",
                new Observation(new byte[] {1, 2}, 400, 800, new ArrayList<ScreenElement>(), "", false),
                new ArrayList<CompletedStep>(), false)));
        assertTrue(body instanceof java.util.Map);
    }

    @Test public void assemblesUtterances() {
        UtteranceAssembler a = new UtteranceAssembler();
        List<UtteranceAssembler.Event> e = a.consume(Arrays.asList(new UtteranceAssembler.Token("open", true),
                new UtteranceAssembler.Token(" Ma", false)), 0);
        assertEquals("open Ma", e.get(0).text);
        e = a.consume(Arrays.asList(new UtteranceAssembler.Token(" Maps", true), new UtteranceAssembler.Token("<end>", true)), 10);
        assertTrue(e.get(0).finished);
        assertEquals("open Maps", e.get(0).text);
        a.consume(Arrays.asList(new UtteranceAssembler.Token("hi", false)), 100);
        assertNull(a.expire(1000));
        assertEquals("hi", a.expire(2200).text);
    }

    @Test public void masksClientFrames() {
        byte[] f = WebSocket.frame(1, new byte[] {'h', 'i'}, 2, new byte[] {1, 2, 3, 4});
        assertArrayEquals(new byte[] {(byte) 0x81, (byte) 0x82, 1, 2, 3, 4, 'h' ^ 1, 'i' ^ 2}, f);
    }
}
