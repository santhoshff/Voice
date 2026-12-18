package dev.stardive.core;

import java.util.ArrayList;
import java.util.List;

/**
 * Turns utterances into actions on the phone. A port of AgentLoop.swift: early start while the
 * user is still speaking, screen trust, taps sent together, interruption and correction, local
 * commands, and a cancellable countdown before anything risky.
 *
 * All state is guarded by this object's monitor; each turn runs on its own thread.
 */
public final class AgentLoop {
    public static final class Config {
        public int maxActions = 25, maxModelCalls = 12, confirmationSeconds = 3, maxEarlyModelCalls = 8, maxTapsTogether = 8;
        public long tickMs = 1000, outcomePauseMs = 1200, correctionWindowMs = 5000, earlyLookLifetimeMs = 2000;
        public long tapGatherPauseMs = 40, settleTimeoutMs = 1500, settlePollMs = 150, unsettledWindowMs = 1500;
    }

    public interface Listener { void status(Status status); }

    private static final class Cancelled extends RuntimeException {}
    private static final class Failure extends Exception {
        final String label;
        Failure(String label, String detail) { super(detail); this.label = label; }
    }

    private static final class Assignment {
        String earlier = "", spoken;
        boolean isSpoken;
        long endedAt = -1;
        final List<CompletedStep> history = new ArrayList<>();
        String instruction() { return earlier.isEmpty() ? spoken : earlier + "\n" + spoken; }
    }

    private static final class Turn {
        Assignment assignment;
        final Cancellation cancel = new Cancellation();
        int modelCalls, earlyModelCalls, actions;
        String answer;
        boolean done;
    }

    private enum BatchEnd { DONE, LOOK_AFTER_TOUCH, LOOK, ASK_AGAIN }
    private enum Speech { UNCHANGED, SAID_MORE, REVISED, ENDED_AS_ASKED }

    private final Phone phone;
    private final ActionModel model;
    private final Config config;
    private final Listener listener;

    private Status last;
    private Assignment assignment;
    private Turn activeTurn;
    private Thread work;
    private Cancellation workCancel;
    private boolean countingDown;
    private volatile long unsettledSince = -1;
    private volatile boolean lastTouchDrewItsScreen;

    public AgentLoop(Phone phone, ActionModel model, Config config, Listener listener) {
        this.phone = phone; this.model = model; this.config = config; this.listener = listener;
        emit(new Status(Status.Phase.LISTENING, "Listening", "", 0));
    }

    // ---- What the app calls ----

    public synchronized void utterance(String text) {
        String heard = text.trim();
        if (heard.isEmpty()) return;
        Rules.Command command = Rules.command(heard);
        if (command != null) { run(command, heard); return; }
        if (assignment != null && !assignment.isSpoken && activeTurn != null && activeTurn.assignment == assignment) {
            // A turn is already working from this sentence's partial transcript; it carries on.
            assignment.spoken = heard;
            assignment.isSpoken = true;
            notifyAll();
            return;
        }
        begin(heard, true);
    }

    public synchronized void partial(String text) {
        String heard = text.trim();
        if (heard.isEmpty()) return;
        if (countingDown) {
            // The finished utterance would arrive too late to stop a risky action.
            countingDown = false;
            workCancel.cancel();
            if (assignment != null) assignment.endedAt = now();
            emit(new Status(Status.Phase.LISTENING, "Listening", "", 0));
            return;
        }
        if (assignment != null && !assignment.isSpoken && activeTurn != null && activeTurn.assignment == assignment) {
            if (!assignment.spoken.equals(heard)) {
                assignment.spoken = heard;
                notifyAll();
            }
            return;
        }
        if (Rules.command(heard) != null) return;
        if (Rules.transcriptWords(heard).size() >= 2) begin(heard, false);
    }

    public synchronized void cancelConfirmation() {
        if (countingDown) dismiss("Cancelled", last.detail);
    }

    public synchronized void stop() { dismiss("Stopped", ""); }

    /** Ends the loop for good: nothing further is performed or reported. */
    public synchronized void shutdown() {
        assignment = null;
        activeTurn = null;
        countingDown = false;
        if (workCancel != null) workCancel.cancel();
    }

    // ---- Work ----

    private interface Body { void run(); }

