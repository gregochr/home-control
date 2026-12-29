package org.gregochr.home.sonos.testing;

import java.net.InetAddress;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.relay.Ending;
import org.gregochr.home.sonos.relay.RelayStation;
import org.gregochr.home.sonos.relay.StationAddress;
import org.gregochr.home.sonos.relay.Verdict;

/** A station that is whatever a test says it is: nothing is opened and nothing waits. */
public final class FakeStation implements RelayStation {

    /** Where a listener nothing is said about comes from: an address of no known speaker. */
    private static final InetAddress SOMEONE = InetAddress.ofLiteral("192.0.2.200");

    private volatile boolean listening;
    private volatile Set<InetAddress> from = Set.of();
    private volatile Set<InetAddress> connectedFrom;

    private final StationAddress address;
    private final AtomicInteger audioAsked = new AtomicInteger();
    private volatile Runnable onAwaitAudio = () -> { };
    private volatile Runnable onAwaitVerdict = () -> { };
    private volatile Duration audioPatience;
    private volatile Duration verdictPatience;
    /** The verdict, at once. */
    public volatile Verdict verdict = Verdict.SUITABLE;
    /** Whether audio arrives in time. */
    public volatile boolean audio = true;
    /** How long there has been no audio. */
    public volatile Duration silence = Duration.ZERO;
    /** The failed joins in the last ten minutes. */
    public volatile int failedJoins;
    /** Whether the speaker connected. */
    public volatile boolean connected = true;
    /** Whether a speaker was turned away for want of a place. */
    public volatile boolean refused;
    /** How connections ended. */
    public volatile List<Ending> endings = List.of();

    public FakeStation(StationAddress address) {
        this.address = address;
    }

    /** The address it was made for. */
    public StationAddress address() {
        return address;
    }

    /** How long the last wait for audio was allowed. */
    public Duration audioPatience() {
        return audioPatience;
    }

    /** How long the last wait for the verdict was allowed. */
    public Duration verdictPatience() {
        return verdictPatience;
    }

    /** How many times audio was waited for. */
    public int audioAsked() {
        return audioAsked.get();
    }

    /** Runs an action inside each wait for audio. */
    public void onAwaitAudio(Runnable action) {
        this.onAwaitAudio = action;
    }

    /** Runs an action inside each wait for the verdict. */
    public void onAwaitVerdict(Runnable action) {
        this.onAwaitVerdict = action;
    }

    @Override
    public boolean awaitAudio(Deadline deadline) {
        audioAsked.incrementAndGet();
        audioPatience = deadline.remaining();
        onAwaitAudio.run();
        return audio;
    }

    @Override
    public Verdict awaitVerdict(Deadline deadline) {
        verdictPatience = deadline.remaining();
        onAwaitVerdict.run();
        return verdict;
    }

    @Override
    public Verdict verdict() {
        return verdict;
    }

    @Override
    public Duration silence() {
        return silence;
    }

    @Override
    public int failedJoins() {
        return failedJoins;
    }

    @Override
    public boolean connectedSince(InetAddress from, long since) {
        return connectedFrom == null ? connected : connectedFrom.contains(from);
    }

    /** Whether a connected speaker takes audio: a test sets it false for one that connects and takes none. */
    public volatile boolean taking = true;

    /** A speaker that connected, and is on the line no longer: nothing is being served. */
    public volatile boolean hungUp;
    /** The listener connected before anything a test asks about. */
    public volatile boolean oldListener;
    /** The last time audio went to the speaker, or null while it goes on going. */
    public volatile Long lastTook;

    @Override
    public boolean tookSince(Predicate<InetAddress> from, long since, boolean connectedSince) {
        if (connectedSince && oldListener) {
            return false;
        }
        boolean someone = connectedFrom == null ? connected : connectedFrom.stream().anyMatch(from);
        return taking && someone && (lastTook == null || lastTook - since >= 0);
    }

    /** Says which addresses have connected, in place of {@link #connected} for them all. */
    public void connectedFrom(InetAddress... addresses) {
        this.connectedFrom = Set.of(addresses);
    }

    /** Says which addresses are being served now. */
    public void listensFrom(InetAddress... addresses) {
        this.from = Set.of(addresses);
    }

    @Override
    public Set<InetAddress> listeningFrom() {
        boolean someone = listening || connected && connectedFrom == null && !hungUp;
        return from.isEmpty() && someone ? Set.of(SOMEONE) : from;
    }

    @Override
    public List<Ending> endings() {
        return endings;
    }

    /** Sets whether a speaker is being served. */
    public void listening(boolean served) {
        this.listening = served;
    }

    @Override
    public boolean listening() {
        return listening || !from.isEmpty();
    }

    @Override
    public boolean refused() {
        return refused;
    }
}
