package org.gregochr.home.music.apple;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.http.Exchange;
import org.gregochr.home.platform.core.media.MusicItem;
import org.gregochr.home.platform.core.state.Known;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.testing.AdvancingWaiter;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.Test;

class AppleMusicTest {

    private static final MusicItem ALBUM = new MusicItem(MusicItem.Provider.APPLE_MUSIC, MusicItem.Type.ALBUM, "1");

    private final ManualScheduler scheduler = new ManualScheduler();
    private final AtomicInteger closed = new AtomicInteger();
    private final StubApple stub = new StubApple();
    private final AtomicInteger told = new AtomicInteger();

    private AppleMusic open(String country) {
        AppleTransport transport = new AppleTransport() {
            @Override
            public Exchange get(URI uri, Duration limit) throws InterruptedException {
                return stub.get(uri, limit);
            }

            @Override
            public void close() {
                closed.incrementAndGet();
            }
        };
        return AppleMusic.open(country,
            new AppleSeams(transport, Runnable::run, new AdvancingWaiter(scheduler.clock())), scheduler,
            scheduler.clock().ticker());
    }

    private static void assertRefused(Runnable search, ProblemType type, String detail) {
        assertThatThrownBy(search::run).isInstanceOfSatisfying(CommandRejectedException.class, refused -> {
            assertThat(refused.problem().type()).isEqualTo(type);
            assertThat(refused.problem().detail()).contains(detail);
        });
    }

    @Test
    void withoutACountryNothingIsEverAsked() {
        try (AppleMusic apple = open(null)) {
            apple.start(told::incrementAndGet);
            apple.names().wanted(List.of(ALBUM));
            scheduler.advance(Duration.ofDays(3));

            assertThat(apple.names().artist(ALBUM)).isEqualTo(Known.unknown());
            assertThat(apple.names().artist(new MusicItem(MusicItem.Provider.APPLE_MUSIC, MusicItem.Type.PLAYLIST,
                "pl.abc"))).isEqualTo(Known.of(null));
            assertRefused(() -> apple.searcher().requireAvailable(), ProblemType.SOURCE_UNAVAILABLE,
                "music.country");
            assertRefused(() -> apple.searcher().search(MusicItem.Type.ALBUM, "x"), ProblemType.SOURCE_UNAVAILABLE,
                "music.country");
        }
        assertThat(stub.asked).isEmpty();
        assertThat(told).hasValue(0);
        assertThat(closed).hasValue(1);
    }

    @Test
    void withACountryItSearchesAndNamesUntilItIsClosed() {
        stub.answer(StubApple.results(StubApple.album(1, "One", "Ann")));
        AppleMusic apple = open("gb");
        apple.start(told::incrementAndGet);
        apple.names().wanted(List.of(ALBUM));
        scheduler.advance(Duration.ZERO);
        assertThat(apple.names().artist(ALBUM)).isEqualTo(Known.of("Ann"));
        assertThat(apple.searcher().search(MusicItem.Type.ALBUM, "one")).hasSize(1);

        apple.close();

        assertRefused(() -> apple.searcher().search(MusicItem.Type.ALBUM, "two"), ProblemType.SHUTTING_DOWN,
            "stopping");
        assertThat(scheduler.pendingTasks()).isZero();
        assertThat(closed).hasValue(1);
    }

    @Test
    void theRealSeamsAreTheJdksClientAndRealThreads() throws Exception {
        AppleSeams seams = AppleSeams.real();

        assertThat(seams.transport()).isInstanceOf(HttpAppleTransport.class);
        CompletableFuture<Boolean> virtual = new CompletableFuture<>();
        seams.worker().execute(() -> virtual.complete(Thread.currentThread().isVirtual()));
        assertThat(virtual.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isTrue();
        seams.transport().close();
    }
}
