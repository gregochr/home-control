package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.state.GoneState;
import org.gregochr.home.platform.core.state.RampState;
import org.gregochr.home.platform.core.testing.FakeCommandSpec;
import org.junit.jupiter.api.Test;

class DeviceReportsTest {

    private static final ResourceId ATTIC = QueueHarness.room("attic");

    private final QueueHarness h = new QueueHarness("lounge");
    private final ResourceId lounge = QueueHarness.room("lounge");
    private final DeviceReports reports = DeviceReports.of(() -> h.queues);

    @Test
    void registerSeedsTheResourceAndSendsItsFirstAppearanceEvent() {
        long before = h.store.seq();

        reports.register(ATTIC);

        assertThat(h.store.seq()).isEqualTo(before + 1);
        assertThat(h.store.snapshot()).containsKey(ATTIC.path());
        assertThat(h.queues.queueFor(ATTIC)).isPresent();
    }

    @Test
    void aReportThatMatchesASettlingValueClearsDesiredBecauseItGoesThroughTheQueue() {
        reports.report(lounge, new Lamp("off"));
        h.enqueue("lounge", TestSpecs.on());
        h.runNext("lounge");
        assertThat(h.desired("lounge", "lighting")).isEqualTo("on");

        reports.report(lounge, new Lamp("on"));

        assertThat(h.state("lounge").desired()).isNull();
        assertThat(h.state("lounge").reported()).isEqualTo(new Lamp("on"));
    }

    @Test
    void aReportThatDoesNotMatchLeavesDesiredAlone() {
        reports.report(lounge, new Lamp("off"));
        h.enqueue("lounge", TestSpecs.on());
        h.runNext("lounge");

        reports.report(lounge, new Lamp("off"));

        assertThat(h.desired("lounge", "lighting")).isEqualTo("on");
    }

    @Test
    void aReportKeepsTheRampThatIsInstalledOnTheResource() {
        RampRig rig = new RampRig("lounge");
        DeviceReports onRamps = DeviceReports.of(() -> rig.h.queues);
        rig.install("lounge", rig.spec("dusk", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000)));
        RampState ramp = rig.h.state("lounge").ramp();
        assertThat(ramp).isNotNull();

        onRamps.report(lounge, new Lamp("on"));
        assertThat(rig.h.state("lounge").ramp()).isEqualTo(ramp);
        assertThat(rig.h.state("lounge").reported()).isEqualTo(new Lamp("on"));

        onRamps.report(lounge, new Lamp("on"));
        assertThat(rig.h.state("lounge").ramp()).isEqualTo(ramp);
    }

    @Test
    void aReportThatSettlesDesiredAndAGoneReportBothKeepTheRamp() {
        RampRig rig = new RampRig("lounge");
        DeviceReports onRamps = DeviceReports.of(() -> rig.h.queues);
        onRamps.report(lounge, new Lamp("off"));
        rig.install("lounge", rig.spec("dusk", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000)));
        rig.other = (command, context) -> new Outcome.Succeeded(false, null);
        rig.h.enqueue("lounge", FakeCommandSpec.named("on").family("lighting").desired(before -> "on")
            .onRamp(family -> RampEffect.NONE).build());
        rig.h.runNext("lounge");
        RampState ramp = rig.h.state("lounge").ramp();
        assertThat(ramp).isNotNull();
        assertThat(rig.h.desired("lounge", "lighting")).isEqualTo("on");

        onRamps.report(lounge, new Lamp("on"));
        assertThat(rig.h.state("lounge").desired()).isNull();
        assertThat(rig.h.state("lounge").ramp()).isEqualTo(ramp);

        onRamps.report(lounge, GoneState.of("lounge"));
        assertThat(rig.h.state("lounge").reported()).isEqualTo(GoneState.of("lounge"));
        assertThat(rig.h.state("lounge").ramp()).isEqualTo(ramp);
    }

    @Test
    void callsInOrderGiveStrictlyRisingSeq() {
        List<Long> seqs = new ArrayList<>();

        reports.register(ATTIC);
        seqs.add(h.store.seq());
        reports.report(ATTIC, new Lamp("off"));
        seqs.add(h.store.seq());
        reports.occurrence(ATTIC, "ring");
        seqs.add(h.store.seq());
        reports.report(ATTIC, new Lamp("on"));
        seqs.add(h.store.seq());

        assertThat(seqs).isSorted().doesNotHaveDuplicates();
        assertThat(seqs.get(3) - seqs.get(0)).isEqualTo(3);
    }

    @Test
    void anOccurrenceGoesToTheQueuesOwnStore() {
        long before = h.store.seq();

        reports.occurrence(lounge, "ring");

        assertThat(h.store.seq()).isEqualTo(before + 1);
    }

    @Test
    void anOccurrenceBeforeRegisterIsRefused() {
        long before = h.store.seq();

        assertThatThrownBy(() -> reports.occurrence(ATTIC, "ring")).isInstanceOf(IllegalArgumentException.class);

        assertThat(h.store.seq()).isEqualTo(before);
    }

    @Test
    void theSupplierIsNotResolvedAtConstructionAndTheSameQueuesAreUsedAfterwards() {
        AtomicInteger resolutions = new AtomicInteger();
        DeviceReports lazy = DeviceReports.of(() -> {
            resolutions.incrementAndGet();
            return h.queues;
        });
        assertThat(resolutions).hasValue(0);

        lazy.register(ATTIC);
        lazy.report(ATTIC, new Lamp("on"));
        lazy.occurrence(ATTIC, "ring");

        assertThat(resolutions).hasValue(1);
    }

    @Test
    void aSupplierThatGivesNothingFails() {
        DeviceReports empty = DeviceReports.of(() -> null);

        assertThatNullPointerException().isThrownBy(() -> empty.register(ATTIC));
    }

    @Test
    void aReportBeforeRegisterIsRefused() {
        assertThatThrownBy(() -> reports.report(ATTIC, new Lamp("on")))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aSecondRegisterIsRefused() {
        assertThatThrownBy(() -> reports.register(lounge)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void nullsAreRefused() {
        assertThatNullPointerException().isThrownBy(() -> DeviceReports.of(null));
        assertThatNullPointerException().isThrownBy(() -> reports.register(null));
        assertThatNullPointerException().isThrownBy(() -> reports.report(null, new Lamp("on")));
        assertThatNullPointerException().isThrownBy(() -> reports.report(lounge, null));
        assertThatNullPointerException().isThrownBy(() -> reports.occurrence(null, "ring"));
        assertThatNullPointerException().isThrownBy(() -> reports.occurrence(lounge, null));
    }
}
