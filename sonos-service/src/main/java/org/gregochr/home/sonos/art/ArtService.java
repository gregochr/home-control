package org.gregochr.home.sonos.art;

import java.util.Optional;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.media.ImageType;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.sonos.device.ArtShape;
import org.gregochr.home.sonos.device.ArtSource;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.room.RoomArtView;
import org.gregochr.home.sonos.room.RoomStates;

/**
 * Answers the two art requests (STEP-8, "The two endpoints"). It never throws for a device failure and never returns
 * anything but an {@link ArtOutcome}, which holds no reference, path or player.
 *
 * <p>The order of checks is fixed: an unknown room or favourite is 404; an {@code Accept} that admits neither JPEG
 * nor PNG is 406; the art id and its reference are read together under the assembler's lock; a client copy equal to
 * that id is 304, before any offline check; no art is 404 {@code no-art}; a source known offline is 503; then the
 * cache, the single flight and the fetch, which needs a slot (four at once, one per speaker) and says {@code busy}
 * if none is free within the wait. One deadline, made when a flight starts, covers the leader's slot waits and fetch
 * and every follower, so a request blocks for about the fetch timeout at most. A source that has left the household
 * is looked for again from a fresh view, once. A sniffed type the {@code Accept} refuses is 406 and the image stays
 * cached.
 */
public final class ArtService {

    private final RoomStates states;
    private final ArtPolicy policy;
    private final ArtCache cache;
    private final ArtFetches fetches;

    /**
     * Creates the service.
     *
     * @param states the assembler, where art ids and references are read
     * @param transport the speakers, for whether one is online
     * @param source fetches from a speaker
     * @param limits every bound
     * @param ticker the monotonic clock, in nanoseconds
     */
    public ArtService(RoomStates states, SonosTransport transport, ArtSource source, ArtLimits limits,
                      LongSupplier ticker) {
        this.states = states;
        this.policy = new ArtPolicy(transport, source);
        WaiterBudget waiters = new WaiterBudget(limits.waiters());
        this.cache = new ArtCache(ticker, limits, ArtCache.POST_FETCH_GRACE, waiters);
        this.fetches = new ArtFetches(source, limits, ticker, waiters);
    }

    /**
     * Gives the art of a room.
     *
     * @param roomKey the room's key from the path
     * @param request what the client asked
     * @return the outcome
     */
    public ArtOutcome room(String roomKey, ArtRequest request) {
        Supplier<Optional<RoomArtView>> read = () -> ResourceKey.isValid(roomKey)
            ? states.roomArt(ResourceKey.of(roomKey)) : Optional.empty();
        return serve(read, ArtProblems::unknownRoom, request);
    }

    /**
     * Gives the art of a favourite.
     *
     * @param alias the favourite's key from the path
     * @param request what the client asked
     * @return the outcome
     */
    public ArtOutcome favourite(String alias, ArtRequest request) {
        Supplier<Optional<RoomArtView>> read = () -> {
            RoomStates.Published published = states.published();
            return published.catalogue().favourites().stream()
                .filter(entry -> entry.key().value().equals(alias)).findFirst()
                .map(entry -> new RoomArtView(entry.art(), entry.artRef(), null, published.topology()));
        };
        return serve(read, ArtProblems::unknownFavourite, request);
    }

    /**
     * How many requests are waiting for a fetch slot, against any speaker. A test hook.
     *
     * @return the number waiting
     */
    public int slotWaiters() {
        return fetches.slotWaiters();
    }

    /**
     * How many requests wait for a fetch another request leads. A test hook.
     *
     * @return the number of followers
     */
    public int followers() {
        return cache.followers();
    }

    private ArtOutcome serve(Supplier<Optional<RoomArtView>> read, Supplier<Problem> unknown, ArtRequest request) {
        Optional<RoomArtView> wanted = read.get();
        if (wanted.isEmpty()) {
            return ArtOutcomes.failed(unknown.get());
        }
        Optional<ArtOutcome> first = answer(wanted.get(), request);
        if (first.isPresent()) {
            return first.get();
        }
        // The chosen speaker left the household: read the room or favourite afresh and choose again, once.
        Optional<RoomArtView> fresh = read.get();
        if (fresh.isEmpty()) {
            return ArtOutcomes.failed(unknown.get());
        }
        return answer(fresh.get(), request)
            .orElseGet(() -> ArtOutcomes.of(ArtAnswer.SOURCE_GONE, fresh.get().id(), request));
    }

    /** The answer for what was read, or empty if the speaker chosen for it has gone and the caller may choose again. */
    private Optional<ArtOutcome> answer(RoomArtView wanted, ArtRequest request) {
        if (!request.accepts().admits(ImageType.JPEG.mime()) && !request.accepts().admits(ImageType.PNG.mime())) {
            return Optional.of(ArtOutcomes.failed(ArtProblems.notAcceptable()));
        }
        if (wanted.id() != null && request.matches(wanted.id())) {
            return Optional.of(new ArtOutcome.NotModified(wanted.id()));
        }
        Optional<ArtShape.Target> target = wanted.id() == null ? Optional.empty()
            : ArtShape.parse(wanted.reference().uri());
        if (target.isEmpty()) {
            return Optional.of(ArtOutcomes.failed(ArtProblems.noArt()));
        }
        ArtAnswer answer = fetch(target.get(), wanted);
        return answer instanceof ArtAnswer.SourceGone ? Optional.empty()
            : Optional.of(ArtOutcomes.of(answer, wanted.id(), request));
    }

    private ArtAnswer fetch(ArtShape.Target target, RoomArtView wanted) {
        return switch (policy.choose(target, wanted.coordinator(), wanted.topology())) {
            case ArtPolicy.NoSource _ -> ArtAnswer.NO_ART;
            case ArtPolicy.Offline offline -> new ArtAnswer.Offline(offline.detail());
            case ArtPolicy.Chosen chosen -> cache.get(new ArtCache.Key(chosen.player(), wanted.id()),
                deadline -> fetches.load(chosen.player(), target.path(), deadline));
        };
    }
}
