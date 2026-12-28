package org.gregochr.home.sonos.command;

import java.util.function.Supplier;

import org.gregochr.home.sonos.device.FavouritePlay;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.RelaySource;

/** What marks a played favourite or stream in the state (an item needs no mark), with C held, once started. */
interface PlayMark {

    void played(PlayerId coordinator, PlaySpec spec, FavouritePlay result);

    /** The play is about to go out to the speaker. */
    void begin(PlayerId coordinator);

    /** The play has come back; {@code took} is whether the speaker did what was asked. */
    void end(PlayerId coordinator, boolean took);

    /** The relay address to play instead of the favourite's own, or null. */
    RelaySource relay();

    /** Sends to the relay, unless shutdown has closed it: then the direct send. */
    <T> T gated(PlayerId coordinator, Supplier<T> relayed, Supplier<T> direct);
}
