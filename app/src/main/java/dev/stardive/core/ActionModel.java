package dev.stardive.core;

/** Turns one look at the screen into the next actions. */
public interface ActionModel {
    interface Sink { void action(Action action); }

    /** Calls the sink for each action as it arrives; returns when the reply is complete. Blocks. */
    void actions(ModelRequest request, Sink sink, Cancellation cancel) throws Exception;
}