    private void startWork(final Cancellation cancel, final Body body) {
        final Thread previous = work;
        if (workCancel != null) workCancel.cancel();
        workCancel = cancel;
        countingDown = false;
        final Thread thread = new Thread("stardive-turn") {
            @Override public void run() {
                // Two pieces of work never use the phone at once.
                while (previous != null && previous.isAlive()) {
                    try { previous.join(); } catch (InterruptedException ignored) { }
                }
                Thread.interrupted();
                if (cancel.isCancelled()) return;
                try { body.run(); } catch (Cancelled ignored) { }
            }
        };
        work = thread;
        thread.start();
        cancel.onCancel(new Runnable() {
            @Override public void run() { thread.interrupt(); }
        });
        notifyAll();
    }

    private void begin(String heard, boolean isSpoken) {
        long now = now();
        if (assignment != null && (assignment.endedAt < 0 || now - assignment.endedAt <= config.correctionWindowMs)) {
            if (assignment.isSpoken) assignment.earlier = assignment.instruction();
            assignment.endedAt = -1;
        } else {
            assignment = new Assignment();
        }
        assignment.spoken = heard;
        assignment.isSpoken = isSpoken;
        final Turn turn = new Turn();
        turn.assignment = assignment;
        activeTurn = turn;
        emit(new Status(Status.Phase.THINKING, "Thinking", heard, 0));
        startWork(turn.cancel, new Body() {
            @Override public void run() { runTurn(turn); }
        });
    }

    private void dismiss(String label, String detail) {
        assignment = null;
        emit(new Status(Status.Phase.DONE, label, detail, 0));
        final Cancellation cancel = new Cancellation();
        startWork(cancel, new Body() {
            @Override public void run() { returnToListening(cancel); }
        });
    }

    private void returnToListening(Cancellation cancel) {
        sleep(config.outcomePauseMs, cancel);
        emit(cancel, new Status(Status.Phase.LISTENING, "Listening", "", 0));
    }

    private void run(Rules.Command command, String heard) {
        final Action action;
        switch (command) {
            case STOP: dismiss("Stopped", heard); return;
            case HOME: action = Action.of(Action.Type.HOME); break;
            case BACK: action = Action.of(Action.Type.BACK); break;
            case SCROLL_DOWN: action = Action.text(Action.Type.SWIPE, "up"); break;
            default: action = Action.text(Action.Type.SWIPE, "down"); break;
        }
        assignment = null;
        emit(new Status(Status.Phase.ACTING, actionLabel(action), heard, 0));
        final Cancellation cancel = new Cancellation();
        startWork(cancel, new Body() {
            @Override public void run() {
                try {
                    phone.perform(action, new Observation(null, 0, 0, new ArrayList<ScreenElement>(), "", false));
                    emit(cancel, new Status(Status.Phase.LISTENING, "Listening", "", 0));
                } catch (Exception e) {
                    emit(cancel, new Status(Status.Phase.ERROR, "Phone Error", describe(e), 0));
                    returnToListening(cancel);
                } finally {
                    unsettledSince = now();
                }
            }
        });
    }

    private void runTurn(Turn turn) {
        try {
            pursue(turn);
        } catch (Cancelled e) {
            return;
        } catch (Exception e) {
            if (!turn.done) {
                if (turn.cancel.isCancelled()) return;
                synchronized (this) {
                    if (assignment == turn.assignment) assignment.endedAt = now();
                }
                String label = e instanceof Failure ? ((Failure) e).label : "Model Error";
                emit(turn.cancel, new Status(Status.Phase.ERROR, label, describe(e), 0));
            }
        }
        synchronized (this) {
            if (activeTurn == turn) activeTurn = null;
        }
        returnToListening(turn.cancel);
    }

