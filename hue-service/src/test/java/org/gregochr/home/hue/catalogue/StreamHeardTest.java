package org.gregochr.home.hue.catalogue;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The Hue row of ADR-0045's table: what the bridge's cache holds is stood by only while the stream feeds it. */
class StreamHeardTest {

    private static final String[] GROUP = {"activeScene", "brightness", "mirek", "on"};

    private final RecordingReports sink = new RecordingReports();
    private final CatalogueService service = new CatalogueService(Pins.NONE, sink);

    @BeforeEach
    void online() {
        service.start();
        service.tlsAnswered();
        service.keyAnswered();
        service.streamHeard();
        service.cacheChanged(Fx.view());
        service.online(true);
        service.attempted();
    }

    private HomeState home() {
        return (HomeState) sink.lastReport(HueKinds.HOME);
    }

    private GroupState group() {
        return (GroupState) sink.lastReport(service.catalogue().orElseThrow().group(Fx.ROOM_1).orElseThrow()
            .resource());
    }

    @Test
    void everythingIsSaidWhileTheStreamFeedsTheCache() {
        assertThat(group().unknown().names()).isEmpty();
        assertThat(home().unknown().names()).isEmpty();
    }

    @Test
    void aReportMadeWhileALossIsCountedAndStillToBeToldStandsByNothing() {
        AtomicBoolean untold = new AtomicBoolean();
        service.lossesCountedBy(untold::get);
        untold.set(true);

        service.cacheChanged(Fx.view());

        assertThat(group().unknown().names()).containsExactly(GROUP);
        assertThat(home().unknown().names()).containsExactly("on", "unresolved");

        untold.set(false);
        service.cacheChanged(Fx.view());
        assertThat(group().unknown().names()).as("nothing was told, so nothing is kept of it").isEmpty();
    }

    @Test
    void aLostStreamNamesWhatItFedAndChangesNoValue() {
        GroupState before = group();

        service.streamLost();

        assertThat(group().unknown().names()).containsExactly(GROUP);
        assertThat(group().on()).isEqualTo(before.on());
        assertThat(group().brightness()).isEqualTo(before.brightness());
        assertThat(group().mirek()).isEqualTo(before.mirek());
        assertThat(group().activeScene()).isEqualTo(before.activeScene());
        assertThat(home().unknown().names()).containsExactly("on", "unresolved");
    }

    @Test
    void anOfflineBridgeStaysUnheardUntilAFullReadNotJustUntilItIsOnline() {
        // every way offline gives the stream up, and says so
        service.streamLost();
        service.online(false);
        assertThat(group().unknown().names()).contains(GROUP);

        service.online(true);
        service.cacheChanged(Fx.view());
        assertThat(group().unknown().names()).as("online, but not read in full").containsExactly(GROUP);

        service.streamHeard();
        service.cacheChanged(Fx.view());
        assertThat(group().unknown().names()).isEmpty();
        assertThat(home().unknown().names()).isEmpty();
    }

    @Test
    void anOfflineReportToldAheadOfTheFullReadDoesNotOutlastIt() {
        service.streamLost();

        // the stale-stream timer goes just before the stream catches up: what it said is told first
        service.streamLost();
        service.online(false);
        service.streamHeard();
        service.cacheChanged(Fx.view());
        service.online(true);

        assertThat(group().unknown().names()).isEmpty();
        assertThat(home().unknown().names()).isEmpty();
    }

    @Test
    void aReportThatSaysARoomIsOfflineStandsByNoneOfItsLightsWhateverTheStreamHasSaid() {
        GroupState before = group();
        // a refused key leaves the stream held; the others can be told ahead of its loss
        List<Consumer<Boolean>> ways = List.of(service::keyRejected, service::tlsFailed,
            offline -> service.online(!offline));

        for (Consumer<Boolean> way : ways) {
            way.accept(true);

            assertThat(group().online()).isFalse();
            assertThat(group().unknown().names()).containsExactly(GROUP);
            assertThat(group().on()).isEqualTo(before.on());
            assertThat(group().brightness()).isEqualTo(before.brightness());
            assertThat(home().unknown().names()).containsExactly("on");

            way.accept(false);

            assertThat(group().unknown().names()).isEmpty();
            assertThat(home().unknown().names()).isEmpty();
        }
    }

    @Test
    void losingAStreamAlreadyLostSaysNothingNew() {
        service.streamLost();
        int reported = sink.of("report").size();

        service.streamLost();

        assertThat(sink.of("report")).hasSize(reported);
    }

    @Test
    void theKeyAnsweredIsToldAtOnce() {
        RecordingReports told = new RecordingReports();
        CatalogueService fresh = new CatalogueService(Pins.NONE, told);
        fresh.start();

        fresh.keyAnswered();

        assertThat(((HomeState) told.lastReport(HueKinds.HOME)).unknown().names()).doesNotContain("keyRejected");
    }
}
