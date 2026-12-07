package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.upnp.link.SubHarness.KEY;
import static org.gregochr.home.sonos.upnp.link.SubHarness.PATH;
import static org.gregochr.home.sonos.upnp.link.SubHarness.event;
import static org.gregochr.home.sonos.upnp.link.SubHarness.granted;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;

import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.FakeSpeaker.Answer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The happy paths of the subscription state table: subscribe, deliver, renew. */
class SubscriptionManagerTest {

    private static final String SID_1 = "uuid:FAKE-SID-1";
    private static final String SID_2 = "uuid:FAKE-SID-2";

    private SubHarness h;

    @BeforeEach
    void start() {
        h = new SubHarness(TestTimings.normal(), false);
    }

    @AfterEach
    void stop() {
        h.close();
    }

    @Test
    void nothingHappensWhileEventingIsOff() {
        h.callbackBase = Optional.empty();
        h.ensure();
        assertThat(h.speaker.requests()).isEmpty();
        assertThat(h.manager.activeCount()).isZero();
    }

    @Test
    void aSubscribeCarriesAFreshRandomTokenInTheCallbackPath() {
        h.grant(SID_1, 1800);
        h.ensure();
        assertThat(h.seen("SUBSCRIBE")).hasSize(1);
        String token = h.token(0);
        assertThat(token).matches("[0-9a-f]{32}");
        assertThat(h.seen("SUBSCRIBE").get(0).headers().get("callback"))
            .isEqualTo("<" + SubHarness.BASE + "/notify/" + token + ">");
    }

    @Test
    void aGrantedSubscriptionIsActiveAndFindableByItsToken() {
        h.grant(SID_1, 1800);
        h.ensure();
        TokenInfo info = h.manager.lookup(h.token(0)).orElseThrow();
        assertThat(info).isEqualTo(new TokenInfo(KEY, h.address(), SID_1));
        assertThat(h.manager.activeCount()).isEqualTo(1);
        assertThat(h.health.status(SubHarness.PLAYER).online()).isTrue();
        assertThat(h.manager.lookup("not-a-token")).isEmpty();
    }

    @Test
    void aBurstOfEnsuresSendsOnlyOneSubscribe() {
        h.grant(SID_1, 1800);
        for (int i = 0; i < 20; i++) {
            h.ensure();
        }
        assertThat(h.seen("SUBSCRIBE")).hasSize(1);
    }

    @Test
    void aChangedBootSequenceDropsTheOldEntryWithoutUnsubscribingAndSubscribesAgain() {
        h.grant(SID_1, 1800);
        h.ensure();
        h.manager.ensure(KEY, h.address(), 2);
        assertThat(h.seen("SUBSCRIBE")).hasSize(2);
        assertThat(h.seen("UNSUBSCRIBE")).isEmpty();
        assertThat(h.manager.lookup(h.token(0))).isEmpty();
        assertThat(h.manager.lookup(h.token(1))).isPresent();
    }

    @Test
    void aChangedAddressDropsTheOldEntryAndSubscribesAtTheNewOne() {
        h.grant(SID_1, 1800);
        h.ensure();
        try (FakeSpeaker moved = FakeSpeaker.start()) {
            moved.always(FakeSpeaker.subscribe(PATH), granted(SID_2, 1800));
            h.manager.ensure(KEY, moved.address(), 1);
            assertThat(moved.requests()).hasSize(1);
            assertThat(h.manager.lookup(h.token(0))).isEmpty();
        }
    }

    @Test
    void deliveredEventsReachTheSinkInOrder() {
        h.grant(SID_1, 1800);
        h.ensure();
        String token = h.token(0);
        h.manager.deliver(token, event(SID_1, 0));
        h.manager.deliver(token, event(SID_1, 1));
        assertThat(h.sink().applied).containsExactly(0L, 1L);
    }

    @Test
    void anEventForAnUnknownTokenIsIgnored() {
        h.manager.deliver("no-such-token", event(SID_1, 0));
        assertThat(h.sink().applied).isEmpty();
    }

    @Test
    void renewalHappensAtEightyPercentOfTheLease() {
        h.grant(SID_1, 1800);
        h.ensure();
        h.manager.deliver(h.token(0), event(SID_1, 0));
        h.scheduler.advance(Duration.ofSeconds(1439));
        assertThat(h.seen("SUBSCRIBE")).hasSize(1);
        h.scheduler.advance(Duration.ofSeconds(1));
        assertThat(h.seen("SUBSCRIBE")).hasSize(2);
        assertThat(h.seen("SUBSCRIBE").get(1).headers()).containsEntry("sid", SID_1).doesNotContainKey("callback");
    }

    @Test
    void aRenewalGrantedWithTheSameSidKeepsTheSequenceAndSchedulesTheNext() {
        h.grant(SID_1, 1800);
        h.ensure();
        String token = h.token(0);
        h.manager.deliver(token, event(SID_1, 0));
        h.scheduler.advance(Duration.ofSeconds(1440));
        h.manager.deliver(token, event(SID_1, 1));
        assertThat(h.sink().applied).containsExactly(0L, 1L);
        assertThat(h.fullReads).isEmpty();
        assertThat(h.manager.activeCount()).isEqualTo(1);
        h.scheduler.advance(Duration.ofSeconds(1439));
        assertThat(h.seen("SUBSCRIBE")).hasSize(2);
        h.scheduler.advance(Duration.ofSeconds(1));
        assertThat(h.seen("SUBSCRIBE")).hasSize(3);
        assertThat(h.manager.lookup(token)).isPresent();
    }

