package org.gregochr.home.deck.companion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import java.util.Set;

import ch.qos.logback.classic.Level;
import org.gregochr.home.deck.companion.PushBook.Push;
import org.gregochr.home.platform.client.testing.LogCapture;
import org.junit.jupiter.api.Test;

/** Every rule about what is sent next: dedupe, coalescing, reversal, 404, 4xx, down, back, resync. */
class PushBookTest {

    private static final PushResult OK = new PushResult.Ok(200);
    private static final PushResult MISSING = new PushResult.Missing();
    private static final PushResult DOWN = new PushResult.Down("refused");

    private final PushBook book = new PushBook(Set.of("a", "b", "c"));

    private Push take() {
        return book.next().orElseThrow();
    }

    private void send(String name, String value) {
        book.offer(name, value);
        book.record(take(), OK);
    }

    @Test
    void anOfferedValueIsTheNextPush() {
        book.offer("a", "1");

        assertThat(book.next()).contains(new Push("a", "1"));
    }

    @Test
    void nothingIsNextWhenNothingWasOffered() {
        assertThat(book.next()).isEmpty();
    }

    @Test
    void variablesAreSentInTheOrderTheyFirstBecamePending() {
        book.offer("b", "1");
        book.offer("a", "1");
        book.offer("b", "2");

        assertThat(take()).isEqualTo(new Push("b", "2"));
        assertThat(take()).isEqualTo(new Push("a", "1"));
    }

    @Test
    void aBurstOfValuesForOneVariableSendsOnlyTheLatest() {
        book.offer("a", "1");
        book.offer("a", "2");
        book.offer("a", "3");

        assertThat(take()).isEqualTo(new Push("a", "3"));
        assertThat(book.next()).isEmpty();
    }

    @Test
    void aValueCompanionAlreadyHoldsIsNotSentAgain() {
        send("a", "1");

        book.offer("a", "1");

        assertThat(book.next()).isEmpty();
        assertThat(book.status("a")).isEqualTo(PushStatus.OK);
    }

    @Test
    void aChangedValueIsSentAfterAConfirmedOne() {
        send("a", "1");

        book.offer("a", "2");

        assertThat(take()).isEqualTo(new Push("a", "2"));
    }

    @Test
    void theValueInFlightIsNotOfferedAgainButAReversalIs() {
        send("a", "0");
        book.offer("a", "1");
        Push first = take();

        book.offer("a", "1");
        assertThat(book.next()).as("the same value as the one in flight").isEmpty();
        book.offer("a", "0");
        assertThat(book.status("a")).as("0 differs from what Companion will hold, 1").isEqualTo(PushStatus.PENDING);
        book.record(first, OK);

        assertThat(book.status("a")).isEqualTo(PushStatus.PENDING);
        assertThat(take()).as("when the 1 lands, the 0 goes next").isEqualTo(new Push("a", "0"));
    }

    @Test
    void aMissingVariableIsLoggedOnceAndSkippedUntilTheResync() {
        try (LogCapture log = new LogCapture()) {
            book.offer("a", "1");
            book.offer("b", "1");
            Push first = take();
            book.record(first, MISSING);

            assertThat(book.status("a")).isEqualTo(PushStatus.MISSING);
            assertThat(book.missingCount()).isEqualTo(1);
            assertThat(take()).as("the next variable goes at once").isEqualTo(new Push("b", "1"));
            book.offer("a", "2");
            assertThat(book.next()).as("a missing variable is not retried").isEmpty();

            book.resync();
            Push again = book.next().orElseThrow();
            book.record(again, MISSING);

            assertThat(again.name()).isEqualTo("a");
            assertThat(log.messages()).as("one warning across the resync")
                .filteredOn(message -> message.contains("no custom variable a")).hasSize(1);
            assertThat(log.events()).filteredOn(event -> event.getLevel() == Level.WARN).hasSize(1);
        }
    }

