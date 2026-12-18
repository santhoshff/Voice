package dev.stardive.core;

public final class CompletedStep {
    public final Action action;
    public final String target, outcome;

    public CompletedStep(Action action, String target, String outcome) {
        this.action = action; this.target = target; this.outcome = outcome;
    }
}