    @Test
    void aRenewalThatGrantsADifferentSidAdoptsItAndReadsInFull() {
        h.speaker.once(FakeSpeaker.subscribe(PATH), granted(SID_1, 1800));
        h.speaker.once(FakeSpeaker.subscribe(PATH), granted(SID_2, 1800));
        h.ensure();
        String token = h.token(0);
        h.manager.deliver(token, event(SID_1, 0));
        h.manager.deliver(token, event(SID_1, 1));
        h.scheduler.advance(Duration.ofSeconds(1440));
        assertThat(h.fullReads).containsExactly(KEY);
        assertThat(h.manager.lookup(token).orElseThrow().sid()).isEqualTo(SID_2);
        h.manager.deliver(token, event(SID_2, 0));
        assertThat(h.sink().applied).containsExactly(0L, 1L, 0L);
    }

    @Test
    void aRenewalAnswered412SubscribesAgainWithANewTokenAndUnsubscribesNothing() {
        h.speaker.once(FakeSpeaker.subscribe(PATH), granted(SID_1, 1800));
        h.speaker.once(FakeSpeaker.subscribe(PATH), new Answer(412, "", Map.of()));
        h.speaker.once(FakeSpeaker.subscribe(PATH), granted(SID_2, 1800));
        h.ensure();
        h.manager.deliver(h.token(0), event(SID_1, 0));
        h.scheduler.advance(Duration.ofSeconds(1440));
        assertThat(h.seen("SUBSCRIBE")).hasSize(3);
        assertThat(h.token(1)).isNotEqualTo(h.token(0));
        assertThat(h.manager.lookup(h.token(0))).isEmpty();
        assertThat(h.manager.lookup(h.token(1)).orElseThrow().sid()).isEqualTo(SID_2);
        assertThat(h.seen("UNSUBSCRIBE")).isEmpty();
    }

    @Test
    void theLeaseTheSpeakerGrantsSetsTheRenewalTime() {
        h.grant(SID_1, 100);
        h.ensure();
        h.manager.deliver(h.token(0), event(SID_1, 0));
        h.scheduler.advance(Duration.ofSeconds(79));
        assertThat(h.seen("SUBSCRIBE")).hasSize(1);
        h.scheduler.advance(Duration.ofSeconds(1));
        assertThat(h.seen("SUBSCRIBE")).hasSize(2);
    }

    @Test
    void syncDropsWhatIsNoLongerWantedOrHasMovedAndEnsuresWhatIsOnline() {
        h.grant(SID_1, 1800);
        LinkKey other = new LinkKey(FakeIds.player(2), EventService.AV_TRANSPORT);
        InetSocketAddress address = h.address();
        h.manager.sync(Map.of(KEY, new SubscriptionManager.Want(address, 1), other,
            new SubscriptionManager.Want(address, 1)), java.util.Set.of(KEY));
        assertThat(h.seen("SUBSCRIBE")).hasSize(1);
        assertThat(h.manager.lookup(h.token(0))).isPresent();
        // The same wish again changes nothing.
        h.manager.sync(Map.of(KEY, new SubscriptionManager.Want(address, 1)), java.util.Set.of(KEY));
        assertThat(h.seen("SUBSCRIBE")).hasSize(1);
        // A new boot sequence drops the entry and subscribes again.
        h.manager.sync(Map.of(KEY, new SubscriptionManager.Want(address, 2)), java.util.Set.of(KEY));
        assertThat(h.seen("SUBSCRIBE")).hasSize(2);
        // A player that is not online is left alone, but one that is not wanted is dropped, with no UNSUBSCRIBE.
        h.manager.sync(Map.of(), java.util.Set.of());
        assertThat(h.manager.lookup(h.token(1))).isEmpty();
        assertThat(h.manager.activeCount()).isZero();
        assertThat(h.seen("UNSUBSCRIBE")).isEmpty();
    }

    @Test
    void syncDropsAnEntryWhoseAddressMoved() {
        h.grant(SID_1, 1800);
        h.ensure();
        h.manager.sync(Map.of(KEY, new SubscriptionManager.Want(new InetSocketAddress(h.address().getAddress(), 1),
            1)), java.util.Set.of());
        assertThat(h.manager.lookup(h.token(0))).isEmpty();
    }

    @Test
    void anEntryWhoseLeaseRanOutIsSweptAndSubscribedAgain() {
        h.grant(SID_1, 60);
        h.ensure();
        h.clock.advance(Duration.ofSeconds(59));
        h.manager.sweep();
        assertThat(h.seen("SUBSCRIBE")).hasSize(1);
        h.clock.advance(Duration.ofSeconds(1));
        h.manager.sweep();
        assertThat(h.seen("SUBSCRIBE")).hasSize(2);
        assertThat(h.manager.lookup(h.token(0))).isEmpty();
    }

    @Test
    void sweepingWhenNothingHasExpiredDoesNothing() {
        h.grant(SID_1, 1800);
        h.ensure();
        h.manager.sweep();
        assertThat(h.seen("SUBSCRIBE")).hasSize(1);
    }

    @Test
    void theFirstEventClearsTheWaitForIt() {
        h.grant(SID_1, 1800);
        h.ensure();
        h.manager.deliver(h.token(0), event(SID_1, 0));
        h.scheduler.advance(Duration.ofSeconds(10));
        assertThat(h.fullReads).isEmpty();
        assertThat(h.manager.anySilent()).isFalse();
        assertThat(h.silenceChanges.get()).isZero();
    }
}
