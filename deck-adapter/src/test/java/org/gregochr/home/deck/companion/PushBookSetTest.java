package org.gregochr.home.deck.companion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.gregochr.home.deck.companion.PushBook.Push;
import org.junit.jupiter.api.Test;

/**
 * What the book keeps of ordered sets, request by request: which guards a stop still has to fill, in which order, what
 * a resync sends again, and whose turn it is after a failure.
 */
class PushBookSetTest {

    private static final PushResult OK = new PushResult.Ok(200);
    private static final PushResult DOWN = new PushResult.Down("refused");
    private static final PushResult MISSING = new PushResult.Missing();
    private static final PushResult REJECTED = new PushResult.Rejected(400);
    private static final PushResult UNKNOWN = new PushResult.Interrupted();
    private static final OrderedSet SET = new OrderedSet(List.of("a", "b"), "c");

    private final PushBook book = new PushBook(Set.of("a", "b", "c", "d", "e", "f", "g", "h", "i"), List.of(SET));

    private static void offer(PushBook target, String... pairs) {
        for (String pair : pairs) {
            String[] split = pair.split("=", -1);
            target.offer(split[0], split[1]);
        }
    }

    private static String text(Push push) {
        return push.name() + "=" + push.value();
    }

    /** Sends the next request, answering it so; returns what was sent. */
    private String send(PushResult result) {
        Push push = book.next().orElseThrow();
        book.record(push, result);
        return text(push);
    }

    /** Sends everything there is to send, all of it taken. */
    private List<String> drain() {
        List<String> sent = new ArrayList<>();
        for (Optional<Push> push = book.next(); push.isPresent(); push = book.next()) {
            assertThat(sent).as("an end to it").hasSizeLessThan(20);
            sent.add(text(push.get()));
            book.record(push.get(), OK);
        }
        return sent;
    }

    private Optional<String> toFinish() {
        return book.nextToFinish(Set.of()).map(PushBookSetTest::text);
    }

    private void complete() {
        offer(book, "a=1", "b=1", "c=go");
        drain();
    }

    @Test
    void aSetMayNameOnlyConfiguredVariables() {
        List<OrderedSet> noGuard = List.of(new OrderedSet(List.of("a"), "gone"));
        List<OrderedSet> noPart = List.of(new OrderedSet(List.of("a", "gone"), "c"));
        Set<String> names = Set.of("a", "c");

        assertThatThrownBy(() -> new PushBook(names, noGuard)).isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("gone");
        assertThatThrownBy(() -> new PushBook(names, noPart)).isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("gone");
    }

    @Test
    void aCompleteSetLeavesAStopNothingEvenWithAChangeWaiting() {
        complete();
        offer(book, "a=2");

        assertThat(toFinish()).isEmpty();
    }

    @Test
    void anEntryRemovedAndRestoredLeavesAStopNothingOnceItIsWholeAgain() {
        offer(book, "a=", "b=", "c=");
        drain();
        complete();
        offer(book, "a=2");

        assertThat(toFinish()).as("its parts were sent empty once, which is no empty guard").isEmpty();
    }

    @Test
    void anEmptyPartSentOnItsOwnIsNoEmptiedGuard() {
        offer(book, "a=", "b=1", "c=go");
        drain();
        offer(book, "a=2");

        assertThat(toFinish()).isEmpty();
    }

    @Test
    void aRefusedEmptyingIsNoEmptying() {
        for (PushResult refused : List.of(MISSING, REJECTED)) {
            PushBook own = new PushBook(Set.of("a", "b", "c"), List.of(SET));
            offer(own, "a=1", "b=1", "c=go");
            Push guard = own.next().orElseThrow();
            own.record(guard, refused);
            own.resync();

            assertThat(own.nextToFinish(Set.of())).as(refused.toString()).isEmpty();
        }
    }

    @Test
    void anEmptyingWithNoAnswerCounts() {
        for (PushResult unknown : List.of(DOWN, UNKNOWN)) {
            PushBook own = new PushBook(Set.of("a", "b", "c"), List.of(SET));
            offer(own, "a=1", "b=1", "c=go");
            Push guard = own.next().orElseThrow();
            own.record(guard, unknown);

            assertThat(own.nextToFinish(Set.of()).map(PushBookSetTest::text)).as(unknown.toString()).contains("c=");
        }
    }

    @Test
    void aRefillThatIsNotTakenIsStillOwed() {
        for (PushResult result : List.of(DOWN, UNKNOWN, MISSING, REJECTED)) {
            PushBook own = new PushBook(Set.of("a", "b", "c"), List.of(SET));
            offer(own, "a=1", "b=1", "c=go");
            for (PushResult answer : List.of(OK, OK, OK, result)) {
                own.record(own.next().orElseThrow(), answer);
            }
            own.resync();

            assertThat(own.nextToFinish(Set.of())).as(result.toString()).isPresent();
        }
    }

