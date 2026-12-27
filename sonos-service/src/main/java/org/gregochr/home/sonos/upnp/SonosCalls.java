package org.gregochr.home.sonos.upnp;

import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Deadlines;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouritePlay;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.StreamTarget;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.device.TrackState;
import org.gregochr.home.sonos.device.TransportState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The single UPnP calls (STEP-4, "Calls"), each mapped to a {@link CallResult} at its {@link Step}. A call names
 * a player, which a {@link PlayerLocator} turns into an address; a call for a player the locator does not know is
 * unreachable ({@code NO_ROUTE}). A call logs its action, the player's hashed id and the kind of result:
 * never a body, a URI or metadata.
 */
public final class SonosCalls implements RelayCalls {

    private static final Logger LOG = LoggerFactory.getLogger(SonosCalls.class);
    private static final String INSTANCE = "0";
    private static final String MASTER = "Master";
    private static final int PAGE_SIZE = 100;
    private static final int MAX_FAVOURITES = 500;
    private static final int MAX_VOLUME = 100;
    private static final Pattern HOUSEHOLD = Pattern.compile("[A-Za-z0-9_.-]{1,64}");
    private static final String NO_PLAYER = "-";

    private final SpeakerClient client;
    private final PlayerLocator locator;
    private final ZoneGroupStateParser zoneGroupParser;
    private final TransportStates transportStates;

    /** Turns a response's output arguments into a value. */
    @FunctionalInterface
    private interface Reading<T> {
        T read(Map<String, String> out) throws XmlRejectedException;
    }

    /**
     * Creates the calls.
     *
     * @param client sends requests to speakers
     * @param locator says where a player is
     * @param zoneGroupParser reads zone group states
     * @param transportStates maps transport state names
     */
    public SonosCalls(SpeakerClient client, PlayerLocator locator, ZoneGroupStateParser zoneGroupParser,
                      TransportStates transportStates) {
        this.client = client;
        this.locator = locator;
        this.zoneGroupParser = zoneGroupParser;
        this.transportStates = transportStates;
    }

    @Override
    public CallResult<Topology> readTopology(PlayerId from, Deadline deadline) {
        return call(from, Action.GET_ZONE_GROUP_STATE, List.of(), deadline,
            out -> zoneGroupParser.parse(required(out, "ZoneGroupState")));
    }

    @Override
    public CallResult<TransportState> transportInfo(PlayerId player, Deadline deadline) {
        return call(player, Action.GET_TRANSPORT_INFO, instance(), deadline,
            out -> transportStates.map(required(out, "CurrentTransportState")));
    }

    @Override
    public CallResult<Void> play(PlayerId coordinator, Deadline deadline) {
        return call(coordinator, Action.PLAY, List.of(new SoapArg("InstanceID", INSTANCE),
            new SoapArg("Speed", "1")), deadline, out -> null);
    }

    @Override
    public CallResult<Void> pause(PlayerId coordinator, Deadline deadline) {
        return call(coordinator, Action.PAUSE, instance(), deadline, out -> null);
    }

    @Override
    public CallResult<Void> next(PlayerId coordinator, Deadline deadline) {
        return call(coordinator, Action.NEXT, instance(), deadline, out -> null);
    }

    @Override
    public CallResult<Void> previous(PlayerId coordinator, Deadline deadline) {
        return call(coordinator, Action.PREVIOUS, instance(), deadline, out -> null);
    }

    @Override
    public CallResult<Integer> volume(PlayerId player, Deadline deadline) {
        return call(player, Action.GET_VOLUME, master(), deadline, out -> {
            Optional<Integer> volume = volumeOf(required(out, "CurrentVolume"));
            return volume.orElseThrow(() -> new XmlRejectedException(Rejection.UNEXPECTED_STRUCTURE));
        });
    }

    /**
     * {@inheritDoc}
     *
     * @throws IllegalArgumentException if the volume is not from 0 to 100, which a caller must check first
     */
    @Override
    public CallResult<Void> setVolume(PlayerId player, int volume, Deadline deadline) {
        if (volume < 0 || volume > MAX_VOLUME) {
            throw new IllegalArgumentException("A volume is from 0 to " + MAX_VOLUME + ": " + volume);
        }
        List<SoapArg> args = List.of(new SoapArg("InstanceID", INSTANCE), new SoapArg("Channel", MASTER),
            new SoapArg("DesiredVolume", Integer.toString(volume)));
        return call(player, Action.SET_VOLUME, args, deadline, out -> null);
    }

