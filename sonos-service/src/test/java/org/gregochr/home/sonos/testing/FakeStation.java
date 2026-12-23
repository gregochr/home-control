package org.gregochr.home.sonos.testing;

import java.net.InetAddress;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.relay.Ending;
import org.gregochr.home.sonos.relay.RelayStation;
import org.gregochr.home.sonos.relay.StationAddress;
import org.gregochr.home.sonos.relay.Verdict;

/** A station that is whatever a test says it is: nothing is opened and nothing waits. */
public final class FakeStation implements RelayStation {

    private volatile boolean listening;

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
        return connected;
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
        return listening;
    }

    @Override
    public boolean refused() {
        return refused;
    }
}
