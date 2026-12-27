package org.gregochr.home.sonos.upnp;

import java.time.Duration;
import java.util.Optional;

import org.gregochr.home.sonos.device.ItemTarget;
import org.gregochr.home.sonos.device.Step;

/**
 * A SOAP action the client sends.
 *
 * <p>Whether it is idempotent says whether a connection reset before any response bytes may be retried at once on a
 * new connection: only a call that leaves the same state when repeated is. {@code Next} and {@code Previous} would
 * act twice.
 */
public enum Action {

    /** {@code GetZoneGroupState}. */
    GET_ZONE_GROUP_STATE(Service.ZONE_GROUP_TOPOLOGY, "GetZoneGroupState", Step.READ_TOPOLOGY, true),

    /** {@code GetTransportInfo}. */
    GET_TRANSPORT_INFO(Service.AV_TRANSPORT, "GetTransportInfo", Step.TRANSPORT_INFO, true),

    /** {@code GetMediaInfo}. */
    GET_MEDIA_INFO(Service.AV_TRANSPORT, "GetMediaInfo", Step.MEDIA_INFO, true),

    /** {@code GetPositionInfo}. */
    GET_POSITION_INFO(Service.AV_TRANSPORT, "GetPositionInfo", Step.POSITION_INFO, true),

    /** {@code Play}. */
    PLAY(Service.AV_TRANSPORT, "Play", Step.PLAY, true),

    /** {@code Pause}. */
    PAUSE(Service.AV_TRANSPORT, "Pause", Step.PAUSE, true),

    /** {@code Next}: never retried. */
    NEXT(Service.AV_TRANSPORT, "Next", Step.NEXT, false),

    /** {@code Previous}: never retried. */
    PREVIOUS(Service.AV_TRANSPORT, "Previous", Step.PREVIOUS, false),

    /** {@code GetVolume}. */
    GET_VOLUME(Service.RENDERING_CONTROL, "GetVolume", Step.GET_VOLUME, true),

    /** {@code SetVolume}, to an absolute value. */
    SET_VOLUME(Service.RENDERING_CONTROL, "SetVolume", Step.SET_VOLUME, true),

    /** {@code GetMute}. */
    GET_MUTE(Service.RENDERING_CONTROL, "GetMute", Step.GET_MUTE, true),

    /** {@code SetMute}, to an absolute value. */
    SET_MUTE(Service.RENDERING_CONTROL, "SetMute", Step.SET_MUTE, true),

    /** {@code GetOutputFixed}. */
    GET_OUTPUT_FIXED(Service.RENDERING_CONTROL, "GetOutputFixed", Step.GET_OUTPUT_FIXED, true),

    /** {@code Browse}. */
    BROWSE(Service.CONTENT_DIRECTORY, "Browse", Step.BROWSE, true),

    /** {@code SetAVTransportURI} with an {@code x-rincon:} URI: the player joins that coordinator's group. */
    JOIN(Service.AV_TRANSPORT, "SetAVTransportURI", Step.JOIN, true),

    /** {@code BecomeCoordinatorOfStandaloneGroup}: a room already alone stays alone. */
    LEAVE(Service.AV_TRANSPORT, "BecomeCoordinatorOfStandaloneGroup", Step.LEAVE, true),

    /** {@code SetAVTransportURI} with something to play: setting the same URI twice is the same state. */
    SET_AV_TRANSPORT_URI(Service.AV_TRANSPORT, "SetAVTransportURI", Step.SET_URI, true),

    /** {@code AddURIToQueue}: never retried, because it would add twice. */
    ADD_URI_TO_QUEUE(Service.AV_TRANSPORT, "AddURIToQueue", Step.ADD_TO_QUEUE, false),

    /** {@code AddURIToQueue} of a music service's item, which may take long; never retried. */
    ADD_ITEM_TO_QUEUE(Service.AV_TRANSPORT, "AddURIToQueue", Step.ADD_TO_QUEUE, false, ItemTarget.ADD_LIMIT),

    /** {@code RemoveTrackRangeFromQueue}: never retried, because it would remove more. */
    REMOVE_TRACK_RANGE(Service.AV_TRANSPORT, "RemoveTrackRangeFromQueue", Step.REMOVE_TRACKS, false),

    /** {@code GetTransportSettings}. */
    GET_TRANSPORT_SETTINGS(Service.AV_TRANSPORT, "GetTransportSettings", Step.TRANSPORT_SETTINGS, true),

    /** {@code SetPlayMode}, to one named mode: setting it twice is the same state. */
    SET_PLAY_MODE(Service.AV_TRANSPORT, "SetPlayMode", Step.SET_PLAY_MODE, true),

    /** {@code Seek} to an absolute track number. */
    SEEK(Service.AV_TRANSPORT, "Seek", Step.SEEK, true),

    /** {@code GetHouseholdID}. */
    GET_HOUSEHOLD_ID(Service.DEVICE_PROPERTIES, "GetHouseholdID", Step.HOUSEHOLD_ID, true);

    private final Service service;
    private final String soapName;
    private final Step step;
    private final boolean idempotent;
    private final Duration limit;

    Action(Service service, String soapName, Step step, boolean idempotent) {
        this(service, soapName, step, idempotent, null);
    }

    Action(Service service, String soapName, Step step, boolean idempotent, Duration limit) {
        this.service = service;
        this.soapName = soapName;
        this.step = step;
        this.idempotent = idempotent;
        this.limit = limit;
    }

    /**
     * The limit of one call of this action, where it differs from the client's own.
     *
     * @return the limit, or empty for the client's
     */
    public Optional<Duration> limit() {
        return Optional.ofNullable(limit);
    }

    /**
     * The service the action belongs to.
     *
     * @return the service
     */
    public Service service() {
        return service;
    }

    /**
     * The action's name in the envelope.
     *
     * @return for example {@code Play}
     */
    public String soapName() {
        return soapName;
    }

    /**
     * The step a failed call is reported at.
     *
     * @return the step
     */
    public Step step() {
        return step;
    }

    /**
     * Whether repeating the call leaves the same state, so a stale connection may be retried.
     *
     * @return true if it may be retried
     */
    public boolean idempotent() {
        return idempotent;
    }

    /**
     * The {@code SOAPACTION} header's value, quotes included.
     *
     * @return for example {@code "urn:schemas-upnp-org:service:AVTransport:1#Play"}
     */
    public String soapActionHeader() {
        return "\"" + service.urn() + "#" + soapName + "\"";
    }
}
