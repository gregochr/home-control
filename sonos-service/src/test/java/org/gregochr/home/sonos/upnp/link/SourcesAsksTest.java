package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.testing.FakeIds;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * A loss counted because a source cannot be vouched for may be decided by a look that is out of date by the time it is
 * counted, with the subscription live again and everything it would send already heard. So it asks for a read
 * (ADR-0045).
 */
class SourcesAsksTest {

    private final Sources sources = new Sources(new ListenerHub(Runnable::run), new TopologyCache(topology -> { }));
    private final List<LinkKey> asked = new ArrayList<>();

    @BeforeEach
    void start() {
        sources.liveness(key -> true);
        sources.asksSoon(asked::add);
    }

    private static LinkKey key(EventService service) {
        return new LinkKey(FakeIds.player(1), service);
    }

    @ParameterizedTest
    @EnumSource(EventService.class)
    void aSourceThatWasHeardIsAskedForOnceWhenItIsCountedLost(EventService service) {
        sources.lostIfHeard(key(service));
        sources.lostIfHeard(key(service));

        assertThat(asked).containsExactly(key(service));
    }

    @Test
    void aPlayerThatCannotBeHeardIsNotAsked() {
        sources.readsFrom(() -> false, player -> false);

        sources.lostIfHeard(key(EventService.AV_TRANSPORT));
        sources.lostIfHeard(key(EventService.ZONE_GROUP_TOPOLOGY));

        assertThat(asked).isEmpty();
        assertThat(sources.unheard(key(EventService.AV_TRANSPORT))).isTrue();
    }

    /** Without events nothing else would count it: a browse that failed with nobody to retry it under. */
    @Test
    void aListThatIsNotStoodByIsCountedWithoutEventingToo() {
        Sources withoutEvents = new Sources(new ListenerHub(Runnable::run), new TopologyCache(topology -> { }));
        withoutEvents.anchor(() -> Optional.of(FakeIds.player(1)));

        withoutEvents.aListIsBrowsedUnheard();

        assertThat(withoutEvents.favouritesLosses()).isEqualTo(1);
    }

    @Test
    void anotherKindOfLossIsNotAskedForHere() {
        sources.lost(key(EventService.AV_TRANSPORT));
        sources.lostIfHeard(key(EventService.AV_TRANSPORT));

        assertThat(asked).isEmpty();
    }

    /** A player's own source needs that player; the grouping and the favourites need anybody at all. */
    @Test
    void theHouseholdsSourcesAreAskedForWhileAnybodyIsLeftAndAPlayersOnlyWhileItIs() {
        sources.readsFrom(() -> true, player -> false);

        sources.lostIfHeard(key(EventService.AV_TRANSPORT));
        sources.lostIfHeard(key(EventService.ZONE_GROUP_TOPOLOGY));

        assertThat(asked).containsExactly(key(EventService.ZONE_GROUP_TOPOLOGY));
    }

    @Test
    void theNetAsksForTheHouseholdsSourcesWhileAnybodyIsLeftAndForAPlayersOnlyWhileItIs() {
        sources.anchor(() -> Optional.of(FakeIds.player(1)));
        sources.asks(asked::add);
        sources.lost(key(EventService.AV_TRANSPORT));
        sources.lost(key(EventService.ZONE_GROUP_TOPOLOGY));
        asked.clear();
        sources.readsFrom(() -> true, player -> false);

        sources.askForWhatIsLeft(key -> false);

        assertThat(asked).containsExactly(key(EventService.ZONE_GROUP_TOPOLOGY));
    }

    /** A look can find them lost with the last speaker just gone: asking then would be asking nobody. */
    @Test
    void theNetAsksForNothingOfTheHouseholdsWhileNobodyIsLeft() {
        sources.anchor(() -> Optional.of(FakeIds.player(1)));
        sources.asks(asked::add);
        sources.lost(key(EventService.ZONE_GROUP_TOPOLOGY));
        asked.clear();
        sources.readsFrom(() -> false, player -> false);

        sources.askForWhatIsLeft(key -> false);

        assertThat(asked).isEmpty();
    }
}