    @Test
    void aMissingVariableThatSucceedsThenGoesMissingAgainIsLoggedAgain() {
        try (LogCapture log = new LogCapture()) {
            book.offer("a", "1");
            book.record(take(), MISSING);
            book.resync();
            book.record(take(), OK);
            book.offer("a", "2");
            book.record(take(), MISSING);

            assertThat(log.messages()).filteredOn(message -> message.contains("no custom variable a")).hasSize(2);
        }
    }

    @Test
    void anotherClientErrorParksOnlyThatVariableAndTheNextOneGoesAtOnce() {
        try (LogCapture log = new LogCapture()) {
            book.offer("a", "bad");
            book.offer("b", "1");
            book.record(take(), new PushResult.Rejected(400));

            assertThat(book.status("a")).isEqualTo(PushStatus.PARKED);
            assertThat(book.parkedCount()).isEqualTo(1);
            assertThat(book.reach()).isNotEqualTo(Reach.DOWN);
            assertThat(take()).isEqualTo(new Push("b", "1"));
            assertThat(book.next()).isEmpty();
            assertThat(log.messages()).filteredOn(message -> message.contains("refused a with status 400"))
                .hasSize(1);
        }
    }

    @Test
    void aParkedVariableIsSentAgainAtTheResyncAndLoggedOnlyOnce() {
        try (LogCapture log = new LogCapture()) {
            book.offer("a", "bad");
            book.record(take(), new PushResult.Rejected(400));
            book.resync();

            assertThat(book.status("a")).isEqualTo(PushStatus.PENDING);
            book.record(take(), new PushResult.Rejected(400));

            assertThat(log.messages()).filteredOn(message -> message.contains("refused a")).hasSize(1);
        }
    }

    @Test
    void aSuccessAfterBeingParkedMakesTheNextParkingLoggedAgain() {
        try (LogCapture log = new LogCapture()) {
            book.offer("a", "bad");
            book.record(take(), new PushResult.Rejected(422));
            book.resync();
            book.record(take(), OK);
            book.offer("a", "worse");
            book.record(take(), new PushResult.Rejected(422));

            assertThat(log.messages()).filteredOn(message -> message.contains("refused a")).hasSize(2);
        }
    }

    @Test
    void companionDownIsLoggedOnceWhatWasInFlightStaysPendingAndNothingIsConfirmed() {
        try (LogCapture log = new LogCapture()) {
            send("a", "1");
            book.offer("a", "2");
            book.offer("b", "1");
            book.record(take(), DOWN);
            book.record(take(), DOWN);

            assertThat(book.reach()).isEqualTo(Reach.DOWN);
            assertThat(book.status("a")).isEqualTo(PushStatus.PENDING);
            assertThat(book.status("b")).isEqualTo(PushStatus.PENDING);
            assertThat(book.confirms("a", "1")).as("what Companion holds is unknown after a failed request")
                .isFalse();
            assertThat(log.events()).filteredOn(event -> event.getLevel() == Level.WARN).hasSize(1);
        }
    }

    @Test
    void aRequestThatFailedAfterReachingCompanionIsSentAgainEvenIfTheValueIsUnchanged() {
        send("a", "1");
        book.offer("a", "2");
        book.record(take(), DOWN);
        book.offer("a", "1");

        assertThat(take()).as("Companion may have taken the 2").isEqualTo(new Push("a", "1"));
    }

    @Test
    void whenCompanionAnswersAgainEveryVariableIsSentAgainAndTheReturnIsLoggedOnce() {
        try (LogCapture log = new LogCapture()) {
            send("a", "1");
            send("b", "1");
            book.offer("c", "1");
            book.record(take(), DOWN);

            book.offer("a", "1");
            assertThat(book.next()).as("a is confirmed, so not pending, while down").contains(new Push("c", "1"));
            book.record(new Push("c", "1"), OK);

            assertThat(book.reach()).isNotEqualTo(Reach.DOWN);
            assertThat(take()).as("everything else is pending again").isEqualTo(new Push("a", "1"));
            assertThat(take()).isEqualTo(new Push("b", "1"));
            assertThat(log.events()).filteredOn(event -> event.getLevel() == Level.INFO).hasSize(1);
        }
    }

