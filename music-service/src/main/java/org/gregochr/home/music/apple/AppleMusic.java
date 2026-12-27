package org.gregochr.home.music.apple;

import java.util.function.LongSupplier;

import org.gregochr.home.music.provider.ArtistNames;
import org.gregochr.home.music.provider.Searcher;
import org.gregochr.home.platform.core.time.Scheduler;

/**
 * Apple's search and names (docs/STEP-12B.md section 4, ADR-0042). The one package that calls anyone. Without a
 * country nothing is asked of Apple. What Apple says is kept in memory only.
 */
public final class AppleMusic implements AutoCloseable {

    private final AppleTransport transport;
    private final CallGate gate;
    private final Searcher searcher;
    private final ArtistNames names;
    private final ArtistLookups lookups;

    private AppleMusic(AppleSeams seams, CallGate gate, Searcher searcher, ArtistNames names,
            ArtistLookups lookups) {
        this.transport = seams.transport();
        this.gate = gate;
        this.searcher = searcher;
        this.names = names;
        this.lookups = lookups;
    }

    /**
     * Sets Apple up, or leaves it off.
     *
     * @param country the two letters of the store, or null to ask Apple nothing
     * @param seams how calls are sent and run
     * @param scheduler delays lookups
     * @param ticker the monotonic ticker
     * @return the set-up
     */
    public static AppleMusic open(String country, AppleSeams seams, Scheduler scheduler, LongSupplier ticker) {
        CallGate gate = new CallGate(ticker, seams.waiter());
        if (country == null) {
            AppleOff off = new AppleOff();
            return new AppleMusic(seams, gate, off, off, null);
        }
        AppleApi api = new AppleApi(seams.transport(), country);
        ArtistLookups lookups = new ArtistLookups(api, gate, scheduler, ticker, seams.worker());
        return new AppleMusic(seams, gate, new AppleSearcher(api, gate, new SearchCache(ticker), ticker), lookups,
            lookups);
    }

    /**
     * The search.
     *
     * @return the searcher
     */
    public Searcher searcher() {
        return searcher;
    }

    /**
     * The artists of the list's items.
     *
     * @return the names
     */
    public ArtistNames names() {
        return names;
    }

    /**
     * Starts looking names up.
     *
     * @param changed told when a name has changed
     */
    public void start(Runnable changed) {
        if (lookups != null) {
            lookups.start(changed);
        }
    }

    /** Stops: nothing more is told, and those waiting for a turn are let go. */
    public void stop() {
        gate.close();
        if (lookups != null) {
            lookups.stop();
        }
    }

    @Override
    public void close() {
        stop();
        transport.close();
    }
}
