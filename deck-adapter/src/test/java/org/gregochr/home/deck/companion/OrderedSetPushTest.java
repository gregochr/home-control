package org.gregochr.home.deck.companion;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.gregochr.home.deck.companion.PushBook.Push;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * A label and the body it stands for never disagree in Companion. A model of Companion takes each request, and after
 * every one of them, which is also what a stop there would leave, the play body is empty or matches both the others.
 */
class OrderedSetPushTest {

    private static final PushResult OK = new PushResult.Ok(200);
    private static final PushResult DOWN = new PushResult.Down("refused");
    private static final OrderedSet SET = new OrderedSet(List.of("name", "item"), "play");

    private final PushBook book = new PushBook(Set.of("name", "item", "play", "other", "last"), List.of(SET));
    private final Map<String, String> companion = new HashMap<>();
    private final List<String> sent = new ArrayList<>();

    private static Map<String, String> version(String which) {
        boolean empty = which.isEmpty();
        return Map.of("name", empty ? "" : "name-" + which, "item", empty ? "" : "item-" + which,
            "play", empty ? "" : "play-" + which);
    }

    private void offer(String which) {
        version(which).forEach(book::offer);
    }

    private void assertNeverAMismatch(String when) {
        String play = companion.getOrDefault("play", "");
        if (!play.isEmpty()) {
            // Anything after a plus is the body's own, a shuffle for instance.
            String which = play.substring("play-".length()).split("[+]", -1)[0];
            assertThat(companion).as(when + ": " + sent).containsEntry("name", "name-" + which)
                .containsEntry("item", "item-" + which);
        }
    }

    /** Sends the next request; {@code arrives} says whether Companion takes the value before the answer. */
    private boolean step(PushResult result, boolean arrives) {
        return step(book, result, arrives);
    }

    private boolean step(PushBook target, PushResult result, boolean arrives) {
        Optional<Push> push = target.next();
        push.ifPresent(taken -> {
            sent.add(taken.name() + "=" + taken.value());
            if (arrives) {
                companion.put(taken.name(), taken.value());
            }
            assertNeverAMismatch("after a request");
            target.record(taken, result);
        });
        return push.isPresent();
    }

    private void drain() {
        for (int sends = 0; step(OK, true); sends++) {
            assertThat(sends).as("an end to it: " + sent).isLessThan(20);
        }
    }

    private void holds(String which) {
        offer(which);
        drain();
        sent.clear();
    }

    @Test
    void aChangeEmptiesThePlayBodyThenSendsTheLabelAndTheItemAndThenTheNewBody() {
        holds("a");

        offer("b");
        drain();

        assertThat(sent).containsExactly("play=", "name=name-b", "item=item-b", "play=play-b");
    }

    @Test
    void aRemovalEmptiesThePlayBodyFirst() {
        holds("a");

        offer("");
        drain();

        assertThat(sent).containsExactly("play=", "name=", "item=");
    }