    @Test
    void anyAnswerEvenA404ShowsCompanionIsBackAndEverythingIsSentAgain() {
        send("a", "1");
        book.offer("b", "1");
        book.record(take(), DOWN);

        book.offer("c", "1");
        Push answered = take();
        book.record(answered, MISSING);

        assertThat(book.reach()).isNotEqualTo(Reach.DOWN);
        assertThat(book.confirms("a", "1")).isFalse();
        assertThat(book.pendingCount()).isEqualTo(2);
    }

    @Test
    void aRejectedAnswerAlsoShowsCompanionIsBack() {
        book.offer("a", "1");
        book.record(take(), DOWN);
        book.offer("b", "1");

        book.record(take(), new PushResult.Rejected(400));

        assertThat(book.reach()).isNotEqualTo(Reach.DOWN);
    }

    @Test
    void aResyncForgetsWhatCompanionHoldsMissingAndParked() {
        send("a", "1");
        book.offer("b", "1");
        book.record(take(), MISSING);
        book.offer("c", "1");
        book.record(take(), new PushResult.Rejected(400));

        book.resync();

        assertThat(book.missingCount()).isZero();
        assertThat(book.parkedCount()).isZero();
        assertThat(book.pendingCount()).isEqualTo(3);
        assertThat(take()).as("the two that were already waiting keep their place at the head")
            .isEqualTo(new Push("b", "1"));
        assertThat(take()).isEqualTo(new Push("c", "1"));
        assertThat(take()).as("the one that had been confirmed joins behind them").isEqualTo(new Push("a", "1"));
    }

    @Test
    void aResyncKeepsTheRequestInFlightFromBeingSentTwice() {
        book.offer("a", "1");
        Push flying = take();

        book.resync();

        assertThat(book.next()).isEmpty();
        book.record(flying, OK);
        assertThat(book.status("a")).isEqualTo(PushStatus.OK);
    }

    @Test
    void theStatusOfEachVariable() {
        assertThat(book.status("a")).isEqualTo(PushStatus.UNPUSHED);
        book.offer("a", "1");
        assertThat(book.status("a")).isEqualTo(PushStatus.PENDING);
        Push flying = take();
        assertThat(book.status("a")).as("in flight is still pending").isEqualTo(PushStatus.PENDING);
        book.record(flying, OK);
        assertThat(book.status("a")).isEqualTo(PushStatus.OK);
        book.offer("a", "2");
        assertThat(book.status("a")).isEqualTo(PushStatus.PENDING);
    }

