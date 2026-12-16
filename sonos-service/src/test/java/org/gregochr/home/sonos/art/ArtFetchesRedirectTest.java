package org.gregochr.home.sonos.art;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.gregochr.home.sonos.art.OutsideFetchRig.HOST;
import static org.gregochr.home.sonos.art.OutsideFetchRig.OTHER;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.ArtRefusal;
import org.gregochr.home.sonos.device.ArtResult;
import org.gregochr.home.sonos.device.ArtRules;
import org.gregochr.home.sonos.device.Fetched;
import org.gregochr.home.sonos.device.OutsideArtSource;
import org.gregochr.home.sonos.device.OutsideHost;
import org.gregochr.home.sonos.device.OutsideMode;
import org.gregochr.home.sonos.testing.Ip;
import org.gregochr.home.sonos.testing.LogCapture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** One checked redirect (ADR-0034): when it is followed, what is checked from scratch, and every way it is refused. */
class ArtFetchesRedirectTest {

    private static final String TARGET = "https://other.example.com/p.jpg?t=1";

    private final OutsideFetchRig rig = new OutsideFetchRig();

    @AfterEach
    void stop() {
        rig.stop();
    }

    private ArtAnswer load(ArtFetches fetches) {
        return rig.load(fetches, HOST);
    }

    private void assertIdle(ArtFetches fetches) {
        assertThat(fetches.sourcesHeld()).as("per-host slots").isZero();
        assertThat(fetches.slotWaiters()).as("waiters").isZero();
        assertThat(fetches.globalHeld()).as("global slots").isZero();
        assertThat(fetches.outsideHeld()).as("outside slots").isZero();
    }

    @Test
    void aRedirectToAnotherHostIsFollowedAndTheImageThereIsTheAnswer() {
        rig.outside.movesTo(HOST, TARGET);
        rig.outside.of(OTHER, ArtRig.PNG);
        rig.outside.resolves(OTHER, new OutsideArtSource.Resolution.Pinned(Ip.v4(8, 8, 4, 4)));
        ArtFetches fetches = rig.fetches(16, 4);

        assertThat(load(fetches)).isEqualTo(new ArtAnswer.Image(ArtRig.PNG));

        assertThat(rig.outside.events()).containsExactly("resolve:" + HOST, "fetch:" + HOST, "resolve:" + OTHER,
            "fetch:" + OTHER);
        assertThat(rig.outside.paths()).containsExactly("/a.png", "/p.jpg?t=1");
        assertThat(rig.outside.pinnedAddresses()).containsExactly(Ip.doc(10), Ip.v4(8, 8, 4, 4));
        assertIdle(fetches);
    }

    @Test
    void aRelativeLocationMeansTheSameHostAndIsLookedUpAgain() {
        rig.outside.sequence(HOST, new Fetched.Moved("/next.jpg?t=2"), new Fetched.Done(ArtRig.PNG));
        ArtFetches fetches = rig.fetches(16, 4);

        assertThat(load(fetches)).isEqualTo(new ArtAnswer.Image(ArtRig.PNG));

        assertThat(rig.outside.lookups(HOST)).isEqualTo(2);
        assertThat(rig.outside.fetches(HOST)).isEqualTo(2);
        assertThat(rig.outside.paths()).containsExactly("/a.png", "/next.jpg?t=2");
        assertIdle(fetches);
    }

    @Test
    void bothHopsRunUnderTheOneDeadlineTheCallerGave() {
        rig.outside.movesTo(HOST, TARGET);
        rig.outside.of(OTHER, ArtRig.PNG);
        Deadline given = rig.deadline();

        rig.fetches(16, 4).loadOutside(OutsideFetchRig.target(HOST), given);

        assertThat(rig.outside.deadlines()).hasSize(2).allSatisfy(seen -> assertThat(seen).isSameAs(given));
    }

    @Test
    void theSecondHopLooksUpAndTakesItsSlotsWithNothingHeldFromTheFirst() {
        ArtFetches fetches = rig.fetches(16, 4);
        List<String> held = new ArrayList<>();
        rig.outside.movesTo(HOST, TARGET);
        rig.outside.of(OTHER, ArtRig.PNG);
        rig.outside.onResolve(host -> held.add("resolve:" + host + ":" + fetches.sourcesHeld() + fetches.outsideHeld()
            + fetches.globalHeld()));
        rig.outside.onFetch(host -> held.add("fetch:" + host + ":" + fetches.sourcesHeld() + fetches.outsideHeld()
            + fetches.globalHeld()));

        load(fetches);

        assertThat(held).containsExactly("resolve:" + HOST + ":000", "fetch:" + HOST + ":111",
            "resolve:" + OTHER + ":000", "fetch:" + OTHER + ":111");
    }

