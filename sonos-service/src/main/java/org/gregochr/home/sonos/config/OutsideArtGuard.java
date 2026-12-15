package org.gregochr.home.sonos.config;

import java.util.Set;
import java.util.function.BooleanSupplier;

import org.gregochr.home.sonos.device.ArtRules;
import org.gregochr.home.sonos.device.OutsideMode;
import org.gregochr.home.sonos.room.SonosSettings;
import org.gregochr.home.sonos.upnp.OutsideTlsChannel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The start-up check behind outside art (ADR-0032): the client never checks revocation and never lets a certificate
 * make the JDK fetch a URL, because such a fetch would be unpinned. If a JDK setting would make it do so
 * ({@code com.sun.security.enableAIAcaIssuers}, {@code ocsp.enable}, {@code com.sun.security.enableCRLDP} or
 * {@code com.sun.net.ssl.checkRevocation}), outside art is switched off for this run, with one warning that names no
 * host. The owner's setting is not changed on disk.
 */
final class OutsideArtGuard {

    private static final Logger LOG = LoggerFactory.getLogger(OutsideArtGuard.class);

    private OutsideArtGuard() {
    }

    /**
     * Checks the settings against the JDK's own, as they are now.
     *
     * @param settings the owner's configuration
     * @return the same settings, or a copy with outside art off
     */
    static SonosSettings checked(SonosSettings settings) {
        return checked(settings, OutsideTlsChannel::certificateFetchesAreOff);
    }

    /**
     * Checks the settings against a test of the JDK's settings.
     *
     * @param settings the owner's configuration
     * @param certificateFetchesAreOff tells whether every JDK setting that lets a certificate cause a fetch is off
     * @return the same settings, or, if outside art was on and the test says a fetch is possible, a copy with it off
     */
    static SonosSettings checked(SonosSettings settings, BooleanSupplier certificateFetchesAreOff) {
        if (settings.artRules().mode() == OutsideMode.OFF || certificateFetchesAreOff.getAsBoolean()) {
            return settings;
        }
        LOG.warn("Outside art is switched off: a JDK setting (AIA chasing, OCSP, CRL distribution points or a "
            + "revocation check) would let a certificate make the service fetch a URL it does not control");
        return settings.withArtRules(new ArtRules(OutsideMode.OFF, Set.of()));
    }
}
