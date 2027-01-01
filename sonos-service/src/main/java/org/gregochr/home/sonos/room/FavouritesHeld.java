package org.gregochr.home.sonos.room;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongPredicate;
import java.util.function.LongSupplier;

import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteIds;
import org.gregochr.home.sonos.device.FavouriteRouting;

/**
 * The list of favourites held, and whether it is the one that counts: no change to it may have been missed since the
 * read that gave it began (ADR-0045). Every change is made under the assembler's lock.
 */
public final class FavouritesHeld {

    private final StateLock lock;
    /** Builds and publishes everything again. */
    private final Runnable refresh;
    /** Publishes what is now named unknown. */
    private final Runnable publish;
    private volatile List<Favourite> list = List.of();
    private volatile boolean known;
    private long losses;
    private long heard;

    FavouritesHeld(StateLock lock, Runnable refresh, Runnable publish) {
        this.lock = lock;
        this.refresh = refresh;
        this.publish = publish;
    }

    List<Favourite> list() {
        return list;
    }

    /**
     * The favourite as the last browse listed it, if it is listed at this URI.
     *
     * @param favouriteId the favourite's hashed id
     * @param uri its own URI
     * @return the favourite, or empty
     */
    public Optional<Favourite> listed(String favouriteId, String uri) {
        return list.stream().filter(found -> FavouriteIds.of(found.id()).equals(favouriteId)
            && uri.equals(found.uri())).findFirst();
    }

    /**
     * The address a play of a favourite is expected to send, as the last browse listed it.
     *
     * @param favouriteId the favourite's hashed id
     * @return the address, or empty if it is not listed or has none
     */
    public Optional<String> uriOf(String favouriteId) {
        return list.stream().filter(found -> FavouriteIds.of(found.id()).equals(favouriteId))
            .flatMap(found -> Optional.ofNullable(FavouriteRouting.loadedUri(found)).stream()).findFirst();
    }

    /** How many favourites of the list play from this address, those the catalogue left out included. */
    int sharing(String uri) {
        return (int) list.stream().filter(found -> MediaUris.same(FavouriteRouting.loadedUri(found), uri)).count();
    }

    boolean known() {
        return known;
    }

    /** Whether a list is held and nothing since its read began may have been missed. */
    boolean current() {
        return known && heard == losses;
    }

    /** Counts a loss without publishing: for a caller under the lock that publishes what else was lost with it. */
    void missed() {
        losses++;
    }

    void lost() {
        lock.run(() -> {
            missed();
            publish.run();
        });
    }

    /** A list read while what was heard of the favourites was certain. */
    void loaded(List<Favourite> loaded) {
        keep(loaded, losses, true);
    }

    /**
     * Called as a read of the favourites begins, for what takes its result. The list of a read that succeeds is
     * always kept; it counts as heard only if the source was certain all the way through and nothing was lost since
     * it began. A read that fails leaves what is held, which may be what it was before a change.
     *
     * <p>A loss is counted before the assembler is told of it, so {@link #missed()} alone does not say that nothing
     * was lost: whoever counts is asked too, and only it can say that this read makes up for what was counted.
     *
     * @param live whether a change would be heard now: asked as the read begins and as it ends
     * @param counted how often the favourites have been counted lost: taken now, ahead of the read
     * @param heardSince asked of a read heard through, with that count: takes the loss as made up for and says true,
     *     unless more has been counted since
     * @return takes the result
     */
    public Consumer<CallResult<List<Favourite>>> reading(BooleanSupplier live, LongSupplier counted,
            LongPredicate heardSince) {
        return reading(live, counted, heardSince, answered -> { });
    }

    /**
     * As {@link #reading(BooleanSupplier, LongSupplier, LongPredicate)}, telling whoever may ask again
     * whether the list was read.
     *
     * @param live whether a change would be heard now
     * @param counted how often the favourites have been counted lost
     * @param heardSince whether nothing has been counted since, making up for what had been
     * @param read told, once the result has been taken, whether the list was read
     * @return takes the result
     */
    public Consumer<CallResult<List<Favourite>>> reading(BooleanSupplier live, LongSupplier counted,
            LongPredicate heardSince, Consumer<Boolean> read) {
        long since = counted.getAsLong();
        boolean before = live.getAsBoolean();
        AtomicLong mark = new AtomicLong();
        lock.run(() -> mark.set(losses));
        return result -> {
            if (result instanceof CallResult.Ok<List<Favourite>> ok) {
                keep(ok.value(), mark.get(), before && live.getAsBoolean() && heardSince.test(since));
            } else {
                lost();
            }
            read.accept(result instanceof CallResult.Ok<?>);
        };
    }

    private void keep(List<Favourite> loaded, long mark, boolean certain) {
        lock.run(() -> {
            if (certain && mark == losses) {
                heard = losses;
            } else if (!certain && heard == losses) {
                // shown, and not stood by
                losses++;
            }
            list = List.copyOf(loaded);
            known = true;
            refresh.run();
        });
    }
}
