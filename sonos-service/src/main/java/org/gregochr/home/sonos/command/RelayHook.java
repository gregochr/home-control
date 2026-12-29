package org.gregochr.home.sonos.command;

import java.util.Optional;
import java.util.function.Supplier;

import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouritePlay;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.RelaySource;
import org.gregochr.home.sonos.relay.RelayStation;
import org.gregochr.home.sonos.room.RelayDirectory;
import org.gregochr.home.sonos.room.StationIds;
import org.gregochr.home.sonos.room.RelayKey;

/** What a play asks of the relay. */
public interface RelayHook extends RelayGate {

    /** No relay: every play is as it was. */
    RelayHook NONE = new RelayHook() {
        @Override
        public Optional<Offer> offer(String favouriteId, PlayerId coordinator) {
            return Optional.empty();
        }

        @Override
        public void played(PlayerId coordinator, PlaySpec spec, FavouritePlay result, Offer offer) {
            // Nothing is remembered.
        }

        @Override
        public <T> T send(PlayerId coordinator, RelayKey key, Supplier<T> open, Supplier<T> closed) {
            return open.get();
        }

        @Override
        public boolean closed() {
            return false;
        }

        @Override
        public void took(String favouriteId, String alias, Favourite favourite) {
            // Nothing takes a room.
        }
    };

    /**
     * The relay's offer for a play.
     *
     * @param source the addresses
     * @param station the station
     * @param since the ticker reading before the speaker could have connected
     */
    record Offer(RelaySource source, RelayStation station, long since) {

        /** The offer of a station known now. */
        static Offer of(RelayDirectory.Known known, long since) {
            return new Offer(new RelaySource(known.favouriteUri(), known.relayUri()), known.station(), since);
        }
    }

    /** A station offered for a favourite gave no audio in time. */
    static void noAudio(RelayDirectory directory, String favouriteId, RelayDirectory.Known known) {
        directory.noAudioInTime(StationIds.of(favouriteId, known.favouriteUri()), known.station());
    }

    /**
     * Opens a favourite's station, if it has one that can be relayed. Called before the play takes any lock, and waits
     * at most 2 s.
     *
     * @param favouriteId the favourite's hashed id
     * @param coordinator the coordinator the play is for, as last known
     * @return the offer, or empty to play directly
     */
    Optional<Offer> offer(String favouriteId, PlayerId coordinator);

    /**
     * A play started. Called with the coordinator's lock held, so it only takes a note.
     *
     * @param coordinator the coordinator
     * @param spec what was played
     * @param result what came of it
     * @param offer the offer the play was made with, or null
     */
    void played(PlayerId coordinator, PlaySpec spec, FavouritePlay result, Offer offer);
}
