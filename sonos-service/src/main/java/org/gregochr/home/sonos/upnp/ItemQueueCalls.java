package org.gregochr.home.sonos.upnp;

import static org.gregochr.home.sonos.upnp.SonosCalls.positive;
import static org.gregochr.home.sonos.upnp.SonosCalls.required;

import java.util.List;
import java.util.Optional;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.PlayerId;

/** The calls on a queue and its play mode that only the play of a music service's item makes. */
final class ItemQueueCalls {

    private static final String INSTANCE = "0";

    private final SonosCalls calls;

    ItemQueueCalls(SonosCalls calls) {
        this.calls = calls;
    }

    /**
     * Appends a music service's item at the end of the queue ({@code AddURIToQueue}, not as next). An answer that
     * says no track was added is no use.
     *
     * <p>{@code EnqueueAsNext} 0 with no wanted position puts the tracks at the end of the queue (seen in probe 12.0):
     * the clearing of the earlier tracks depends on it.
     *
     * @param coordinator the player whose queue it is
     * @param uri what to append
     * @param metadata its metadata
     * @param deadline when the call must be over
     * @return which tracks were added
     */
    CallResult<AddedTracks> add(PlayerId coordinator, String uri, String metadata, Deadline deadline) {
        List<SoapArg> args = List.of(new SoapArg("InstanceID", INSTANCE), new SoapArg("EnqueuedURI", uri),
            new SoapArg("EnqueuedURIMetaData", metadata), new SoapArg("DesiredFirstTrackNumberEnqueued", "0"),
            new SoapArg("EnqueueAsNext", "0"));
        return calls.call(coordinator, Action.ADD_ITEM_TO_QUEUE, args, deadline, out -> {
            Optional<Integer> added = positive(required(out, "NumTracksAdded"));
            Optional<Integer> first = positive(required(out, "FirstTrackNumberEnqueued"));
            return added.flatMap(count -> first.map(track -> new AddedTracks(track, count)))
                .orElseThrow(() -> new XmlRejectedException(Rejection.UNEXPECTED_STRUCTURE));
        });
    }

    /**
     * Reads the play mode ({@code GetTransportSettings}).
     *
     * @param coordinator the player whose mode it is
     * @param deadline when the call must be over
     * @return the mode's name as the speaker gives it, or why the call failed
     */
    CallResult<String> playMode(PlayerId coordinator, Deadline deadline) {
        return calls.call(coordinator, Action.GET_TRANSPORT_SETTINGS,
            List.of(new SoapArg("InstanceID", INSTANCE)), deadline, out -> required(out, "PlayMode"));
    }

    /**
     * Sets the play mode ({@code SetPlayMode}).
     *
     * @param coordinator the player whose mode it is
     * @param mode the mode
     * @param deadline when the call must be over
     * @return nothing, or why it failed
     */
    CallResult<Void> setPlayMode(PlayerId coordinator, PlayMode mode, Deadline deadline) {
        List<SoapArg> args = List.of(new SoapArg("InstanceID", INSTANCE), new SoapArg("NewPlayMode", mode.name()));
        return calls.call(coordinator, Action.SET_PLAY_MODE, args, deadline, out -> null);
    }

    /**
     * Removes tracks from the queue ({@code RemoveTrackRangeFromQueue}). The {@code UpdateID} of 0, taken to mean
     * whatever the queue is now, is SoCo's; in probe 12.0 the speaker accepted it and went on playing the current
     * track under its new number. A queue edited in an app meanwhile is untested.
     *
     * @param coordinator the player whose queue it is
     * @param first the first track to remove, from 1
     * @param count how many
     * @param deadline when the call must be over
     * @return nothing, or why it failed
     */
    CallResult<Void> removeTracks(PlayerId coordinator, int first, int count, Deadline deadline) {
        List<SoapArg> args = List.of(new SoapArg("InstanceID", INSTANCE), new SoapArg("UpdateID", "0"),
            new SoapArg("StartingIndex", Integer.toString(first)),
            new SoapArg("NumberOfTracks", Integer.toString(count)));
        return calls.call(coordinator, Action.REMOVE_TRACK_RANGE, args, deadline, out -> null);
    }
}
