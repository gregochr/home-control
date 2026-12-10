package org.gregochr.home.hue.catalogue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.DeviceReports;
import org.gregochr.home.platform.core.state.ReportsOnline;

/** The platform's reports, watched: each call is written down, and the held thread waits inside its first. */
final class WatchingReports implements DeviceReports {

    final List<String> log = Collections.synchronizedList(new ArrayList<>());
    final CountDownLatch entered = new CountDownLatch(1);
    final CountDownLatch release = new CountDownLatch(1);
    final AtomicBoolean armed = new AtomicBoolean();
    volatile String held = "";
    private final DeviceReports real;
    private final LongSupplier seq;
    private final BooleanSupplier catalogueBuilt;

    WatchingReports(Supplier<CommandQueues> queues, LongSupplier seq, BooleanSupplier catalogueBuilt) {
        this.real = DeviceReports.of(queues);
        this.seq = seq;
        this.catalogueBuilt = catalogueBuilt;
    }

    private String before(String what, ResourceId resource) {
        String thread = Thread.currentThread().getName();
        String line = thread + " " + what + " " + resource.path() + " catalogue=" + catalogueBuilt.getAsBoolean();
        if (thread.equals(held) && armed.compareAndSet(true, false)) {
            entered.countDown();
            CatalogueServiceConcurrentPublishTest.await(release);
        }
        return line;
    }

    @Override
    public void register(ResourceId resource) {
        String line = before("register", resource);
        real.register(resource);
        log.add(line + " seq=" + seq.getAsLong());
    }

    @Override
    public void report(ResourceId resource, ReportsOnline reported) {
        String line = before("report", resource);
        real.report(resource, reported);
        log.add(line + " seq=" + seq.getAsLong());
    }

    @Override
    public void occurrence(ResourceId resource, Object data) {
        String line = before("occurrence", resource);
        real.occurrence(resource, data);
        log.add(line + " seq=" + seq.getAsLong());
    }

    /** Asserts that the store's seq never fell, and rose by exactly one at every register and occurrence. */
    void assertSeqFollowsTheCalls(long base) {
        long previous = base;
        for (String line : log) {
            long now = Long.parseLong(line.substring(line.lastIndexOf("seq=") + 4));
            boolean always = line.contains(" register ") || line.contains(" occurrence ");
            if (always ? now != previous + 1 : now < previous) {
                throw new AssertionError("seq " + now + " after " + previous + " at: " + line + " in " + log);
            }
            previous = now;
        }
    }

    /** Where the first line with this text is in the log, or a failure. */
    int indexOf(String text) {
        for (int i = 0; i < log.size(); i++) {
            if (log.get(i).contains(text)) {
                return i;
            }
        }
        throw new AssertionError("No call with " + text + " in " + log);
    }
}
