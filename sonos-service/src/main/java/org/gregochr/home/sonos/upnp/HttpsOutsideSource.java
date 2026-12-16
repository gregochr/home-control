package org.gregochr.home.sonos.upnp;

import java.security.GeneralSecurityException;
import java.time.Duration;
import java.util.Objects;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.ArtRefusal;
import org.gregochr.home.sonos.device.ArtResult;
import org.gregochr.home.sonos.device.Fetched;
import org.gregochr.home.sonos.device.OutsideArtSource;
import org.gregochr.home.sonos.device.OutsideHost;
import org.gregochr.home.sonos.device.OutsideTarget;

/**
 * The {@link OutsideArtSource} the service uses (ADR-0032): {@link OutsideLookups} to resolve a name and judge every
 * address, {@link OutsideArtFetcher} to make the pinned exchange. Every rule about where it may connect is in those
 * two, below the {@code art} layer. It adds only the translation of a lookup into the port's terms.
 */
public final class HttpsOutsideSource implements OutsideArtSource, AutoCloseable {

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(1);
    private static final long MAX_BODY_BYTES = 1024L * 1024L;

    private final OutsideLookups lookups;
    private final OutsideArtFetcher fetcher;

    /**
     * Creates the source.
     *
     * @param lookups resolves and judges names
     * @param fetcher makes the exchange
     */
    public HttpsOutsideSource(OutsideLookups lookups, OutsideArtFetcher fetcher) {
        this.lookups = Objects.requireNonNull(lookups, "lookups");
        this.fetcher = Objects.requireNonNull(fetcher, "fetcher");
    }

    /**
     * Creates the production source: the system resolver, the host's real interfaces, the JDK's default trust store
     * and port 443.
     *
     * @return the source, which closes its lookups and fetcher with it
     * @throws GeneralSecurityException if the default trust store cannot be loaded
     */
    public static HttpsOutsideSource production() throws GeneralSecurityException {
        OutsideChannel channel = new OutsideTlsChannel(OutsideTlsChannel.defaultContext());
        return owning(OutsideLookups.production(), channel);
    }

    /**
     * Takes over the lookups and builds the fetcher over the channel; if that fails the lookups are closed, so
     * nothing opened is left without an owner.
     */
    static HttpsOutsideSource owning(OutsideLookups lookups, OutsideChannel channel) {
        try {
            return new HttpsOutsideSource(lookups, channel);
        } catch (RuntimeException e) {
            lookups.close();
            throw e;
        }
    }

    /** The owning constructor: the source builds its fetcher, so closing the source closes it. */
    private HttpsOutsideSource(OutsideLookups lookups, OutsideChannel channel) {
        this.lookups = lookups;
        this.fetcher = new OutsideArtFetcher(channel, CONNECT_TIMEOUT, MAX_BODY_BYTES);
    }

    /**
     * The lookups. A test hook, for the production wiring test.
     *
     * @return the lookups
     */
    OutsideLookups lookups() {
        return lookups;
    }

    /**
     * The fetcher. A test hook, for the production wiring test.
     *
     * @return the fetcher
     */
    OutsideArtFetcher fetcher() {
        return fetcher;
    }

    @Override
    public Resolution resolve(OutsideHost host, Deadline deadline) {
        return switch (lookups.lookup(host, deadline)) {
            case OutsideLookups.Lookup.Pinned pinned -> new Resolution.Pinned(pinned.address());
            case OutsideLookups.Lookup.NoArt _ -> failed(new ArtResult.Refused(ArtRefusal.ADDRESS));
            case OutsideLookups.Lookup.Busy _ -> failed(new ArtResult.Busy());
            case OutsideLookups.Lookup.TimedOut _ -> failed(new ArtResult.TimedOut());
            case OutsideLookups.Lookup.Interrupted _ -> failed(new ArtResult.Interrupted());
        };
    }

    @Override
    public Fetched fetch(OutsideTarget target, Resolution.Pinned pinned, Deadline deadline) {
        return fetcher.fetch(target, pinned.address(), deadline);
    }

    @Override
    public void close() {
        lookups.close();
        fetcher.close();
    }

    private static Resolution failed(ArtResult result) {
        return new Resolution.Failed(result);
    }
}