    @Override
    public CallResult<Void> setMute(PlayerId player, boolean muted, Deadline deadline) {
        List<SoapArg> args = List.of(new SoapArg("InstanceID", INSTANCE), new SoapArg("Channel", MASTER),
            new SoapArg("DesiredMute", muted ? "1" : "0"));
        return call(player, Action.SET_MUTE, args, deadline, out -> null);
    }

    @Override
    public CallResult<Void> join(PlayerId player, PlayerId coordinator, Deadline deadline) {
        return call(player, Action.JOIN, uriArgs("x-rincon:" + coordinator.uuid(), ""), deadline, out -> null);
    }

    @Override
    public CallResult<Void> leave(PlayerId player, Deadline deadline) {
        return call(player, Action.LEAVE, instance(), deadline, out -> null);
    }

    @Override
    public SonosCalls speaker() {
        return this;
    }

    @Override
    public CallResult<FavouritePlay> playFavourite(PlayerId coordinator, String favouriteId, Deadlines deadlines) {
        return new FavouritePlays(this).play(coordinator, favouriteId, deadlines);
    }

    @Override
    public CallResult<Void> playStream(PlayerId coordinator, StreamTarget stream, Deadlines deadlines) {
        return new FavouritePlays(this).stream(coordinator, stream, deadlines);
    }

    /**
     * Loads a URI and its metadata ({@code SetAVTransportURI}).
     *
     * @param coordinator the player to load
     * @param uri what to load
     * @param metadata its metadata, possibly empty
     * @param deadline when the call must be over
     * @return nothing, or why it failed
     */
    CallResult<Void> setUri(PlayerId coordinator, String uri, String metadata, Deadline deadline) {
        return call(coordinator, Action.SET_AV_TRANSPORT_URI, uriArgs(uri, metadata), deadline, out -> null);
    }

    /**
     * Appends a URI to the queue as the next track ({@code AddURIToQueue}).
     *
     * @param coordinator the player whose queue it is
     * @param uri what to append
     * @param metadata its metadata, possibly empty
     * @param deadline when the call must be over
     * @return the number of the first track added
     */
    CallResult<Integer> addToQueue(PlayerId coordinator, String uri, String metadata, Deadline deadline) {
        List<SoapArg> args = List.of(new SoapArg("InstanceID", INSTANCE), new SoapArg("EnqueuedURI", uri),
            new SoapArg("EnqueuedURIMetaData", metadata), new SoapArg("DesiredFirstTrackNumberEnqueued", "0"),
            new SoapArg("EnqueueAsNext", "1"));
        return call(coordinator, Action.ADD_URI_TO_QUEUE, args, deadline, out -> {
            Optional<Integer> track = positive(required(out, "FirstTrackNumberEnqueued"));
            return track.orElseThrow(() -> new XmlRejectedException(Rejection.UNEXPECTED_STRUCTURE));
        });
    }

    /**
     * Appends a music service's item at the end of the queue ({@code AddURIToQueue}, not as next). An answer that
     * says no track was added is no use.
     *
     * <p>That {@code EnqueueAsNext} 0 with no wanted position puts the tracks at the end of the queue is assumed, and
     * probe 12.0 has still to confirm it: the clearing of the earlier tracks depends on it.
     *
     * @param coordinator the player whose queue it is
     * @param uri what to append
     * @param metadata its metadata
     * @param deadline when the call must be over
     * @return the number of the first track added
     */
    CallResult<Integer> addItemToQueue(PlayerId coordinator, String uri, String metadata, Deadline deadline) {
        List<SoapArg> args = List.of(new SoapArg("InstanceID", INSTANCE), new SoapArg("EnqueuedURI", uri),
            new SoapArg("EnqueuedURIMetaData", metadata), new SoapArg("DesiredFirstTrackNumberEnqueued", "0"),
            new SoapArg("EnqueueAsNext", "0"));
        return call(coordinator, Action.ADD_ITEM_TO_QUEUE, args, deadline, out -> {
            Optional<Integer> added = positive(required(out, "NumTracksAdded"));
            Optional<Integer> first = positive(required(out, "FirstTrackNumberEnqueued"));
            return added.flatMap(count -> first)
                .orElseThrow(() -> new XmlRejectedException(Rejection.UNEXPECTED_STRUCTURE));
        });
    }