    @Test
    void anUnchangedSetSendsNothingUntilAResyncWhichSendsItAsItIs() {
        holds("a");
        offer("a");
        drain();
        assertThat(sent).isEmpty();

        book.resync();
        drain();

        assertThat(sent).containsExactly("name=name-a", "item=item-a", "play=play-a");
        assertThat(book.status("play")).isEqualTo(PushStatus.OK);
        sent.clear();
        drain();
        assertThat(sent).as("once each resync").isEmpty();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 3})
    void aChangeInTheMiddleOfAResendStartsWithTheEmptyBody(int after) {
        holds("a");
        book.resync();
        for (int index = 0; index < after; index++) {
            step(OK, true);
        }
        sent.clear();

        offer("b");
        step(OK, true);

        assertThat(sent).containsExactly("play=");
        drain();
        assertThat(companion).isEqualTo(version("b"));
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3})
    void aChangeBackToTheOldValueInTheMiddleOfASetEndsOnIt(int after) {
        holds("a");
        offer("b");
        for (int index = 0; index < after; index++) {
            step(OK, true);
        }

        offer("a");
        drain();

        assertThat(companion).isEqualTo(version("a"));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2})
    void aSecondResyncInTheMiddleOfAResendNeverEmptiesTheBody(int after) {
        holds("a");
        book.resync();
        for (int index = 0; index < after; index++) {
            step(OK, true);
        }

        book.resync();
        drain();

        assertThat(sent).doesNotContain("play=").endsWith("name=name-a", "item=item-a", "play=play-a");
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3})
    void aSecondResyncInTheMiddleOfAChangeCarriesItOn(int after) {
        holds("a");
        offer("b");
        for (int index = 0; index < after; index++) {
            step(OK, true);
        }

        book.resync();
        drain();

        assertThat(companion).isEqualTo(version("b"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"name", "item", "play"})
    void aParkedVariableEmptiesTheBodyWhenItIsBack(String refused) {
        holds("a");
        book.resync();
        for (int sends = 0; sends < 3; sends++) {
            Optional<Push> push = book.next();
            push.ifPresent(taken -> {
                boolean refusedNow = taken.name().equals(refused);
                sent.add(taken.name() + "=" + taken.value());
                if (!refusedNow) {
                    companion.put(taken.name(), taken.value());
                }
                assertNeverAMismatch("with " + refused + " refused");
                book.record(taken, refusedNow ? new PushResult.Rejected(400) : OK);
            });
        }
        assertThat(book.status(refused)).isEqualTo(PushStatus.PARKED);

        book.resync();
        drain();

        assertThat(companion).isEqualTo(version("a"));
        // A refused guard may hold anything that matched: only a refused part has to empty it.
        assertThat(sent.contains("play=")).isEqualTo(!"play".equals(refused));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2})
    void anUnknownResultInAResendEmptiesTheBody(int failing) {
        holds("a");
        book.resync();
        for (int index = 0; index < failing; index++) {
            step(OK, true);
        }

        step(new PushResult.Interrupted(), false);
        sent.clear();
        drain();

        if (failing < 2) {
            assertThat(sent).startsWith("play=");
        } else {
            assertThat(sent).as("the body itself: the label and item are known").containsExactly("play=play-a");
        }
        assertThat(companion).isEqualTo(version("a"));
    }

    @Test
    void aNewBookOverACompanionThatHoldsOtherValuesEmptiesTheBodyFirst() {
        companion.putAll(version("old"));

        offer("b");
        drain();

        assertThat(sent).containsExactly("play=", "name=name-b", "item=item-b", "play=play-b");
    }

    /** What a stopping pusher does with a Companion that takes everything, and no wanted body may stay empty. */
    private void stop(PushBook stopping, String wanted, boolean leftByAnotherRun) {
        Set<String> givenUp = new HashSet<>();
        for (Optional<Push> push = stopping.nextToFinish(givenUp); push.isPresent();
                push = stopping.nextToFinish(givenUp)) {
            companion.put(push.get().name(), push.get().value());
            assertNeverAMismatch("while stopping");
            stopping.record(push.get(), OK);
        }
        boolean blocked = Stream.of("name", "item", "play").map(stopping::status)
            .anyMatch(status -> status == PushStatus.MISSING || status == PushStatus.PARKED);
        if (!wanted.isEmpty() && !blocked && !leftByAnotherRun) {
            assertThat(companion.get("play")).as("after a stop: " + sent).isNotEqualTo("");
        }
    }

    /**
     * A seeded run of anything that can happen, against the model: offers, every kind of answer, resyncs, stops and
     * restarts of the adapter, clean or not, over what Companion keeps. The mismatch check runs after every request.
     */
    @Test
    void noRandomRunOfChangesFailuresResyncsStopsAndRestartsLeavesAMismatch() {
        Random random = new Random(20261228L);
        List<String> versions = List.of("a", "b", "c", "");
        List<PushResult> failures = List.of(DOWN, new PushResult.Missing(), new PushResult.Rejected(400),
            new PushResult.Interrupted());
        PushBook running = book;
        String wanted = "a";
        // Whether an adapter that was killed left the body empty, which a new one has not touched yet.
        boolean leftEmpty = false;
        for (int round = 0; round < 40_000; round++) {
            int what = random.nextInt(100);
            if (what < 8) {
                wanted = versions.get(random.nextInt(versions.size()));
                version(wanted).forEach(running::offer);
            } else if (what < 12) {
                running.resync();
            } else if (what < 14) {
                if (what == 12) {
                    stop(running, wanted, leftEmpty);
                }
                leftEmpty = "".equals(companion.get("play"));
                running = new PushBook(Set.of("name", "item", "play"), List.of(SET));
                version(wanted).forEach(running::offer);
            } else {
                boolean fails = what < 30;
                PushResult result = fails ? failures.get(random.nextInt(failures.size())) : OK;
                boolean arrives = !fails || random.nextBoolean() && !(result instanceof PushResult.Missing)
                    && !(result instanceof PushResult.Rejected);
                step(running, result, arrives);
                leftEmpty &= sent.stream().noneMatch(request -> request.startsWith("play="));
            }
            sent.clear();
        }
        version(wanted).forEach(running::offer);
        running.resync();
        while (step(running, OK, true)) {
            assertThat(sent).hasSizeLessThan(20);
        }
        assertThat(companion).isEqualTo(version(wanted));
    }

    @Test
    void aBodyThatChangesAloneIsSentAlone() {
        holds("a");

        book.offer("play", "play-a+shuffle");
        step(OK, true);

        assertThat(sent).containsExactly("play=play-a+shuffle");
    }

    private static Stream<Arguments> failures() {
        return IntStream.range(0, 4).boxed().flatMap(at -> Stream.of(Arguments.of(at, true),
            Arguments.of(at, false)));
    }

    @ParameterizedTest
    @MethodSource("failures")
    void aFailureOfAnyRequestLeavesNoMismatchAndTheChangeStillArrives(int failing, boolean arrived) {
        holds("a");
        offer("b");
        for (int index = 0; index < failing; index++) {
            step(OK, true);
        }

        step(DOWN, arrived);
        drain();

        assertThat(companion).isEqualTo(version("b"));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 3, 4})
    void aSecondChangeAtAnyPointReplacesTheRest(int after) {
        holds("a");
        offer("b");
        for (int index = 0; index < after; index++) {
            step(OK, true);
        }

        offer("c");
        drain();

        assertThat(companion).isEqualTo(version("c"));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 3, 4})
    void aChangeWhileARequestIsInFlightIsSafeToo(int before) {
        holds("a");
        offer("b");
        for (int index = 0; index < before; index++) {
            step(OK, true);
        }
        Optional<Push> flying = book.next();

        offer("c");
        flying.ifPresent(push -> {
            companion.put(push.name(), push.value());
            assertNeverAMismatch("the one in flight");
            book.record(push, OK);
        });
        drain();

        assertThat(companion).isEqualTo(version("c"));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 3})
    void aChangeDuringAResyncIsSafeToo(int after) {
        holds("a");
        book.resync();
        for (int index = 0; index < after; index++) {
            step(OK, true);
        }

        offer("b");
        drain();

        assertThat(companion).isEqualTo(version("b"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"name", "item", "play"})
    void aVariableCompanionLacksStopsTheSetThereWithoutHoldingUpTheOthers(String lacking) {
        holds("a");
        offer("b");
        book.offer("other", "1");
        for (int sends = 0; sends < 10; sends++) {
            Optional<Push> push = book.next();
            push.ifPresent(taken -> {
                boolean missing = taken.name().equals(lacking);
                if (!missing) {
                    companion.put(taken.name(), taken.value());
                }
                assertNeverAMismatch("with " + lacking + " missing");
                book.record(taken, missing ? new PushResult.Missing() : OK);
            });
        }

        assertThat(companion).containsEntry("other", "1");
        assertThat(companion.get("play")).isEqualTo("play".equals(lacking) ? "play-a" : "");
        book.resync();
        drain();
        assertThat(companion).containsAllEntriesOf(version("b"));
    }

    @Test
    void aSetWhoseRequestsKeepFailingDoesNotHoldUpOtherVariables() {
        offer("a");
        book.offer("other", "1");

        step(DOWN, false);
        step(DOWN, false);

        assertThat(sent).containsExactly("play=", "other=1");
    }

    @Test
    void aSetThatHasBegunIsFinishedBeforeTheVariablesQueuedBehindIt() {
        offer("a");
        book.offer("other", "1");
        book.offer("last", "1");

        drain();

        assertThat(sent).containsExactly("play=", "name=name-a", "item=item-a", "play=play-a", "other=1", "last=1");
    }

    @Test
    void aSetNotWhollyOfferedSendsNothing() {
        book.offer("name", "name-a");
        book.offer("item", "item-a");

        assertThat(book.next()).isEmpty();
        book.offer("play", "play-a");
        assertThat(book.next()).contains(new Push("play", ""));
    }
}
