package org.gregochr.home.sonos.model;

import java.net.InetAddress;

import org.gregochr.home.sonos.device.TransportState;

/** What one speaker really does. */
final class Speaker {

    final int number;
    final InetAddress address;
    TransportState state = TransportState.STOPPED;
    String uri = "";
    String track = "";
    boolean reachable = true;
    boolean vanished;
    /** Holds a relay address left by a run that crashed, and the next has loaded nothing there yet. */
    boolean leftOver;
    /** Raised by every change that ends a start under way. */
    int generation;
    /** The person's play whose music is sounding, or -1. */
    int sounding = -1;
    /** When the service's own start of what sounds was sent; MIN_VALUE if a person started it. */
    long usStartedAt = Long.MIN_VALUE;
    /** A load of ours is under way and has not been shown to start. */
    boolean loading;
    ModelStation station;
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
        if (station != null) {
            station.drop(address);
            station = null;
        }
    }

    boolean onRelay() {
        return uri.startsWith("x-rincon-mp3radio:");
    }
}
