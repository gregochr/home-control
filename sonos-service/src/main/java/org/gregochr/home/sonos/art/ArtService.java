package org.gregochr.home.sonos.art;

import java.util.Optional;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.media.ImageType;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.ArtShape;
import org.gregochr.home.sonos.device.ArtSource;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.room.Catalogue;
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
 * if none is free within the wait. A sniffed type the {@code Accept} refuses is 406 and the image stays cached.
 */
public final class ArtService {

    private final RoomStates states;
    private final ArtPolicy policy;
    private final ArtCache cache;
    private final ArtFetches fetches;
    private final ArtLimits limits;
    private final LongSupplier ticker;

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
        this.limits = limits;
        this.ticker = ticker;
        this.cache = new ArtCache(ticker, limits);
        this.fetches = new ArtFetches(source, limits, ticker);
    }

    /**
     * Gives the art of a room.
     *
     * @param roomKey the room's key from the path
     * @param request what the client asked
     * @return the outcome
     */
    public ArtOutcome room(String roomKey, ArtRequest request) {
        Optional<RoomArtView> view = ResourceKey.isValid(roomKey) ? states.roomArt(ResourceKey.of(roomKey))
            : Optional.empty();
        return view.map(wanted -> answer(wanted, request))
            .orElseGet(() -> ArtOutcomes.failed(ArtProblems.unknownRoom()));
    }

    /**
     * Gives the art of a favourite.
     *
     * @param alias the favourite's key from the path
     * @param request what the client asked
     * @return the outcome
     */
    public ArtOutcome favourite(String alias, ArtRequest request) {
        RoomStates.Published read = states.published();
        Optional<Catalogue.FavouriteEntry> found = ResourceKey.isValid(alias)
            ? read.catalogue().favourites().stream().filter(entry -> entry.key().value().equals(alias)).findFirst()
            : Optional.empty();
        return found.map(entry -> answer(new RoomArtView(entry.art(), entry.artRef(), null, read.topology()),
            request)).orElseGet(() -> ArtOutcomes.failed(ArtProblems.unknownFavourite()));
    }

    /**
     * How many requests are waiting for a slot against a speaker. A test hook.
     *
     * @param player the speaker
     * @return the number waiting
     */
    int slotWaiters(PlayerId player) {
        return fetches.slotWaiters(player);
    }

    /**
     * How many requests wait for a fetch another request leads. A test hook.
     *
     * @return the number of followers
     */
    int followers() {
        return cache.followers();
    }

    private ArtOutcome answer(RoomArtView wanted, ArtRequest request) {
        if (!request.accepts().admits(ImageType.JPEG.mime()) && !request.accepts().admits(ImageType.PNG.mime())) {
            return ArtOutcomes.failed(ArtProblems.notAcceptable());
        }
        if (wanted.id() != null && request.matches(wanted.id())) {
            return new ArtOutcome.NotModified(wanted.id());
        }
        Optional<ArtShape.Target> target = wanted.id() == null ? Optional.empty()
            : ArtShape.parse(wanted.reference().uri());
        if (target.isEmpty()) {
            return ArtOutcomes.failed(ArtProblems.noArt());
        }
        return ArtOutcomes.of(fetch(target.get(), wanted, true), wanted.id(), request);
    }

    private ArtAnswer fetch(ArtShape.Target target, RoomArtView wanted, boolean retry) {
        ArtPolicy.Choice choice = policy.choose(target, wanted.coordinator(), wanted.topology());
        return switch (choice) {
            case ArtPolicy.NoSource _ -> ArtAnswer.NO_ART;
            case ArtPolicy.Offline offline -> new ArtAnswer.Offline(offline.detail());
            case ArtPolicy.Chosen chosen -> {
                ArtAnswer answer = cache.get(new ArtCache.Key(chosen.player(), wanted.id()),
                    Deadline.after(ticker, limits.fetchTimeout()),
                    () -> fetches.load(chosen.player(), target.path()));
                yield answer instanceof ArtAnswer.SourceGone ? gone(target, wanted, retry) : answer;
            }
        };
    }

    /** The chosen speaker left the household: choose again once, and if it is still gone say it is offline. */
    private ArtAnswer gone(ArtShape.Target target, RoomArtView wanted, boolean retry) {
        return retry ? fetch(target, wanted, false) : new ArtAnswer.Offline("The speaker the art is on has gone");
    }
}