    private void pursue(Turn turn) throws Exception {
        Observation seen = unsettledSince >= 0 && now() - unsettledSince < config.unsettledWindowMs
                ? settledLook(turn) : look(turn, true);
        long lookedAt = now();
        while (true) {
            emit(turn.cancel, new Status(Status.Phase.THINKING, "Thinking", heard(turn), 0));
            BatchEnd end = runBatch(seen, turn);
            if (end == BatchEnd.DONE) return;
            if (turn.modelCalls - turn.earlyModelCalls >= config.maxModelCalls)
                throw new Failure("Step Limit", "Stopped after " + config.maxModelCalls + " model calls without finishing");
            if (end == BatchEnd.ASK_AGAIN && now() - lookedAt <= config.earlyLookLifetimeMs) continue;
            if (end == BatchEnd.LOOK_AFTER_TOUCH && !lastTouchDrewItsScreen) {
                seen = settledLook(turn);
            } else {
                seen = look(turn, true);
                if (end == BatchEnd.LOOK_AFTER_TOUCH) unsettledSince = -1;
            }
            lookedAt = now();
        }
    }

    private Observation look(Turn turn, boolean image) throws Failure {
        check(turn.cancel);
        try {
            Observation o = phone.observe(image);
            check(turn.cancel);
            return o;
        } catch (Cancelled e) {
            throw e;
        } catch (Exception e) {
            check(turn.cancel);
            throw new Failure("Phone Error", describe(e));
        }
    }

    /** Settled means two consecutive element lists are equal. */
    private Observation settledLook(Turn turn) throws Failure {
        long deadline = now() + config.settleTimeoutMs;
        List<ScreenElement> previous = null;
        while (now() + config.settlePollMs <= deadline) {
            sleep(config.settlePollMs, turn.cancel);
            List<ScreenElement> elements = look(turn, false).elements;
            if (elements.equals(previous)) break;
            previous = elements;
        }
        unsettledSince = -1;
        return look(turn, true);
    }

    /** The events of one reply, read by the turn while the model writes them. */
    private final class Reply {
        final List<Action> arrived = new ArrayList<>();
        boolean ended;
        Exception error;
    }

    private BatchEnd runBatch(final Observation seen, final Turn turn) throws Exception {
        final ModelRequest request;
        final String askedWhileHearing;
        synchronized (this) {
            owns(turn);
            if (!assignment.isSpoken && turn.earlyModelCalls >= config.maxEarlyModelCalls)
                while (!assignment.isSpoken) pause(turn, 0);
            boolean early = !assignment.isSpoken;
            request = new ModelRequest(assignment.instruction(), seen, new ArrayList<>(assignment.history), early);
            askedWhileHearing = early ? assignment.spoken : null;
            turn.modelCalls++;
            if (early) turn.earlyModelCalls++;
        }
        final Reply reply = new Reply();
        final Cancellation call = new Cancellation();
        turn.cancel.onCancel(new Runnable() {
            @Override public void run() { call.cancel(); }
        });
        new Thread("stardive-model") {
            @Override public void run() {
                Exception failure = null;
                try {
                    model.actions(request, new ActionModel.Sink() {
                        @Override public void action(Action a) {
                            synchronized (AgentLoop.this) { reply.arrived.add(a); AgentLoop.this.notifyAll(); }
                        }
                    }, call);
                } catch (Exception e) {
                    failure = e;
                }
                synchronized (AgentLoop.this) { reply.error = failure; reply.ended = true; AgentLoop.this.notifyAll(); }
            }
        }.start();
        try {
            return carryOut(reply, seen, askedWhileHearing, turn);
        } finally {
            call.cancel();
        }
    }

