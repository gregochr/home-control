package org.gregochr.home.sonos.command;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/** Tells a reload's caller what became of it, once: before the gate is let go, or else when the run ends. */
final class ReloadOnce implements Consumer<ReloadSpec.Result> {

    private final AtomicBoolean told = new AtomicBoolean();
    private final Consumer<ReloadSpec.Result> done;

    ReloadOnce(Consumer<ReloadSpec.Result> done) {
        this.done = done;
    }

    @Override
    public void accept(ReloadSpec.Result result) {
        if (told.compareAndSet(false, true)) {
            done.accept(result);
        }
    }
}
