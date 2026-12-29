package org.gregochr.home.sonos.command;

import java.util.function.Supplier;

import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouritePlay;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.RelaySource;

/** What marks a played favourite, stream or station in the state (other items need no mark), with C held. */
interface PlayMark {

    void played(PlayerId coordinator, PlaySpec spec, FavouritePlay result);

    /** The play is about to go out to the speaker. */
    void begin(PlayerId coordinator);

    /** The play has come back with {@code result}, or with none if it was thrown out of. */
    void end(PlayerId coordinator, CallResult<FavouritePlay> result);

    /** The station this play loads, for a play of a station by its number; null otherwise. */
    Favourite station();

    /** The relay address to play instead of the favourite's own, or null. */
    RelaySource relay();

    /** Sends to the relay, unless shutdown has closed it: then the direct send. */
    <T> T gated(PlayerId coordinator, Supplier<T> relayed, Supplier<T> direct);
}