    private BatchEnd carryOut(Reply reply, Observation seen, String heardThen, Turn turn) throws Exception {
        Rules.Trust trust = Rules.Trust.AS_OBSERVED;
        String announced = null;
        boolean sawAction = false, touched = false;
        while (true) {
            Action action;
            Exception error = null;
            synchronized (this) {
                while (reply.arrived.isEmpty() && !reply.ended) pause(turn, 0);
                check(turn.cancel);
                action = reply.arrived.isEmpty() ? null : reply.arrived.remove(0);
                if (action == null) error = reply.error;
            }
            if (action == null) {
                if (turn.done) return BatchEnd.DONE;
                if (error != null) {
                    if (heardThen == null) throw new Failure("Model Error", describe(error));
                    speechAfter(heardThen, turn);
                    return touched ? BatchEnd.LOOK_AFTER_TOUCH : BatchEnd.ASK_AGAIN;
                }
                break;
            }
            if (turn.done) continue;
            sawAction = true;

            if (heardThen != null) {
                Speech speech = speech(heardThen, turn);
                if (action.type == Action.Type.WAIT) continue;
                boolean needsRest = needsRestOfSentence(action, seen, heardThen);
                if (needsRest && speech == Speech.UNCHANGED) speech = speechAfter(heardThen, turn);
                if (speech == Speech.ENDED_AS_ASKED) heardThen = null;
                else if (speech == Speech.REVISED || (speech == Speech.SAID_MORE && needsRest))
                    return touched ? BatchEnd.LOOK_AFTER_TOUCH : BatchEnd.ASK_AGAIN;
            }

            switch (action.type) {
                case DONE:
                    synchronized (this) {
                        record(turn, action, "", "ok");
                        if (assignment == turn.assignment) assignment.endedAt = now();
                        turn.done = true;
                        emit(turn.cancel, new Status(Status.Phase.DONE, "Done", turn.answer != null ? turn.answer : action.text, 0));
                    }
                    break;
                case SAY:
                    synchronized (this) {
                        record(turn, action, "", "ok");
                        turn.answer = action.text;
                        emit(turn.cancel, new Status(Status.Phase.ACTING, "Answering", action.text, 0));
                    }
                    break;
                case CONFIRM:
                    announced = action.text;
                    break;
                default: {
                    if (!trust.permits(action)) return touched ? BatchEnd.LOOK_AFTER_TOUCH : BatchEnd.LOOK;
                    if (turn.actions >= config.maxActions)
                        throw new Failure("Step Limit", "Stopped after " + config.maxActions + " actions without finishing");
                    String problem = seen.problem(action);
                    if (problem != null) {
                        record(turn, action, "", "failed: " + problem);
                        return touched ? BatchEnd.LOOK_AFTER_TOUCH : BatchEnd.LOOK;
                    }
                    String risk = announced != null ? announced : Rules.risk(action, seen);
                    if (risk != null) countDown(risk, turn);
                    announced = null;

                    List<Action> together = new ArrayList<>();
                    together.add(action);
                    Rules.Trust after = trust.after(action, seen);
                    while (action.isTap() && together.size() < config.maxTapsTogether) {
                        if (after == Rules.Trust.AS_OBSERVED && config.tapGatherPauseMs > 0) {
                            synchronized (this) {
                                long deadline = now() + config.tapGatherPauseMs;
                                while (reply.arrived.isEmpty() && !reply.ended && now() < deadline) pause(turn, deadline - now());
                            }
                            if (heardThen != null && speech(heardThen, turn) == Speech.REVISED)
                                return touched ? BatchEnd.LOOK_AFTER_TOUCH : BatchEnd.ASK_AGAIN;
                        }
                        synchronized (this) {
                            if (reply.arrived.isEmpty()) break;
                            Action next = reply.arrived.get(0);
                            if (!next.isTap() || !after.permits(next) || turn.actions + together.size() >= config.maxActions
                                    || seen.problem(next) != null || Rules.risk(next, seen) != null
                                    || (heardThen != null && needsRestOfSentence(next, seen, heardThen))) break;
                            reply.arrived.remove(0);
                            together.add(next);
                            after = after.after(next, seen);
                        }
                    }
                    emit(turn.cancel, new Status(Status.Phase.ACTING, actionLabel(action), heard(turn), 0));
                    perform(together, seen, turn);
                    touched = true;
                    trust = after;
                }
            }
        }
        check(turn.cancel);
        if (heardThen != null) {
            if (speech(heardThen, turn) != Speech.UNCHANGED)
                return touched ? BatchEnd.LOOK_AFTER_TOUCH : BatchEnd.ASK_AGAIN;
            if (!touched) {
                speechAfter(heardThen, turn);
                return BatchEnd.ASK_AGAIN;
            }
            // Waiting for more words is also the time the screen needs to settle.
            speechAfter(heardThen, turn);
            return BatchEnd.LOOK_AFTER_TOUCH;
        }
        if (!sawAction) throw new Failure("Model Error", "The model returned no actions");
        return touched ? BatchEnd.LOOK_AFTER_TOUCH : BatchEnd.LOOK;
    }

    private boolean needsRestOfSentence(Action a, Observation seen, String heard) {
        switch (a.type) {
            case DONE: case SAY: case CONFIRM: case TYPE: case ENTER: return true;
            case OPEN: return Rules.endsInside(heard, a.text);
            case TAP: case TAP_POINT: {
                if (Rules.risk(a, seen) != null) return true;
                ScreenElement target = seen.target(a);
                return target != null && Rules.endsInside(heard, target.label);
            }
            default: return false;
        }
    }