    /**
     * Removes tracks from the queue ({@code RemoveTrackRangeFromQueue}). The {@code UpdateID} of 0, which is taken
     * to mean whatever the queue is now, is SoCo's and still to be confirmed by probe 12.0.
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
        return call(coordinator, Action.REMOVE_TRACK_RANGE, args, deadline, out -> null);
    }

    /**
     * Moves to a track of the queue ({@code Seek}).
     *
     * @param coordinator the player whose queue it is
     * @param track the track number, from 1
     * @param deadline when the call must be over
     * @return nothing, or why it failed
     */
    CallResult<Void> seek(PlayerId coordinator, int track, Deadline deadline) {
        List<SoapArg> args = List.of(new SoapArg("InstanceID", INSTANCE), new SoapArg("Unit", "TRACK_NR"),
            new SoapArg("Target", Integer.toString(track)));
        return call(coordinator, Action.SEEK, args, deadline, out -> null);
    }

    @Override
    public CallResult<List<Favourite>> favourites(PlayerId from, Deadline deadline) {
        return favourites(from, Deadlines.fixed(deadline));
    }

    /** As {@link #favourites(PlayerId, Deadline)}, with each page of the browse given its own deadline. */
    CallResult<List<Favourite>> favourites(PlayerId from, Deadlines deadlines) {
        List<Favourite> all = new ArrayList<>();
        int start = 0;
        while (true) {
            CallResult<BrowseParser.Page> answer = call(from, Action.BROWSE, browseArgs(start), deadlines.next(),
                BrowseParser::parse);
            if (!(answer instanceof CallResult.Ok<BrowseParser.Page> ok)) {
                return ((CallResult.Failure<BrowseParser.Page>) answer).retype();
            }
            BrowseParser.Page page = ok.value();
            all.addAll(page.favourites());
            start += page.numberReturned();
            if (page.numberReturned() == 0 || page.favourites().isEmpty() || start >= page.totalMatches()
                || start >= MAX_FAVOURITES || all.size() >= MAX_FAVOURITES) {
                break;
            }
        }
        return new CallResult.Ok<>(List.copyOf(all.subList(0, Math.min(all.size(), MAX_FAVOURITES))));
    }

    /**
     * Reads what the player is loaded with ({@code GetMediaInfo}): its AVTransport URI and the metadata it was
     * started with.
     *
     * @param player the player
     * @param deadline when the call must be over
     * @return a partial report holding the URI, its kind and the metadata
     */
    public CallResult<PlayerReport> mediaInfo(PlayerId player, Deadline deadline) {
        return call(player, Action.GET_MEDIA_INFO, instance(), deadline, out -> {
            String uri = required(out, "CurrentURI");
            String metadata = out.get("CurrentURIMetaData");
            return new PlayerReport(null, uri, SourceKinds.of(uri),
                metadata == null || metadata.isBlank() ? "" : metadata, null, null, TrackState.ABSENT, null, null,
                null, DidlParser.artOf(metadata), null);
        });
    }

    /**
     * Reads the current track ({@code GetPositionInfo}).
     *
     * @param player the player
     * @param deadline when the call must be over
     * @return a partial report holding the track's URI and its text
     */
    public CallResult<PlayerReport> positionInfo(PlayerId player, Deadline deadline) {
        return call(player, Action.GET_POSITION_INFO, instance(), deadline, out -> {
            return new PlayerReport(null, null, null, null, null, required(out, "TrackURI"),
                DidlParser.trackState(out.get("TrackMetaData")), null, null, null);
        });
    }

    @Override
    public CallResult<Boolean> mute(PlayerId player, Deadline deadline) {
        return call(player, Action.GET_MUTE, master(), deadline, out -> flag(required(out, "CurrentMute")));
    }

    /**
     * Reads whether the player's output volume is fixed.
     *
     * @param player the player
     * @param deadline when the call must be over
     * @return true if the volume is fixed
     */
    public CallResult<Boolean> outputFixed(PlayerId player, Deadline deadline) {
        return call(player, Action.GET_OUTPUT_FIXED, instance(), deadline,
            out -> flag(required(out, "CurrentFixed")));
    }

    /**
     * Reads the household id from the speaker at an address, which is how a household is confirmed before any
     * topology is known.
     *
     * @param target the speaker's address
     * @param deadline when the call must be over
     * @return the household id
     */
    public CallResult<String> householdId(InetSocketAddress target, Deadline deadline) {
        CallResult<String> result = client.soap(target, Action.GET_HOUSEHOLD_ID, List.of(), deadline)
            .flatMap(out -> parse(out, Step.HOUSEHOLD_ID, SonosCalls::household));
        LOG.debug("Sonos call action={} player={} result={}", Action.GET_HOUSEHOLD_ID.soapName(), NO_PLAYER,
            result.kind());
        return result;
    }

