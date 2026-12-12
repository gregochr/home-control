package org.gregochr.home.sonos.art;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.testing.Gate;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The art service's bounds: single flight, one fetch per speaker, four at once, and busy when there is no slot. */
class ArtServiceBoundsTest {

    private static final String ART = "/getaa?s=1&u=lounge";

    private ArtRig rig;
    private ExecutorService pool;

    @BeforeEach
    void start() {
        rig = new ArtRig(ArtRig.limits(), Topologies.of(1, 1, 2, 3, 4, 5));
        pool = Executors.newCachedThreadPool();
    }

    @AfterEach
    void stop() {
        rig.sonos.art().unhold();
        pool.shutdownNow();
    }

    private static void assertProblem(ArtOutcome outcome, ProblemType type) {
        assertThat(outcome).isInstanceOf(ArtOutcome.Failed.class);
        assertThat(((ArtOutcome.Failed) outcome).problem().type()).isEqualTo(type);
    }

    @Test
    void manyRequestsForOneRoomShareOneFetch() throws Exception {
        rig.plays(1, ART);
        rig.sonos.art().of(1, ArtRig.PNG);
        Gate gate = rig.sonos.art().hold();
        Future<ArtOutcome> leader = pool.submit(() -> rig.room(1));
        gate.awaitEntered();
        List<Future<ArtOutcome>> followers = new ArrayList<>();
        for (int count = 0; count < 3; count++) {
            followers.add(pool.submit(() -> rig.room(1)));
        }
        Eventually.await("three followers wait", () -> rig.art.followers() == 3);

        gate.release();

        assertThat(leader.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isInstanceOf(ArtOutcome.Served.class);
        for (Future<ArtOutcome> follower : followers) {
            assertThat(follower.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isInstanceOf(ArtOutcome.Served.class);
        }
        assertThat(rig.sonos.art().fetches(1)).isEqualTo(1);
    }

    @Test
    void aSecondDifferentFetchAgainstOneSpeakerIsBusyWhileTheFirstRuns() throws Exception {
        rig.plays(1, ART);
        rig.sonos.art().of(1, ArtRig.PNG);
        Gate gate = rig.sonos.art().hold();
        Future<ArtOutcome> first = pool.submit(() -> rig.room(1));
        gate.awaitEntered();
        rig.plays(1, "/getaa?s=2&u=other");

        ArtOutcome second = rig.room(1);

        assertProblem(second, ProblemType.BUSY);
        assertThat(rig.art.slotWaiters()).isZero();
        gate.release();
        assertThat(first.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isInstanceOf(ArtOutcome.Served.class);
        assertThat(rig.sonos.art().mostConcurrent(1)).isEqualTo(1);
    }

    @Test
    void aFifthFetchAgainstAnotherSpeakerIsBusyWhileFourRun() throws Exception {
        for (int player = 1; player <= 5; player++) {
            rig.plays(player, "/getaa?s=" + player);
            rig.sonos.art().of(player, ArtRig.PNG);
        }
        Gate gate = rig.sonos.art().hold();
        List<Future<ArtOutcome>> running = new ArrayList<>();
        for (int player = 1; player <= 4; player++) {
            int room = player;
            running.add(pool.submit(() -> rig.room(room)));
        }
        Eventually.await("four fetches run", () -> arrivals() == 4);

        ArtOutcome fifth = rig.room(5);

        assertProblem(fifth, ProblemType.BUSY);
        assertThat(rig.sonos.art().fetches(5)).isZero();
        gate.release();
        for (Future<ArtOutcome> one : running) {
            assertThat(one.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isInstanceOf(ArtOutcome.Served.class);
        }
        assertThat(rig.room(5)).isInstanceOf(ArtOutcome.Served.class);
    }

    @Test
    void aSecondFetchForTheSamePlayerWaitsForItsSlotWhenThereIsATimeToWaitAndThenIsServed() throws Exception {
        rig = new ArtRig(ArtRig.limits(4, 1, 16, TestPatience.SOCKET), Topologies.of(1, 1, 2, 3, 4, 5));
        rig.plays(1, ART);
        rig.sonos.art().of(1, ArtRig.PNG);
        Gate gate = rig.sonos.art().hold();
        Future<ArtOutcome> first = pool.submit(() -> rig.room(1));
        gate.awaitEntered();
        rig.plays(1, "/getaa?s=2&u=other");

        Future<ArtOutcome> second = pool.submit(() -> rig.room(1));
        Eventually.await("the second fetch waits for the player's slot", () -> rig.art.slotWaiters() == 1);

        assertThat(rig.art.slotWaiters()).isEqualTo(1);
        gate.release();
        assertThat(first.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isInstanceOf(ArtOutcome.Served.class);
        assertThat(second.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isInstanceOf(ArtOutcome.Served.class);
        assertThat(rig.art.slotWaiters()).isZero();
        assertThat(rig.sonos.art().mostConcurrent(1)).isEqualTo(1);
        assertThat(rig.sonos.art().fetches(1)).isEqualTo(2);
    }

    @Test
    void aBusyAnswerIsNeverCached() throws Exception {
        rig.plays(1, ART);
        rig.sonos.art().of(1, ArtRig.PNG);
        Gate gate = rig.sonos.art().hold();
        Future<ArtOutcome> first = pool.submit(() -> rig.room(1));
        gate.awaitEntered();
        rig.plays(1, "/getaa?s=2&u=other");
        assertProblem(rig.room(1), ProblemType.BUSY);

        gate.release();
        first.get(TestPatience.SECONDS, TimeUnit.SECONDS);

        assertThat(rig.room(1)).isInstanceOf(ArtOutcome.Served.class);
    }

    @Test
    void artThatChangesDuringAFetchIsServedWithTheFetchedArtsTagAndTheNextRequestFetchesAgain() throws Exception {
        rig.plays(1, ART);
        rig.sonos.art().of(1, ArtRig.PNG);
        String before = rig.idOf(1);
        Gate gate = rig.sonos.art().hold();
        Future<ArtOutcome> fetching = pool.submit(() -> rig.room(1));
        gate.awaitEntered();

        rig.plays(1, "/getaa?s=2&u=other");
        String after = rig.idOf(1);
        gate.release();

        assertThat(after).isNotEqualTo(before);
        assertThat(fetching.get(TestPatience.SECONDS, TimeUnit.SECONDS))
            .isEqualTo(new ArtOutcome.Served(ArtRig.PNG.type(), ArtRig.PNG.bytes(), before));
        assertThat(rig.room(1)).isEqualTo(new ArtOutcome.Served(ArtRig.PNG.type(), ArtRig.PNG.bytes(), after));
        assertThat(rig.sonos.art().paths()).containsExactly(ART, "/getaa?s=2&u=other");
    }

    private int arrivals() {
        int total = 0;
        for (int player = 1; player <= 5; player++) {
            total += rig.sonos.art().fetches(player);
        }
        return total;
    }
}
