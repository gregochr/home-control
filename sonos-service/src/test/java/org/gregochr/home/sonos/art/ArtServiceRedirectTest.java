package org.gregochr.home.sonos.art;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Set;

import org.gregochr.home.sonos.device.ArtResult;
import org.gregochr.home.sonos.device.ArtRules;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteType;
import org.gregochr.home.sonos.device.Fetched;
import org.gregochr.home.sonos.device.OutsideHost;
import org.gregochr.home.sonos.device.OutsideMode;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;

/** One checked redirect (ADR-0034) through the art service: what is cached, and under which rules it is followed. */
class ArtServiceRedirectTest {

    private static final String FIRST = "first.example.com";
    private static final String SECOND = "second.example.com";
    private static final String TARGET = "target.example.com";
    private static final String TO_TARGET = "https://target.example.com/cover.jpg?t=1";

    private static Favourite favourite(int number, String host) {
        return new Favourite("FV:" + number, "Radio " + number, FavouriteType.INSTANT_PLAY, "x-test:fv" + number,
            "<DIDL/>", "object.item", null, "https://" + host + "/art.png");
    }

    private static List<String> keys(ArtRig rig) {
        return rig.states.catalogue().favourites().stream().map(entry -> entry.key().value()).toList();
    }

    @Test
    void twoFavouritesThatRedirectToOneTargetAreCachedEachUnderItsOwnFirstHost() {
        ArtRig rig = new ArtRig(ArtRig.limits(), Topologies.of(1, 1));
        rig.states.favouritesLoaded(List.of(favourite(1, FIRST), favourite(2, SECOND)));
        List<String> keys = keys(rig);
        rig.outside.movesTo(FIRST, TO_TARGET);
        rig.outside.movesTo(SECOND, TO_TARGET);
        rig.outside.sequence(TARGET, new ArtResult.NotFound());
        rig.outside.of(TARGET, ArtRig.PNG);

        assertThat(rig.art.favourite(keys.get(0), ArtRig.ANY)).as("its target answered not found")
            .isNotInstanceOf(ArtOutcome.Served.class);
        assertThat(rig.art.favourite(keys.get(1), ArtRig.ANY)).as("the same target answers an image now")
            .isInstanceOf(ArtOutcome.Served.class);
        assertThat(rig.art.favourite(keys.get(0), ArtRig.ANY)).as("the first one's answer is its own, cached")
            .isNotInstanceOf(ArtOutcome.Served.class);
        assertThat(rig.art.favourite(keys.get(1), ArtRig.ANY)).isInstanceOf(ArtOutcome.Served.class);

        assertThat(rig.outside.fetches(TARGET)).as("one fetch each, neither repeated").isEqualTo(2);
        assertThat(rig.outside.fetches(FIRST)).isEqualTo(1);
        assertThat(rig.outside.fetches(SECOND)).isEqualTo(1);
    }

    @Test
    void aRefusedRedirectIsCachedUnderTheFirstHostAndAskedAgainOnlyAfterItsTimeToLive() {
        ArtRig rig = new ArtRig(ArtRig.limits(), Topologies.of(1, 1));
        String key = rig.favourite("Radio", "https://" + FIRST + "/art.png");
        rig.outside.movesTo(FIRST, "http://" + TARGET + "/cover.jpg");

        assertThat(rig.art.favourite(key, ArtRig.ANY)).isNotInstanceOf(ArtOutcome.Served.class);
        assertThat(rig.art.favourite(key, ArtRig.ANY)).isNotInstanceOf(ArtOutcome.Served.class);
        assertThat(rig.outside.fetches(FIRST)).isEqualTo(1);

        rig.ticker.advance(Duration.ofSeconds(61));
        assertThat(rig.art.favourite(key, ArtRig.ANY)).isNotInstanceOf(ArtOutcome.Served.class);
        assertThat(rig.outside.fetches(FIRST)).isEqualTo(2);
        assertThat(rig.outside.lookups(TARGET)).isZero();
    }

    @Test
    void theRulesTheServiceWasGivenJudgeTheTargetNotTheDefaults() {
        ArtRules serviceRules = new ArtRules(OutsideMode.LISTED, Set.of(new OutsideHost(FIRST)));
        ArtRig rig = new ArtRig(ArtRig.limits(), Topologies.of(1, 1), ArtRules.defaults(), serviceRules);
        String key = rig.favourite("Radio", "https://" + FIRST + "/art.png");
        rig.outside.movesTo(FIRST, TO_TARGET);
        rig.outside.of(TARGET, ArtRig.PNG);

        assertThat(rig.art.favourite(key, ArtRig.ANY)).isNotInstanceOf(ArtOutcome.Served.class);

        assertThat(rig.outside.lookups(FIRST)).isEqualTo(1);
        assertThat(rig.outside.lookups(TARGET)).as("not listed, so never looked up").isZero();
    }

    @Test
    void aRedirectedArtIsServedUnderTheFavouritesOwnId() {
        ArtRig rig = new ArtRig(ArtRig.limits(), Topologies.of(1, 1));
        String key = rig.favourite("Radio", "https://" + FIRST + "/art.png");
        rig.outside.sequence(FIRST, new Fetched.Moved(TO_TARGET));
        rig.outside.of(TARGET, ArtRig.JPEG);
        String id = rig.states.catalogue().favourites().getFirst().art();

        assertThat(rig.art.favourite(key, ArtRig.ANY))
            .isEqualTo(new ArtOutcome.Served(ArtRig.JPEG.type(), ArtRig.JPEG.bytes(), id));
    }
}
