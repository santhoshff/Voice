package dev.stardive.core;

import java.util.List;

public final class ModelRequest {
    public final String instruction;
    public final Observation observation;
    public final List<CompletedStep> history;
    public final boolean sentenceUnfinished;

    public ModelRequest(String instruction, Observation observation, List<CompletedStep> history, boolean unfinished) {
        this.instruction = instruction; this.observation = observation;
        this.history = history; this.sentenceUnfinished = unfinished;
    }
}
