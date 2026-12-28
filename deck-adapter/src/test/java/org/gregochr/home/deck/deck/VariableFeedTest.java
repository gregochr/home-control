package org.gregochr.home.deck.deck;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.gregochr.home.deck.events.CommandOutcome;
import org.gregochr.home.deck.events.HueGroupView;
import org.gregochr.home.deck.events.HueHomeView;
import org.gregochr.home.deck.events.Mirror;
import org.gregochr.home.deck.events.MirrorFailureKit;
import org.gregochr.home.deck.events.MirrorKit;
import org.gregochr.home.deck.events.ServiceName;
import org.gregochr.home.deck.events.SonosHomeView;
import org.gregochr.home.platform.client.follow.LinkState;
import org.gregochr.home.deck.testing.Layouts;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The feed on manual time: what it offers when a mirror changes, when a link changes, on each tick and for the
 * error text. The wall clock is coupled to a manual ticker, so a test can step it an hour either way while the
 * monotonic time moves only forwards.
 */
class VariableFeedTest {

    private static final String PROBLEM = "urn:home-control:problem:device-offline";
    private static final HueGroupView LIT = new HueGroupView(true, false, true, 40.0, null, null, null, null,
        false);

    private final ManualScheduler scheduler = new ManualScheduler();
    private final ManualClock clock = scheduler.clock();
    private final EnumMap<ServiceName, Mirror> mirrors = new EnumMap<>(ServiceName.class);
    private final EnumMap<ServiceName, LinkState> links = new EnumMap<>(ServiceName.class);
    private final List<Map<String, String>> offers = new ArrayList<>();
    private final VariableFeed feed;

    VariableFeedTest() {
        clock.coupleTicker(new ManualTicker());
        for (ServiceName service : ServiceName.values()) {
            mirrors.put(service, new Mirror(service, 1_000, changed -> { }));
            links.put(service, LinkState.OFFLINE);
        }
        feed = new VariableFeed(Layouts.sample(), mirrors::get, links::get, offers::add,
            new VariableFeed.Environment(clock, clock.ticker(), scheduler));
    }

    private List<String> offered(String name) {
        return offers.stream().filter(offer -> offer.containsKey(name)).map(offer -> offer.get(name)).toList();
    }

    private String last(String name) {
        List<String> values = offered(name);
        return values.isEmpty() ? null : values.getLast();
    }

    private String now() {
        return Long.toString(clock.instant().getEpochSecond());
    }

    private CommandOutcome failure(String command, String status, Instant finishedAt) {
        return new CommandOutcome("rooms/lounge", command, status, PROBLEM, "deck", finishedAt);
    }

    private void fail(ServiceName service, CommandOutcome outcome) {
        MirrorFailureKit.failure(mirrors.get(service), outcome);
        feed.mirrorChanged(service);
    }

    private void hueSnapshot() {
        MirrorKit.snapshot(mirrors.get(ServiceName.HUE), "run1",
            Map.of("bridge/home", new HueHomeView(true), "rooms/lounge", LIT));
    }

    @Test
    void startOffersTheLinksTheSyncTimeAndAnEmptyErrorAtOnce() {
        feed.start();

        assertThat(offers).hasSize(1);
        assertThat(offers.getFirst()).containsEntry("hue_link", "offline").containsEntry("sonos_link", "offline")
            .containsEntry("deck_sync_ts", now()).containsEntry("deck_last_error", "")
            .doesNotContainKeys("hue_sync_ts", "sonos_sync_ts", "hue_online");
    }

