package dev.stardive.core;

import static org.junit.Assert.*;
import static dev.stardive.core.CoreTest.el;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedList;
import java.util.List;
import org.junit.Test;

public class AgentLoopTest {
    static class FakePhone implements Phone {
        final List<String> done = Collections.synchronizedList(new ArrayList<String>());
        ScreenElement[] elements = {el(1, "Button", "Send", 0, 0), el(2, "Button", "Next", 0, 100)};
        @Override public Observation observe(boolean image) { return CoreTest.screen(elements); }
        @Override public void perform(Action a, Observation o) { done.add(a.toString()); }
        @Override public void performTaps(List<Action> t, Observation o) { done.add("together " + t); }
    }

    static class Script implements ActionModel {
        final LinkedList<String> replies = new LinkedList<>();
        final List<ModelRequest> asked = Collections.synchronizedList(new ArrayList<ModelRequest>());
        Script(String... r) { replies.addAll(Arrays.asList(r)); }
        @Override public void actions(ModelRequest r, Sink sink, Cancellation c) throws Exception {
            asked.add(r);
            String reply;
            synchronized (this) { reply = replies.isEmpty() ? "done" : replies.removeFirst(); }
            ActionLine.Stream s = new ActionLine.Stream();
            for (Action a : s.feed(reply + "\n")) sink.action(a);
        }
    }

    final FakePhone phone = new FakePhone();
    final List<Status> statuses = Collections.synchronizedList(new ArrayList<Status>());

    AgentLoop loop(ActionModel model) {
        AgentLoop.Config c = new AgentLoop.Config();
        c.tickMs = 100; c.outcomePauseMs = 10; c.settlePollMs = 5; c.settleTimeoutMs = 40; c.unsettledWindowMs = 0;
        return new AgentLoop(phone, model, c, new AgentLoop.Listener() {
            @Override public void status(Status s) { statuses.add(s); }
        });
    }

    boolean saw(String label) {
        synchronized (statuses) {
            for (Status s : statuses) if (s.label.equals(label)) return true;
        }
        return false;
    }

    static void pause(long ms) throws Exception { Thread.sleep(ms); }

    @Test public void actsThenFinishes() throws Exception {
        AgentLoop l = loop(new Script("open \"Maps\"\ndone"));
        l.utterance("open maps");
        pause(150);
        assertEquals(Arrays.asList("open \"Maps\""), phone.done);
        assertTrue(saw("Done"));
    }

    @Test public void looksAgainAfterTheScreenChanges() throws Exception {
        Script m = new Script("tap 2\ntap 2", "done");
        loop(m).utterance("press next");
        pause(250);
        assertEquals(Arrays.asList("tap 2"), phone.done);
        assertEquals(2, m.asked.size());
        assertEquals("Next", m.asked.get(1).history.get(0).target);
    }

    @Test public void riskyTapWaitsAndCanBeCancelled() throws Exception {
        AgentLoop l = loop(new Script("tap 1\ndone"));
        l.utterance("send it");
        pause(100);
        assertTrue(phone.done.isEmpty());
        assertTrue(saw("Confirming"));
        l.cancelConfirmation();
        pause(400);
        assertTrue(phone.done.isEmpty());
        assertTrue(saw("Cancelled"));
    }

    @Test public void riskyTapRunsAfterTheCountdown() throws Exception {
        loop(new Script("tap 1\ndone")).utterance("send it");
        pause(500);
        assertEquals(Arrays.asList("tap 1"), phone.done);
    }

    @Test public void newSpeechCancelsTheCountdown() throws Exception {
        AgentLoop l = loop(new Script("tap 1\ndone"));
        l.utterance("send it");
        pause(100);
        l.partial("no");
        pause(400);
        assertTrue(phone.done.isEmpty());
    }

    @Test public void startsEarlyAndHoldsTyping() throws Exception {
        AgentLoop l = loop(new Script("open \"Notes\"", "type \"milk\"\ndone", "type \"milk\"\ndone"));
        l.partial("open Notes and");
        pause(150);
        assertEquals(Arrays.asList("open \"Notes\""), phone.done);
        l.partial("open Notes and type");
        pause(100);
        assertEquals(1, phone.done.size());
        l.utterance("open Notes and type milk");
        pause(250);
        assertEquals(Arrays.asList("open \"Notes\"", "type \"milk\""), phone.done);
    }

    @Test public void correctionKeepsTheEarlierInstruction() throws Exception {
        Script m = new Script("done", "done");
        AgentLoop l = loop(m);
        l.utterance("open Maps");
        pause(100);
        l.utterance("no, Safari");
        pause(100);
        assertEquals("open Maps\nno, Safari", m.asked.get(1).instruction);
    }

    @Test public void stopInterruptsASlowModel() throws Exception {
        AgentLoop l = loop(new ActionModel() {
            @Override public void actions(ModelRequest r, Sink sink, Cancellation c) throws Exception {
                Thread.sleep(300);
                sink.action(Action.tap(2));
            }
        });
        l.utterance("press next");
        pause(50);
        l.utterance("stop");
        pause(450);
        assertTrue(phone.done.isEmpty());
    }

    @Test public void keypadTapsGoTogether() throws Exception {
        phone.elements = new ScreenElement[] {el(1, "Key", "1", 0, 0), el(2, "Key", "2", 60, 0)};
        loop(new Script("tap 1\ntap 2\ndone")).utterance("twelve");
        pause(200);
        assertEquals(Arrays.asList("together [tap 1, tap 2]"), phone.done);
    }

    @Test public void backIsALocalCommand() throws Exception {
        Script m = new Script();
        loop(m).utterance("go back");
        pause(100);
        assertEquals(Arrays.asList("back"), phone.done);
        assertTrue(m.asked.isEmpty());
    }
}
