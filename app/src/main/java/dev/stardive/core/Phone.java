package dev.stardive.core;

import java.util.List;

/** The phone's eyes and hands. */
public interface Phone {
    Observation observe(boolean includeImage) throws Exception;

    /** Performs one action that touches the phone. OPEN returns once the app is in front. */
    void perform(Action action, Observation decidedFrom) throws Exception;

    void performTaps(List<Action> taps, Observation decidedFrom) throws Exception;
}
