package org.gregochr.home.sonos.model;

import java.net.InetAddress;

import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.relay.EndReason;

/**
 * What one speaker really does, and where that is known from. "Assumed" means nothing here has seen a real speaker do
 * it; where its order or answer could go either way, both are drawn, so a clean run does not rest on the guess.
 *
 * <pre>
 * Behaviour                                                       Known from
 * A new address stops it, and that STOPPED is reported            STEP-11 3.1
 * Its states: STOPPED, TRANSITIONING, PLAYING, PAUSED_PLAYBACK    UPnP AVTransport; sonos/lastchange fixtures
 * Play takes it through TRANSITIONING to PLAYING                  UPnP AVTransport; its timing (0.3-1.5 s) assumed
 * One speaker's reports keep their order; some are lost or late   UPnP eventing (SEQ); the delays assumed
 * Back in reach, it reports what it is now                        UPnP eventing, a new subscription's first event
 * It reports the station's real address as its track              STEP-11 1
 * A radio pause reads STOPPED or PAUSED                           STEP-11 11.1 (STOPPED); PAUSED drawn too
 * A silent station stops it once its buffer runs dry              STEP-11 1 (about 19 s); drawn 19-25 s
 * A coordinator that leaves passes the stream to the next         STEP-11 11.7, for a pair only; else assumed
 * A room that joins stops and takes "x-rincon:" of the leader     assumed (order against the grouping drawn)
 * A relayed start connects at once or in 6-11 s, never, or        assumed; all four drawn
 *   connects and gives up later
 * A direct start now and then never starts                        assumed
 * The relay gone, it stops at once or when its buffer runs dry    assumed; both drawn
 * It reports again what it already is, as on a change of title    assumed (STEP-11 1: titles come in the stream)
 * It stops while our Play is still out, or just as the time to     assumed; all drawn
 *   connect ends, or well after
 * A vanished speaker comes back stopped, with its address or not  assumed (both drawn); STEP-11 11.1 saw STOPPED
 * A play in the Sonos app resumes what it holds, or fails on a    assumed
 *   relay address nobody serves
 * PLAYING or TRANSITIONING with no sound; connected, taking none  assumed; all three drawn
 * A failed command may or may not have been carried out           our own client's time-out; both drawn
 * One never sent is known so (no route) or only times out        CallResult's kinds; both drawn
 * An address timed out here is still taken, later                  the timeout is ours alone, so it can happen; how
 *   and the speaker stands stopped, no Play having followed        late is assumed
 * </pre>
 */
final class Speaker {

    /** Says PLAYING with no sound; stays TRANSITIONING; or connects to the relay and takes nothing. */
    enum Hollow { NONE, SAYS_PLAYING, STUCK, TAKES_NOTHING }

    final int number;
    final InetAddress address;
    TransportState state = TransportState.STOPPED;
    String uri = "";
    String track = "";
    boolean reachable = true;
    boolean vanished;
    /** Holds a relay address left by a run that crashed, and the next has loaded nothing there yet. */
    /** When a favourite was last played on the direct address, and when a relay address was last loaded. */
    long directAt = Long.MIN_VALUE / 2;
    long relayedAt = Long.MIN_VALUE / 2;
    /** A person has chosen another source in the app since our last load of it, and nobody has pressed here since. */
    boolean switchedAway;
    /** Our last address was set and no answer came. */
    boolean answerLost;
    long switchedAt = Long.MIN_VALUE / 2;
    /** When the service last read it, and the address and station our last load gave it. */
    long readAt = Long.MIN_VALUE / 2;
    String ourUri = "";
    String ourStation = "";
    /** A load of ours timed out unsent: the address still held counts to the service as the replaced one. */
    boolean replacedByUs;
    /** The address that load was to replace. */
    String replaced = "";
    boolean leftOver;
    /** What the next run was first told or read of a left-over room; and whether a press there wants music. */
    TransportState firstHeard;
    boolean wantedSince;
    /** When a load without a Play last gave it its station's own address for the relay's. */
    long swappedAt;
    /** Raised by every change that ends a start under way. */
    int generation;
    /** The person's play whose music is sounding, or -1. */
    int sounding = -1;
    /** When the service's own start of what sounds was sent; MIN_VALUE if a person started it. */
    long usStartedAt = Long.MIN_VALUE;
    /** A load of ours is under way and has not been shown to start. */
    boolean loading;
    ModelStation station;
    /** What it says it is doing and what comes out differ: no sound, whatever it reports. */
    boolean hollow;
    /** How its next start of ours or anyone's goes wrong, if at all. */
    Hollow armed = Hollow.NONE;
    /** When the last address was set, when its Play was answered, and when a report last showed movement. */
    long setAt;
    long playAnsweredAt = Long.MIN_VALUE;
    long movingShownAt = Long.MIN_VALUE;
    /** The service has been shown the current address playing. */
    boolean loadSeen;
    /** When the last report of this speaker arrives, so that its reports keep their order. */
    long lastDelivery;

    Speaker(int number, InetAddress address) {
        this.number = number;
        this.address = address;
    }

    boolean moving() {
        return state == TransportState.PLAYING || state == TransportState.TRANSITIONING;
    }

    void disconnect() {
        disconnect(EndReason.CLIENT_CLOSED);
    }

    /** Ends its connection to the relay, as the relay would see it end. */
    void disconnect(EndReason reason) {
        if (station != null) {
            station.drop(address, reason);
            station = null;
        }
    }

    /** Whether sound comes out: on the relay only to a listener that takes it, else from a source that works. */
    /**
     * Whether it still holds what a load of ours was to replace. Version 3, section 1: that "never has" sound, even
     * where it is a station's own address.
     */
    boolean holdsReplaced() {
        return replacedByUs && uri.equals(replaced);
    }

    boolean audible() {
        return state == TransportState.PLAYING && !hollow && (!onRelay() || station != null && !station.silentNow());
    }

    /** 3.5: left over and first heard stopped or paused, it is given its station without Play, unless pressed. */
    boolean leftQuiet() {
        return leftOver && !wantedSince
            && (firstHeard == TransportState.STOPPED || firstHeard == TransportState.PAUSED);
    }

    boolean onRelay() {
        return uri.startsWith("x-rincon-mp3radio:");
    }
}
