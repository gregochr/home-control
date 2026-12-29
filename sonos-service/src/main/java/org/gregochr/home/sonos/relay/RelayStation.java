package org.gregochr.home.sonos.relay;

import java.net.InetAddress;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

import org.gregochr.home.platform.core.time.Deadline;

/** What the service asks of a station: a seam, so that what decides about reloads is tested without threads. */
public interface RelayStation {

    /**
     * Opens the station if it is not open and waits for audio to flow.
     *
     * @param deadline when to give up
     * @return true if valid audio is flowing
     */
    boolean awaitAudio(Deadline deadline);

    /**
     * Opens the station if it is not open and waits for it to be judged.
     *
     * @param deadline when to give up
     * @return the verdict so far; {@link Verdict#PENDING} means try again later
     */
    Verdict awaitVerdict(Deadline deadline);

    /** The verdict so far. */
    Verdict verdict();

    /** How long there has been no audio; zero when not open. */
    Duration silence();

    /** The joins that found no match in the last ten minutes. */
    int failedJoins();

    /**
     * Whether a listener from an address has connected.
     *
     * @param from the address
     * @param since a ticker reading; only a connection at or after it counts
     * @return true if one has
     */
    boolean connectedSince(InetAddress from, long since);

    /**
     * Whether audio has been sent to a listener.
     *
     * @param from which addresses count
     * @param since a ticker reading; only audio sent at or after it counts
     * @param connectedSince whether only a listener that connected at or after it counts
     * @return true if some has
     */
    boolean tookSince(Predicate<InetAddress> from, long since, boolean connectedSince);

    /** The latest connections that ended, oldest first. */
    List<Ending> endings();

    /**
     * Tells whether any speaker is being served now.
     *
     * @return true if one is
     */
    boolean listening();

    /**
     * The addresses being served now: whose speaker is on this station.
     *
     * @return the addresses
     */
    Set<InetAddress> listeningFrom();

    /**
     * Whether a speaker was last turned away because other stations held all the places.
     *
     * @return true if it was, and the station has not run since
     */
    boolean refused();
}
