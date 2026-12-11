package org.gregochr.home.admin.testing;

import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.admin.client.ServiceSource;
import org.gregochr.home.admin.read.DevicesReads;

/** A source of page data the test sets, so a page test never touches a network. */
public final class StubSource implements ServiceSource {

    private final AtomicReference<DevicesReads> reads = new AtomicReference<>(Reads.allWell());

    /**
     * Sets what the next pages read.
     *
     * @param next the reads
     */
    public void set(DevicesReads next) {
        reads.set(next);
    }

    /** Puts back the placeholder reads, all well. */
    public void reset() {
        reads.set(Reads.allWell());
    }

    @Override
    public DevicesReads devices() {
        return reads.get();
    }
}
