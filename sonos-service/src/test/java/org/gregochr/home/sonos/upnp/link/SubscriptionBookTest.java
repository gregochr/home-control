package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.Ip;
import org.junit.jupiter.api.Test;

class SubscriptionBookTest {

    private static final Instant NOW = Instant.parse("2030-01-01T00:00:00Z");
    private static final InetSocketAddress ADDRESS = new InetSocketAddress(Ip.doc(1), 1400);

    private final SubscriptionBook book = new SubscriptionBook();

    private static LinkKey key(int player) {
        return new LinkKey(FakeIds.player(player), EventService.AV_TRANSPORT);
    }

    private SubscriptionBook.Entry begin(int player, String token) {
        return book.begin(key(player), ADDRESS, 1, token, null, Duration.ofSeconds(1));
    }

    @Test
    void aLapsingSidNeverPrintsItsSid() {
        assertThat(new SubscriptionBook.Lapsing(key(1), ADDRESS, "uuid:SECRET", NOW).toString())
            .doesNotContain("SECRET").startsWith("Lapsing[");
    }

    @Test
    void everyStateKnowsItsTokenAndAbsentHasNone() {
        assertThat(SubscriptionBook.tokenOf(new SubState.Absent())).isNull();
        assertThat(SubscriptionBook.tokenOf(new SubState.Subscribing("a"))).isEqualTo("a");
        assertThat(SubscriptionBook.tokenOf(new SubState.Active("s", "b", NOW, NOW))).isEqualTo("b");
        assertThat(SubscriptionBook.tokenOf(new SubState.Renewing("s", "c", NOW, false))).isEqualTo("c");
    }

    @Test
    void anEntryThatIsAbsentCanBeDroppedAndMadeAbsentAgain() {
        SubscriptionBook.Entry entry = begin(1, "t1");
        book.absent(entry);
        assertThat(entry.absent()).isTrue();
        assertThat(book.absent(entry)).isNull();
        assertThat(book.drop(entry)).isFalse();
        assertThat(book.all()).isEmpty();
    }

    @Test
    void onlyEntriesWhoseLeaseHasEndedAreExpiredAndLapsingSidsGoWithThem() {
        SubscriptionBook.Entry subscribing = begin(1, "t1");
        SubscriptionBook.Entry old = begin(2, "t2");
        old.state = new SubState.Active("s2", "t2", NOW, NOW.minusSeconds(1));
        SubscriptionBook.Entry live = begin(3, "t3");
        live.state = new SubState.Renewing("s3", "t3", NOW.plusSeconds(60), false);
        book.addLapsing(new SubscriptionBook.Lapsing(key(4), ADDRESS, "old", NOW.minusSeconds(1)));
        book.addLapsing(new SubscriptionBook.Lapsing(key(5), ADDRESS, "new", NOW.plusSeconds(1)));
        assertThat(book.expired(NOW)).containsExactly(old);
        assertThat(book.activeCount()).isEqualTo(2);
        assertThat(book.lookup("t3").orElseThrow().sid()).isEqualTo("s3");
        assertThat(book.lookup("t1").orElseThrow().sid()).isNull();
        assertThat(book.lookup("nope")).isEmpty();
        List<SubscriptionBook.Lapsing> targets = book.close(NOW);
        assertThat(targets).extracting(SubscriptionBook.Lapsing::sid).containsExactlyInAnyOrder("s2", "s3", "new");
        assertThat(subscribing.absent()).isFalse();
        assertThat(book.closed()).isTrue();
    }
}