    @Test
    void aNameThatIsNotConfiguredIsRefusedWithoutItsValue() {
        assertThatThrownBy(() -> book.offer("zzz", "secret value")).isInstanceOf(IllegalArgumentException.class)
            .hasMessageNotContaining("secret value");
        assertThatThrownBy(() -> book.status("zzz")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> book.requireKnown("zzz")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theCountsOnlyCoverWhatIsWaitingToBeSent() {
        book.offer("a", "1");
        book.offer("b", "1");
        book.offer("c", "1");
        book.record(take(), MISSING);
        book.record(take(), new PushResult.Rejected(400));

        assertThat(book.pendingCount()).isEqualTo(1);
        assertThat(book.missingCount()).isEqualTo(1);
        assertThat(book.parkedCount()).isEqualTo(1);
    }

    @Test
    void noLogLineCarriesAValueAtAnyLevel() {
        try (LogCapture log = new LogCapture()) {
            book.offer("a", "secret one");
            book.record(take(), MISSING);
            book.offer("b", "secret two");
            book.record(take(), new PushResult.Rejected(400));
            book.offer("c", "secret three");
            book.record(take(), DOWN);
            book.record(new Push("c", "secret three"), OK);

            assertThat(log.everything()).isNotEmpty().noneMatch(line -> line.contains("secret"));
        }
    }

    @Test
    void aRequestInFlightForOneVariableDoesNotMakeAnotherConfirmedOneLookPending() {
        send("b", "1");
        book.offer("a", "9");
        take();

        assertThat(book.status("b")).isEqualTo(PushStatus.OK);
    }

    @Test
    void judgingAVariableWhileAnotherIsInFlightUsesItsOwnConfirmedValue() {
        send("b", "1");
        book.offer("a", "9");
        take();

        book.offer("b", "1");

        assertThat(book.pendingCount()).as("b still holds 1, the 9 in flight is a's").isZero();
        book.offer("b", "2");
        assertThat(book.pendingCount()).isEqualTo(1);
    }

    @Test
    void companionIsNotKnownToBeUpUntilItHasAnswered() {
        assertThat(book.reach()).isEqualTo(Reach.UNKNOWN);
        book.offer("a", "1");

        book.record(take(), new PushResult.Interrupted());
        assertThat(book.reach()).as("an interrupt is not an answer").isEqualTo(Reach.UNKNOWN);
        book.record(take(), new PushResult.Missing());

        assertThat(book.reach()).as("even a 404 is an answer").isEqualTo(Reach.UP);
    }

    @Test
    void aFirstFailureBeforeAnyAnswerMakesCompanionDownAndLogsOnce() {
        try (LogCapture log = new LogCapture()) {
            book.offer("a", "1");
            book.record(take(), DOWN);

            assertThat(book.reach()).isEqualTo(Reach.DOWN);
            assertThat(log.events()).filteredOn(event -> event.getLevel() == Level.WARN).hasSize(1);
            book.record(take(), OK);
            assertThat(book.reach()).isEqualTo(Reach.UP);
            assertThat(log.events()).as("a first answer after a failure is a return").filteredOn(
                event -> event.getLevel() == Level.INFO).hasSize(1);
        }
    }

    @Test
    void aFirstAnswerFromAnUnknownCompanionIsNotLoggedAsAReturn() {
        try (LogCapture log = new LogCapture()) {
            book.offer("a", "1");
            book.record(take(), OK);

            assertThat(log.events()).isEmpty();
        }
    }

    @Test
    void anInterruptedRequestLeavesTheValuePendingAndSayNothingAboutCompanion() {
        try (LogCapture log = new LogCapture()) {
            send("a", "1");
            book.offer("a", "2");
            book.record(take(), new PushResult.Interrupted());

            assertThat(book.confirms("a", "1")).as("the 2 may have landed").isFalse();
            assertThat(book.status("a")).isEqualTo(PushStatus.PENDING);
            assertThat(book.reach()).isEqualTo(Reach.UP);
            assertThat(log.events()).isEmpty();
            assertThat(take()).isEqualTo(new Push("a", "2"));
        }
    }

    @Test
    void theStatusesCoverEveryConfiguredNameInNameOrder() {
        send("b", "1");

        assertThat(book.statuses()).containsExactly(Map.entry("a", PushStatus.UNPUSHED),
            Map.entry("b", PushStatus.OK), Map.entry("c", PushStatus.UNPUSHED));
    }

    @Test
    void aResyncOfAPassLongerThanThePeriodCarriesOnWhereTheLastOneStoppedSoNoVariableStarves() {
        Set<String> all = new java.util.LinkedHashSet<>();
        for (int index = 0; index < 250; index++) {
            all.add(String.format("v%03d", index));
        }
        PushBook big = new PushBook(all);
        all.forEach(name -> big.offer(name, "1"));
        Set<String> sent = new java.util.HashSet<>();

        for (int period = 0; period < 3; period++) {
            for (int push = 0; push < 200; push++) {
                Push next = big.next().orElseThrow();
                sent.add(next.name());
                big.record(next, OK);
            }
            big.resync();
        }

        assertThat(sent).as("200 a period, resync every period: the last 50 still get their turn").hasSize(250);
    }
}