    private synchronized Speech speech(String asked, Turn turn) {
        owns(turn);
        if (Rules.sameWords(assignment.spoken, asked)) return assignment.isSpoken ? Speech.ENDED_AS_ASKED : Speech.UNCHANGED;
        return Rules.extendsTranscript(assignment.spoken, asked) ? Speech.SAID_MORE : Speech.REVISED;
    }

    private synchronized Speech speechAfter(String asked, Turn turn) {
        while (true) {
            Speech s = speech(asked, turn);
            if (s != Speech.UNCHANGED) return s;
            pause(turn, 0);
        }
    }

    private void countDown(String what, Turn turn) {
        synchronized (this) {
            check(turn.cancel);
            countingDown = true;
        }
        for (int left = config.confirmationSeconds; left > 0; left--) {
            emit(turn.cancel, new Status(Status.Phase.CONFIRMING, "Confirming", what, left));
            sleep(config.tickMs, turn.cancel);
        }
        synchronized (this) {
            check(turn.cancel);
            countingDown = false;
        }
    }

    private void perform(List<Action> actions, Observation seen, Turn turn) throws Failure {
        check(turn.cancel);
        try {
            if (actions.size() == 1) phone.perform(actions.get(0), seen);
            else phone.performTaps(actions, seen);
        } catch (Exception e) {
            unsettledSince = now();
            boolean interrupted = turn.cancel.isCancelled();
            String outcome = interrupted ? "interrupted; it may not have happened" : "failed: " + describe(e);
            for (Action a : actions) record(turn, a, target(seen, a), outcome);
            if (interrupted) throw new Cancelled();
            throw new Failure("Phone Error", describe(e));
        }
        unsettledSince = now();
        lastTouchDrewItsScreen = actions.get(actions.size() - 1).type == Action.Type.OPEN;
        for (Action a : actions) record(turn, a, target(seen, a), "ok");
        turn.actions += actions.size();
        check(turn.cancel);
    }

    private static String target(Observation seen, Action a) {
        ScreenElement e = seen.target(a);
        return e == null ? "" : e.label;
    }

    private synchronized void record(Turn turn, Action a, String target, String outcome) {
        if (assignment == turn.assignment) assignment.history.add(new CompletedStep(a, target, outcome));
    }

    private synchronized String heard(Turn turn) { return turn.assignment.spoken; }

    private void owns(Turn turn) {
        check(turn.cancel);
        if (assignment != turn.assignment || activeTurn != turn) throw new Cancelled();
    }

    private static void check(Cancellation cancel) {
        if (cancel.isCancelled()) throw new Cancelled();
    }

    /** Waits on the monitor, which the caller holds. */
    private void pause(Turn turn, long ms) {
        check(turn.cancel);
        try { wait(Math.max(0, ms)); } catch (InterruptedException e) { throw new Cancelled(); }
        check(turn.cancel);
    }

    private static void sleep(long ms, Cancellation cancel) {
        check(cancel);
        try { Thread.sleep(ms); } catch (InterruptedException e) { throw new Cancelled(); }
        check(cancel);
    }

    private synchronized void emit(Cancellation cancel, Status status) {
        if (!cancel.isCancelled()) emit(status);
    }

    private synchronized void emit(Status status) {
        if (status.equals(last)) return;
        last = status;
        listener.status(status);
    }

    private static String actionLabel(Action a) {
        switch (a.type) {
            case TAP: case TAP_POINT: return "Tapping";
            case TYPE: return "Typing";
            case ENTER: return "Entering";
            case SWIPE: return "Scrolling";
            case BACK: return "Going Back";
            case HOME: return "Going Home";
            case OPEN: return "Opening " + a.text;
            default: return "Waiting";
        }
    }

    private static String describe(Exception e) {
        String text = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        int newline = text.indexOf('\n');
        if (newline >= 0) text = text.substring(0, newline);
        return text.length() > 120 ? text.substring(0, 119) + "\u2026" : text;
    }

    private static long now() { return System.nanoTime() / 1_000_000; }
}