    /**
     * Fetches and reads the device description of the speaker at an address.
     *
     * @param target the speaker's address
     * @param deadline when the call must be over
     * @return the model and the unique device name
     */
    public CallResult<DeviceDescription> deviceDescription(InetSocketAddress target, Deadline deadline) {
        CallResult<DeviceDescription> result = client
            .get(target, "/xml/device_description.xml", Step.DEVICE_DESCRIPTION, deadline)
            .flatMap(text -> {
                try {
                    return new CallResult.Ok<>(DeviceDescriptionParser.parse(text));
                } catch (XmlRejectedException e) {
                    return new CallResult.BadAnswer<>(Step.DEVICE_DESCRIPTION, e.rejection().badReason());
                }
            });
        LOG.debug("Sonos call action={} player={} result={}", "DeviceDescription", NO_PLAYER, result.kind());
        return result;
    }

    @Override
    public CallResult<String> model(PlayerId player, Deadline deadline) {
        return locator.addressOf(player)
            .map(target -> deviceDescription(target, deadline).map(DeviceDescription::modelName))
            .orElseGet(() -> CallResult.noRoute(Step.DEVICE_DESCRIPTION));
    }

    private <T> CallResult<T> call(PlayerId player, Action action, List<SoapArg> args, Deadline deadline,
                                   Reading<T> reading) {
        Optional<InetSocketAddress> address = locator.addressOf(player);
        CallResult<T> result = address
            .map(target -> client.soap(target, action, args, deadline)
                .flatMap(out -> parse(out, action.step(), reading)))
            .orElseGet(() -> CallResult.noRoute(action.step()));
        LOG.debug("Sonos call action={} player={} result={}", action.soapName(), player.hashed(), result.kind());
        return result;
    }

    private static <T> CallResult<T> parse(Map<String, String> out, Step step, Reading<T> reading) {
        try {
            return new CallResult.Ok<>(reading.read(out));
        } catch (XmlRejectedException e) {
            return new CallResult.BadAnswer<>(step, e.rejection().badReason());
        }
    }

    private static String required(Map<String, String> out, String name) throws XmlRejectedException {
        String value = out.get(name);
        if (value == null) {
            throw new XmlRejectedException(Rejection.UNEXPECTED_STRUCTURE);
        }
        return value;
    }

    private static String household(Map<String, String> out) throws XmlRejectedException {
        String id = required(out, "CurrentHouseholdID").strip();
        if (!HOUSEHOLD.matcher(id).matches()) {
            throw new XmlRejectedException(Rejection.UNEXPECTED_STRUCTURE);
        }
        return id;
    }

    private static Optional<Integer> volumeOf(String text) {
        try {
            int volume = Integer.parseInt(text.strip());
            return volume >= 0 && volume <= MAX_VOLUME ? Optional.of(volume) : Optional.empty();
        } catch (NumberFormatException e) {
            // Not a number: the answer is no use.
            return Optional.empty();
        }
    }

    private static Optional<Integer> positive(String text) {
        try {
            int number = Integer.parseInt(text.strip());
            return number >= 1 ? Optional.of(number) : Optional.empty();
        } catch (NumberFormatException e) {
            // Not a number: the answer is no use.
            return Optional.empty();
        }
    }

    private static boolean flag(String text) throws XmlRejectedException {
        return switch (text.strip()) {
            case "1" -> true;
            case "0" -> false;
            default -> throw new XmlRejectedException(Rejection.UNEXPECTED_STRUCTURE);
        };
    }

    private static List<SoapArg> instance() {
        return List.of(new SoapArg("InstanceID", INSTANCE));
    }

    private static List<SoapArg> uriArgs(String uri, String metadata) {
        return List.of(new SoapArg("InstanceID", INSTANCE), new SoapArg("CurrentURI", uri),
            new SoapArg("CurrentURIMetaData", metadata));
    }

    private static List<SoapArg> master() {
        return List.of(new SoapArg("InstanceID", INSTANCE), new SoapArg("Channel", MASTER));
    }

    private static List<SoapArg> browseArgs(int start) {
        return List.of(new SoapArg("ObjectID", "FV:2"), new SoapArg("BrowseFlag", "BrowseDirectChildren"),
            new SoapArg("Filter", "*"), new SoapArg("StartingIndex", Integer.toString(start)),
            new SoapArg("RequestedCount", Integer.toString(PAGE_SIZE)), new SoapArg("SortCriteria", ""));
    }
}
