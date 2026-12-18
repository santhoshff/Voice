package dev.stardive.core;

import java.util.ArrayList;
import java.util.List;

/** A one-way cancel flag with hooks that unblock whatever is waiting. */
public final class Cancellation {
    private final List<Runnable> hooks = new ArrayList<>();
    private volatile boolean cancelled;

    public boolean isCancelled() { return cancelled; }

    public void cancel() {
        List<Runnable> run;
        synchronized (this) {
            if (cancelled) return;
            cancelled = true;
            run = new ArrayList<>(hooks);
            hooks.clear();
        }
        for (Runnable r : run) r.run();
    }

    public void onCancel(Runnable hook) {
        synchronized (this) {
            if (!cancelled) { hooks.add(hook); return; }
        }
        hook.run();
    }
}