    @Test
    void aRequestOfAStopIsInFlight() {
        offer(book, "a=1", "b=1", "c=go");
        send(DOWN);
        assertThat(book.pendingCount()).isEqualTo(3);

        assertThat(toFinish()).contains("c=");

        assertThat(book.pendingCount()).isEqualTo(2);
    }

    @Test
    void theRequestsLeftAreTheStalePartsTheGuardAndTheEmptyingTheyNeedFirst() {
        Map<String, String> wanted = Map.of("a", "1", "b", "1", "c", "go");

        assertThat(SET.left(wanted, Map.of())).as("nothing known").isEqualTo(4);
        assertThat(SET.left(wanted, Map.of("c", ""))).as("already emptied").isEqualTo(3);
        assertThat(SET.left(wanted, Map.of("a", "1", "c", "old"))).as("one part known").isEqualTo(3);
        assertThat(SET.left(wanted, Map.of("a", "1", "c", ""))).isEqualTo(2);
        assertThat(SET.left(wanted, Map.of("a", "1", "b", "1", "c", ""))).as("only the guard").isEqualTo(1);
        assertThat(SET.left(wanted, Map.of("a", "1", "b", "1", "c", "old"))).as("no part to guard").isEqualTo(1);
    }

    @Test
    void theSetNearestToDoneIsFinishedFirst() {
        List<OrderedSet> sets = List.of(new OrderedSet(List.of("a", "b"), "c"),
            new OrderedSet(List.of("d", "e"), "f"), new OrderedSet(List.of("g", "h"), "i"));
        PushBook three = new PushBook(Set.of("a", "b", "c", "d", "e", "f", "g", "h", "i"), sets);
        // Emptied furthest from done first: the first has both parts to send, the second one, the last only its guard.
        offer(three, "a=1", "b=1", "c=go", "d=1", "e=1", "f=go", "g=1", "h=1", "i=go");
        for (PushResult answer : List.of(OK, UNKNOWN, OK, OK, UNKNOWN, OK, OK, OK, UNKNOWN)) {
            three.record(three.next().orElseThrow(), answer);
        }
        List<String> order = new ArrayList<>();
        for (Optional<Push> push = three.nextToFinish(Set.of()); push.isPresent();
                push = three.nextToFinish(Set.of())) {
            order.add(text(push.get()));
            three.record(push.get(), OK);
        }

        assertThat(order).containsExactly("i=go", "e=1", "f=go", "a=1", "b=1", "c=go");
    }

    @Test
    void aResyncOfAHalfKnownSetSendsOnlyWhatIsNotKnown() {
        complete();
        offer(book, "a=2");
        assertThat(send(OK)).isEqualTo("c=");
        assertThat(send(UNKNOWN)).isEqualTo("a=2");

        book.resync();

        assertThat(drain()).containsExactly("a=2", "c=go");
    }

    @Test
    void aResyncOfASetNotOfferedWholeSendsNothing() {
        book.resync();
        offer(book, "a=1");

        book.resync();

        assertThat(book.next()).isEmpty();
    }

    @Test
    void aFinishedSetWaitsItsTurn() {
        complete();
        offer(book, "d=1", "a=2");

        assertThat(send(OK)).isEqualTo("d=1");
    }

    @Test
    void aSetWhoseRequestFailedGivesWayToWhatIsWaiting() {
        offer(book, "a=1", "b=1", "c=go", "d=1");
        assertThat(send(DOWN)).isEqualTo("c=");

        assertThat(send(OK)).isEqualTo("d=1");
    }

    @Test
    void aSetWhoseRequestWasTakenKeepsItsPlaceInTheQueue() {
        offer(book, "a=1", "b=1", "c=go");
        send(OK);
        send(OK);
        assertThat(send(MISSING)).isEqualTo("b=1");
        offer(book, "d=1", "e=1", "a=2");
        assertThat(send(OK)).isEqualTo("a=2");
        assertThat(send(OK)).isEqualTo("d=1");

        book.resync();

        assertThat(send(OK)).as("the set was waiting before e was offered").isEqualTo("b=1");
    }

    @Test
    void whenCompanionComesBackNothingIsStillMarkedToBeSentAgain() {
        complete();
        offer(book, "d=1");
        drain();
        book.resync();
        assertThat(send(DOWN)).isEqualTo("a=1");
        assertThat(send(OK)).isEqualTo("d=1");
        assertThat(send(OK)).isEqualTo("c=");
        assertThat(send(OK)).isEqualTo("a=1");
        Push b = book.next().orElseThrow();

        offer(book, "b=1");

        assertThat(text(b)).isEqualTo("b=1");
        assertThat(book.pendingCount()).as("only the guard waits: b is in flight with what is wanted").isEqualTo(1);
    }
}