    @Test
    void aFollowedFetchSpendsTwoTokensAndASingleTokenIsSpentByAnUnredirectedOne() {
        ArtFetches fetches = rig.fetches(16, 4, 3);
        rig.outside.sequence(HOST, new Fetched.Moved("/next.jpg"), new Fetched.Done(ArtRig.PNG),
            new Fetched.Done(ArtRig.PNG));

        assertThat(load(fetches)).isInstanceOf(ArtAnswer.Image.class);
        assertThat(load(fetches)).as("the third token").isInstanceOf(ArtAnswer.Image.class);
        assertThat(load(fetches)).as("none left").isEqualTo(ArtAnswer.BUSY);

        assertThat(rig.outside.fetches(HOST)).isEqualTo(3);
    }

    @Test
    void withOneTokenLeftTheRedirectIsBusyWithNoSecondLookup() {
        ArtFetches fetches = rig.fetches(16, 4, 1);
        rig.outside.movesTo(HOST, TARGET);
        rig.outside.of(OTHER, ArtRig.PNG);

        assertThat(load(fetches)).isEqualTo(ArtAnswer.BUSY);

        assertThat(rig.outside.lookups(OTHER)).isZero();
        assertThat(rig.outside.fetches(OTHER)).isZero();
        assertIdle(fetches);
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://other.example.com/x", "https://other.example.com:8443/x",
        "https://user@other.example.com/x", "https://user:pw@other.example.com/x", "https://127.0.0.1/x",
        "https://[::1]/x", "https://2130706433/x", "https://0x7f.0x1/x", "https://localhost/x",
        "https://printer.local/x", "https://other.example.com/x#frag", "/x#frag", "../x", "/a/../x", "%2e%2e/x",
        "https://other.example.com/a%2Fb", "?q", "", "/a\\b", "/a\tb", "/a b", "//h:443@other.example.com/x",
        "https:/x", "https:x", "https:", "//%65vil.example.com/x", "https://café.example.com/x",
        "//hüst.example.com/x", "//[::1", "//a b/x", "http://127.0.0.1:1400/getaa?s=1&u=x",
        "ftp://other.example.com/x"})
    void aLocationThatBreaksARuleIsNoArtAndNothingMoreIsLookedUpOrFetched(String location) {
        ArtFetches fetches = rig.fetches(16, 4);
        rig.outside.movesTo(HOST, location);
        rig.outside.of(OTHER, ArtRig.PNG);

        assertThat(load(fetches)).isEqualTo(ArtAnswer.NO_ART);

        assertThat(rig.outside.events()).containsExactly("resolve:" + HOST, "fetch:" + HOST);
        assertIdle(fetches);
    }

    @Test
    void aLocationOverTheLengthLimitsIsNoArtWhetherTheRawOrTheResolvedLengthIsOver() {
        ArtFetches fetches = rig.fetches(16, 4, 600);
        rig.outside.movesTo(HOST, "/" + "a".repeat(2_048));
        assertThat(load(fetches)).as("over the path limit once resolved").isEqualTo(ArtAnswer.NO_ART);
        rig.outside.movesTo(HOST, "/" + "a".repeat(2_400));
        assertThat(load(fetches)).as("over the raw limit").isEqualTo(ArtAnswer.NO_ART);

        assertThat(rig.outside.fetches(HOST)).isEqualTo(2);
        assertThat(rig.outside.lookups(HOST)).isEqualTo(2);
    }

    @Test
    void aSpeakerShapedLocationIsOnlyEverAPathOnTheSameOutsideHostNeverASpeakerFetch() {
        ArtFetches fetches = rig.fetches(16, 4);
        rig.outside.sequence(HOST, new Fetched.Moved("/getaa?s=1"), new Fetched.Done(ArtRig.PNG));

        assertThat(load(fetches)).isEqualTo(new ArtAnswer.Image(ArtRig.PNG));

        assertThat(rig.outside.paths()).containsExactly("/a.png", "/getaa?s=1");
        assertThat(rig.sonos.art().paths()).isEmpty();
    }

    @Test
    void aTargetThatResolvesToAnAddressThatMayNotBeUsedIsNoArtAndNothingIsFetchedFromIt() {
        ArtFetches fetches = rig.fetches(16, 4);
        rig.outside.movesTo(HOST, TARGET);
        rig.outside.resolves(OTHER, new OutsideArtSource.Resolution.Failed(new ArtResult.Refused(ArtRefusal.ADDRESS)));

        assertThat(load(fetches)).isEqualTo(ArtAnswer.NO_ART);

        assertThat(rig.outside.lookups(OTHER)).isEqualTo(1);
        assertThat(rig.outside.fetches(OTHER)).isZero();
        assertIdle(fetches);
    }

    @Test
    void aNameThatWasPublicAtTheFirstHopAndIsPrivateAtTheSecondIsJudgedAgain() {
        ArtFetches fetches = rig.fetches(16, 4);
        rig.outside.movesTo(HOST, "/again.jpg");
        rig.outside.onFetch(host -> rig.outside.resolves(HOST,
            new OutsideArtSource.Resolution.Failed(new ArtResult.Refused(ArtRefusal.ADDRESS))));

        assertThat(load(fetches)).isEqualTo(ArtAnswer.NO_ART);

        assertThat(rig.outside.lookups(HOST)).isEqualTo(2);
        assertThat(rig.outside.fetches(HOST)).as("no second connection").isEqualTo(1);
        assertIdle(fetches);
    }

    @Test
    void everyFailureOfTheTargetsLookupIsItsOwnAnswerAndLeavesNothingHeld() {
        ArtFetches fetches = rig.fetches(16, 4, 600);
        rig.outside.movesTo(HOST, TARGET);
        rig.outside.resolves(OTHER, new OutsideArtSource.Resolution.Failed(new ArtResult.Busy()));
        assertThat(load(fetches)).isEqualTo(ArtAnswer.BUSY);
        rig.outside.resolves(OTHER, new OutsideArtSource.Resolution.Failed(new ArtResult.TimedOut()));
        assertThat(load(fetches)).isEqualTo(ArtAnswer.TIMED_OUT);
        rig.outside.resolves(OTHER, new OutsideArtSource.Resolution.Failed(new ArtResult.Interrupted()));
        assertThat(load(fetches)).isEqualTo(ArtAnswer.BUSY);

        assertThat(rig.outside.fetches(OTHER)).isZero();
        assertIdle(fetches);
    }

    @Test
    void inListedModeTheTargetMustBeListedTooEvenWhenTheFirstHostIs() {
        rig.rules = new ArtRules(OutsideMode.LISTED, Set.of(new OutsideHost(HOST)));
        ArtFetches fetches = rig.fetches(16, 4);
        rig.outside.movesTo(HOST, TARGET);
        rig.outside.of(OTHER, ArtRig.PNG);

        assertThat(load(fetches)).isEqualTo(ArtAnswer.NO_ART);

        assertThat(rig.outside.lookups(OTHER)).isZero();
        assertIdle(fetches);
    }

    @Test
    void inListedModeAListedTargetIsFollowed() {
        rig.rules = new ArtRules(OutsideMode.LISTED, Set.of(new OutsideHost(HOST), new OutsideHost(OTHER)));
        ArtFetches fetches = rig.fetches(16, 4);
        rig.outside.movesTo(HOST, TARGET);
        rig.outside.of(OTHER, ArtRig.PNG);

        assertThat(load(fetches)).isEqualTo(new ArtAnswer.Image(ArtRig.PNG));
    }

    @Test
    void withTheRulesOffNothingIsFollowed() {
        rig.rules = new ArtRules(OutsideMode.OFF, Set.of());
        ArtFetches fetches = rig.fetches(16, 4);
        rig.outside.movesTo(HOST, "/next.jpg");

        assertThat(load(fetches)).isEqualTo(ArtAnswer.NO_ART);

        assertThat(rig.outside.lookups(HOST)).isEqualTo(1);
    }

    @Test
    void aSecondRedirectIsNoArtAfterExactlyTwoFetchesWhetherToTheSameHostOrAnother() {
        ArtFetches fetches = rig.fetches(16, 4, 600);
        rig.outside.sequence(HOST, new Fetched.Moved("/b.jpg"), new Fetched.Moved("/c.jpg"));

        assertThat(load(fetches)).isEqualTo(ArtAnswer.NO_ART);
        assertThat(rig.outside.fetches(HOST)).isEqualTo(2);
        assertThat(rig.outside.lookups(HOST)).isEqualTo(2);

        rig.outside.movesTo(HOST, TARGET);
        rig.outside.movesTo(OTHER, "https://third.example.com/z.jpg");
        assertThat(load(fetches)).isEqualTo(ArtAnswer.NO_ART);

        assertThat(rig.outside.fetches(OTHER)).isEqualTo(1);
        assertThat(rig.outside.lookups("third.example.com")).isZero();
        assertIdle(fetches);
    }

    @Test
    void aTimeOutOrAnErrorOfTheSecondHopIsItsAnswerAndLeavesNothingHeld() {
        ArtFetches fetches = rig.fetches(16, 4, 600);
        rig.outside.movesTo(HOST, TARGET);
        rig.outside.of(OTHER, new ArtResult.TimedOut());
        assertThat(load(fetches)).isEqualTo(ArtAnswer.TIMED_OUT);
        rig.outside.of(OTHER, new ArtResult.SpeakerError());
        assertThat(load(fetches)).isEqualTo(ArtAnswer.DEVICE_ERROR);
        rig.outside.of(OTHER, new ArtResult.Refused(ArtRefusal.CONTENT));
        assertThat(load(fetches)).isEqualTo(ArtAnswer.NO_ART);

        assertIdle(fetches);
    }

    @Test
    void aDeadlineThatPassedDuringTheFirstFetchIsATimeoutWithNoSecondLookup() {
        ArtFetches fetches = rig.fetches(16, 4);
        rig.outside.movesTo(HOST, TARGET);
        rig.outside.of(OTHER, ArtRig.PNG);
        rig.outside.onFetch(host -> rig.ticker.advance(Duration.ofHours(1)));

        assertThat(load(fetches)).isEqualTo(ArtAnswer.TIMED_OUT);

        assertThat(rig.outside.lookups(OTHER)).isZero();
        assertIdle(fetches);
    }

    @Test
    void aThreadInterruptedDuringTheFirstFetchIsBusyWithNoSecondLookupAndStaysInterrupted() {
        ArtFetches fetches = rig.fetches(16, 4);
        rig.outside.movesTo(HOST, TARGET);
        rig.outside.of(OTHER, ArtRig.PNG);
        rig.outside.onFetch(host -> Thread.currentThread().interrupt());
        try {
            assertThat(load(fetches)).isEqualTo(ArtAnswer.BUSY);

            assertThat(Thread.currentThread().isInterrupted()).as("the flag is kept").isTrue();
            assertThat(rig.outside.lookups(OTHER)).isZero();
        } finally {
            Thread.interrupted();
        }
        assertIdle(fetches);
    }

    @Test
    void anInterruptedThreadStillMakesTheFirstFetchAndKeepsItsFlag() {
        ArtFetches fetches = rig.fetches(16, 4);
        rig.outside.of(HOST, ArtRig.PNG);
        Thread.currentThread().interrupt();
        try {
            assertThat(load(fetches)).isEqualTo(new ArtAnswer.Image(ArtRig.PNG));

            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void anExceptionInTheSecondFetchLeavesEverySlotBack() {
        ArtFetches fetches = rig.fetches(16, 4);
        rig.outside.movesTo(HOST, TARGET);
        rig.outside.of(OTHER, ArtRig.PNG);
        rig.outside.onFetch(host -> {
            if (OTHER.equals(host)) {
                throw new IllegalStateException("the second fetch fails");
            }
        });

        assertThatThrownBy(() -> load(fetches))
            .isInstanceOf(IllegalStateException.class);

        assertIdle(fetches);
    }

    @Test
    void aFollowedFetchLogsOneLineThatSaysSoAndNamesNothingOfTheRedirect() {
        ArtFetches fetches = rig.fetches(16, 4);
        rig.outside.movesTo(HOST, TARGET);
        rig.outside.of(OTHER, ArtRig.PNG);
        try (LogCapture logs = new LogCapture()) {
            load(fetches);

            assertThat(logs.everything()).singleElement().satisfies(line -> assertThat(line)
                .startsWith("Art fetch ended: outcome=Image ").contains(" source=outside redirectFollowed=true")
                .doesNotContain("example").doesNotContain("p.jpg").doesNotContain("t=1")
                .doesNotContain(Ip.doc(10).getHostAddress()));
        }
    }

    @Test
    void aFetchThatWasNotRedirectedLogsThatItWasNot() {
        ArtFetches fetches = rig.fetches(16, 4);
        rig.outside.of(HOST, ArtRig.PNG);
        try (LogCapture logs = new LogCapture()) {
            load(fetches);

            assertThat(logs.everything()).singleElement().satisfies(line -> assertThat(line)
                .contains(" source=outside redirectFollowed=false"));
        }
    }

    @Test
    void aRefusedRedirectIsLoggedOnceWithItsReasonAndNothingOfTheMalformedLocation() {
        ArtFetches fetches = rig.fetches(16, 4);
        rig.outside.movesTo(HOST, "//[::1/secret-token");
        try (LogCapture logs = new LogCapture()) {
            load(fetches);

            assertThat(logs.everything()).singleElement().satisfies(line -> assertThat(line)
                .contains("outcome=Refused:redirect ").contains("redirectFollowed=true")
                .doesNotContain("secret").doesNotContain("::1").doesNotContain("example"));
        }
    }

    @Test
    void aHopThatMovesAtTheLastHopIsRefusedAsARedirect() {
        ArtFetches fetches = rig.fetches(16, 4);
        rig.outside.movesTo(HOST, TARGET);

        assertThat(fetches.loadOutside(OutsideFetchRig.target(HOST), rig.deadline(), 0)).isEqualTo(ArtAnswer.NO_ART);

        assertThat(rig.outside.lookups(HOST)).isEqualTo(1);
        assertThat(rig.outside.fetches(HOST)).isEqualTo(1);
    }
}