    @Test
    void startingTwiceFails() {
        feed.start();

        assertThatThrownBy(feed::start).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aServiceWithNoSnapshotYetOffersOnlyItsLinkAndTheError() {
        feed.mirrorChanged(ServiceName.HUE);

        assertThat(offers).hasSize(1);
        assertThat(offers.getFirst()).containsOnlyKeys("hue_link", "sonos_link", "deck_last_error");
    }

    @Test
    void aChangedMirrorOffersItsServicesVariablesAndNotTheOthers() {
        hueSnapshot();

        feed.mirrorChanged(ServiceName.HUE);

        assertThat(offers.getFirst()).containsEntry("hue_online", "1").containsEntry("hue_room_lounge_on", "1")
            .containsEntry("hue_room_lounge_brightness", "40")
            .doesNotContainKeys("sonos_online", "sonos_room_lounge_online");
    }

    @Test
    void theSonosMirrorIsProjectedThroughTheSonosProjection() {
        MirrorKit.snapshot(mirrors.get(ServiceName.SONOS), "run1", Map.of("household/home",
            new SonosHomeView(true)));

        feed.mirrorChanged(ServiceName.SONOS);

        assertThat(offers.getFirst()).containsEntry("sonos_online", "1")
            .containsEntry("sonos_room_lounge_online", "0").doesNotContainKey("hue_online");
    }

    @Test
    void aStreamBecomingFreshHasItsSyncTimePushedAtOnceAndOnlyThen() {
        links.put(ServiceName.HUE, LinkState.OK);

        feed.tick();
        feed.tick();
        links.put(ServiceName.HUE, LinkState.STALE);
        feed.tick();
        links.put(ServiceName.HUE, LinkState.OK);
        feed.tick();

        assertThat(offered("hue_sync_ts")).as("on the first tick it is ok and again after it was stale")
            .containsExactly(now(), now());
        assertThat(offered("hue_link")).containsExactly("ok", "ok", "stale", "ok");
    }

    @Test
    void aResumedStreamIsFreshAtItsFirstTickEvenWithNoMirrorChange() {
        feed.start();
        links.put(ServiceName.SONOS, LinkState.SYNCING);
        scheduler.advance(Duration.ofSeconds(1));
        scheduler.advance(Duration.ofSeconds(3));
        links.put(ServiceName.SONOS, LinkState.OK);

        scheduler.advance(Duration.ofSeconds(1));

        assertThat(last("sonos_sync_ts")).isEqualTo(now());
        assertThat(last("sonos_link")).isEqualTo("ok");
    }

    @Test
    void aSnapshotThatMakesTheStreamFreshPushesItsSyncTimeInTheSameOffer() {
        hueSnapshot();
        links.put(ServiceName.HUE, LinkState.OK);

        feed.mirrorChanged(ServiceName.HUE);

        assertThat(offers.getFirst()).containsEntry("hue_sync_ts", now()).containsEntry("hue_link", "ok")
            .containsEntry("hue_online", "1");
    }

    @Test
    void theLinkIsOfferedAsItIsEveryTimeSoACompanionThatLostItGetsItBack() {
        feed.start();
        links.put(ServiceName.HUE, LinkState.STALE);

        scheduler.advance(Duration.ofSeconds(1));

        assertThat(last("hue_link")).isEqualTo("stale");
        assertThat(offered("hue_sync_ts")).isEmpty();
    }

    @Test
    void theSyncTimeOfADownStreamIsNeverAdvanced() {
        feed.start();
        links.put(ServiceName.HUE, LinkState.OFFLINE);

        scheduler.advance(Duration.ofSeconds(30));

        assertThat(offered("hue_sync_ts")).isEmpty();
        assertThat(offered("deck_sync_ts")).hasSize(3);
    }

    @Test
    void theSyncTickPushesTheDeckTimeEveryPeriodAndTheFreshStreamsToo() {
        feed.start();
        links.put(ServiceName.SONOS, LinkState.OK);

        scheduler.advance(Duration.ofSeconds(14));
        assertThat(offered("deck_sync_ts")).as("not yet at 14 s").hasSize(1);
        scheduler.advance(Duration.ofSeconds(1));

        assertThat(offered("deck_sync_ts")).hasSize(2);
        assertThat(last("deck_sync_ts")).isEqualTo(now());
        assertThat(offered("sonos_sync_ts")).as("once on becoming fresh, once on the tick").hasSize(2);
        assertThat(offered("hue_sync_ts")).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(longs = {3_600, -3_600})
    void aStepOfTheWallClockMovesNeitherTheSyncTickNorTheLinkTickButTheTimeItWrites(long step) {
        feed.start();
        scheduler.advance(Duration.ofSeconds(10));
        clock.jumpTo(clock.instant().plusSeconds(step));

        scheduler.advance(Duration.ofSeconds(4));
        assertThat(offered("deck_sync_ts")).as("14 s on the ticker is not yet the period").hasSize(1);
        scheduler.advance(Duration.ofSeconds(1));

        assertThat(offered("deck_sync_ts")).hasSize(2);
        assertThat(last("deck_sync_ts")).as("the value is the wall clock's time of day").isEqualTo(now());
        assertThat(offered("hue_link")).as("one link tick a second: the start and fifteen ticks").hasSize(16);
    }

    @Test
    void anErrorOfTheDecksOwnShowsForTenSecondsThenClears() {
        feed.start();
        fail(ServiceName.HUE, failure("playpause", "failed", clock.instant().minusSeconds(3)));
        assertThat(last("deck_last_error")).isEqualTo("lounge playpause: device-offline");

        scheduler.advance(Duration.ofSeconds(9));
        assertThat(last("deck_last_error")).as("still there at 9 s").isEqualTo("lounge playpause: device-offline");
        scheduler.advance(Duration.ofSeconds(1));

        assertThat(last("deck_last_error")).as("cleared at 10 s").isEmpty();
    }

    @Test
    void aCommandDroppedAsStaleShowsStale() {
        fail(ServiceName.HUE, new CommandOutcome("rooms/lounge", "toggle", "dropped_stale", null, "deck",
            clock.instant()));

        assertThat(last("deck_last_error")).isEqualTo("lounge toggle: stale");
    }

    @Test
    void aFailureThatEndedElevenSecondsAgoIsAReplayAndNeverShows() {
        fail(ServiceName.HUE, failure("playpause", "failed", clock.instant().minusSeconds(11)));

        assertThat(last("deck_last_error")).isEmpty();
    }

    @Test
    void aFailureThatEndedExactlyTenSecondsAgoStillShows() {
        fail(ServiceName.HUE, failure("playpause", "failed", clock.instant().minusSeconds(10)));

        assertThat(last("deck_last_error")).isEqualTo("lounge playpause: device-offline");
    }

    @Test
    void aFailureThatEndedAMillisecondTooLongAgoDoesNotShow() {
        fail(ServiceName.HUE, failure("playpause", "failed", clock.instant().minusSeconds(10).minusMillis(1)));

        assertThat(last("deck_last_error")).isEmpty();
    }

    @Test
    void aFailureWithNoEndTimeNeverShows() {
        fail(ServiceName.HUE, failure("playpause", "failed", null));

        assertThat(last("deck_last_error")).isEmpty();
    }

    @Test
    void aNewerErrorReplacesTheTextAndRestartsTheTenSeconds() {
        feed.start();
        fail(ServiceName.HUE, failure("playpause", "failed", clock.instant()));
        scheduler.advance(Duration.ofSeconds(6));
        fail(ServiceName.HUE, failure("next", "failed", clock.instant()));
        assertThat(last("deck_last_error")).isEqualTo("lounge next: device-offline");

        scheduler.advance(Duration.ofSeconds(4));
        assertThat(last("deck_last_error")).as("the first error's ten seconds are over, the second's are not")
            .isEqualTo("lounge next: device-offline");
        scheduler.advance(Duration.ofSeconds(5));
        assertThat(last("deck_last_error")).as("one second short of the second's ten")
            .isEqualTo("lounge next: device-offline");
        scheduler.advance(Duration.ofSeconds(1));

        assertThat(last("deck_last_error")).isEmpty();
    }

    @Test
    void theNewestFailureOfEitherServiceWins() {
        fail(ServiceName.HUE, failure("toggle", "failed", clock.instant().minusSeconds(5)));
        fail(ServiceName.SONOS, failure("playpause", "failed", clock.instant().minusSeconds(1)));

        assertThat(last("deck_last_error")).isEqualTo("lounge playpause: device-offline");
    }

    @Test
    void theNewestFailureWinsWhenTheFirstServiceHoldsIt() {
        fail(ServiceName.HUE, failure("toggle", "failed", clock.instant().minusSeconds(1)));
        fail(ServiceName.SONOS, failure("playpause", "failed", clock.instant().minusSeconds(5)));

        assertThat(last("deck_last_error")).isEqualTo("lounge toggle: device-offline");
    }

    @Test
    void anOlderFailureOfTheOtherServiceDoesNotReplaceTheNewestOne() {
        fail(ServiceName.SONOS, failure("playpause", "failed", clock.instant().minusSeconds(1)));
        fail(ServiceName.HUE, failure("toggle", "failed", clock.instant().minusSeconds(5)));

        assertThat(last("deck_last_error")).isEqualTo("lounge playpause: device-offline");
    }

    @Test
    void anErrorThatHasClearedIsNeverShownAgainWhateverTheMirrorStillHolds() {
        feed.start();
        fail(ServiceName.HUE, failure("playpause", "failed", clock.instant()));
        scheduler.advance(Duration.ofSeconds(10));
        clock.jumpTo(clock.instant().minusSeconds(7_200));

        feed.mirrorChanged(ServiceName.HUE);
        scheduler.advance(Duration.ofSeconds(5));

        String shape = offered("deck_last_error").stream().map(text -> text.isEmpty() ? "-" : "X")
            .collect(Collectors.joining());
        assertThat(shape).as("empty, shown, then empty for good").matches("-*X+-+");
    }

    @ParameterizedTest
    @ValueSource(longs = {3_600, -3_600})
    void aStepOfTheWallClockDoesNotChangeHowLongAnErrorStays(long step) {
        feed.start();
        fail(ServiceName.HUE, failure("playpause", "failed", clock.instant()));
        clock.jumpTo(clock.instant().plusSeconds(step));

        scheduler.advance(Duration.ofSeconds(9));
        assertThat(last("deck_last_error")).as("still there after 9 s of ticker time")
            .isEqualTo("lounge playpause: device-offline");
        scheduler.advance(Duration.ofSeconds(1));

        assertThat(last("deck_last_error")).isEmpty();
    }

    @Test
    void stoppingCancelsEveryTick() {
        feed.start();
        fail(ServiceName.HUE, failure("playpause", "failed", clock.instant()));
        scheduler.advance(Duration.ofSeconds(1));
        assertThat(last("deck_last_error")).as("the error is showing, so its clear timer is pending").isNotEmpty();
        feed.stop();
        assertThat(scheduler.pendingTasks()).as("the clear timer is cancelled, not merely ignored").isZero();
        int before = offers.size();

        scheduler.advance(Duration.ofMinutes(2));

        assertThat(offers).hasSize(before);
        assertThat(scheduler.pendingTasks()).isZero();
    }

    @Test
    void stoppingAFeedThatNeverStartedIsHarmless() {
        feed.stop();

        assertThat(offers).isEmpty();
    }

    @Test
    void theShutdownValuesAreOnlyTheLinksSetToOffline() {
        assertThat(feed.shutdownValues()).containsExactly(Map.entry("hue_link", "offline"),
            Map.entry("sonos_link", "offline"));
    }

    @Test
    void everyNameOfferedIsOneOfTheLayoutsVariables() {
        hueSnapshot();
        MirrorKit.snapshot(mirrors.get(ServiceName.SONOS), "run1", Map.of());
        fail(ServiceName.HUE, failure("playpause", "failed", clock.instant()));
        links.put(ServiceName.HUE, LinkState.OK);
        links.put(ServiceName.SONOS, LinkState.OK);
        feed.start();
        feed.mirrorChanged(ServiceName.HUE);
        feed.mirrorChanged(ServiceName.SONOS);
        scheduler.advance(Duration.ofSeconds(15));

        List<String> allowed = VariableNames.all(Layouts.sample());

        assertThat(offers).allSatisfy(offer -> assertThat(offer.keySet()).isSubsetOf(allowed));
        assertThat(offers.stream().flatMap(offer -> offer.keySet().stream()).distinct().toList())
            .as("every variable is offered at some point").containsExactlyInAnyOrderElementsOf(allowed);
    }

    private void assertTheLockIsFree() throws InterruptedException {
        Thread other = new Thread(feed::tick, "other-caller");
        other.start();
        other.join(TestPatience.NETWORK_SECONDS * 1_000L);
        assertThat(other.isAlive()).as("another thread could take the feed's lock").isFalse();
    }

    @Test
    void everyEntryPointReleasesTheLockItTakes() throws InterruptedException {
        feed.start();
        assertTheLockIsFree();
        feed.mirrorChanged(ServiceName.HUE);
        assertTheLockIsFree();
        feed.tick();
        assertTheLockIsFree();
        feed.syncTick();
        assertTheLockIsFree();
        feed.stop();
        assertTheLockIsFree();
    }

    @Test
    void theSyncTickCalledDirectlyOffersTheDeckTimeAndTheFreshStreams() {
        links.put(ServiceName.HUE, LinkState.OK);

        feed.syncTick();

        assertThat(offers).hasSize(1);
        assertThat(offers.getFirst()).containsOnlyKeys("deck_sync_ts", "hue_sync_ts");
    }

    @Test
    void aNewerErrorCancelsTheOlderClearTimerSoOnlyOneRemains() {
        feed.start();
        fail(ServiceName.HUE, failure("playpause", "failed", clock.instant()));
        assertThat(scheduler.pendingTasks()).as("two ticks and one clear").isEqualTo(3);

        fail(ServiceName.HUE, failure("next", "failed", clock.instant()));

        assertThat(scheduler.pendingTasks()).isEqualTo(3);
    }

    @Test
    void afterAStopANewErrorIsNotShownAndNoTimerIsScheduled() {
        feed.start();
        feed.stop();
        int before = offers.size();

        fail(ServiceName.HUE, failure("playpause", "failed", clock.instant()));
        feed.tick();
        feed.syncTick();

        assertThat(offers).hasSize(before);
        assertThat(scheduler.pendingTasks()).isZero();
    }
}
