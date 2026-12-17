package org.gregochr.home.sonos.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.gregochr.home.sonos.device.ArtRules;
import org.gregochr.home.sonos.device.OutsideHost;
import org.gregochr.home.sonos.device.OutsideMode;
import org.gregochr.home.sonos.room.SonosSettings;
import org.gregochr.home.sonos.testing.LogCapture;
import org.gregochr.home.sonos.testing.TestSettings;
import org.junit.jupiter.api.Test;

/**
 * The start-up check behind outside art (ADR-0032): if a JDK setting would let a certificate make the service fetch a
 * URL, outside art is switched off for the run, with one warning that names no host.
 */
class OutsideArtGuardTest {

    private static final String SWITCH = "com.sun.security.enableCRLDP";
    private static final OutsideHost ART = new OutsideHost("art.example.com");

    private static SonosSettings settings(ArtRules rules) {
        return TestSettings.defaults().withArtRules(rules);
    }

    @Test
    void withEveryCertificateFetchOffTheSettingsAreKeptAndNothingIsLogged() {
        SonosSettings given = settings(ArtRules.defaults());

        try (LogCapture logs = new LogCapture(OutsideArtGuard.class)) {
            assertThat(OutsideArtGuard.checked(given, () -> true)).isSameAs(given);

            assertThat(logs.everything()).isEmpty();
        }
    }

    @Test
    void anAlreadyOffSettingIsKeptAndNothingIsLoggedWhateverTheJdkSays() {
        SonosSettings given = settings(new ArtRules(OutsideMode.OFF, Set.of()));

        try (LogCapture logs = new LogCapture(OutsideArtGuard.class)) {
            assertThat(OutsideArtGuard.checked(given, () -> false)).isSameAs(given);

            assertThat(logs.everything()).isEmpty();
        }
    }

    @Test
    void whenACertificateCouldCauseAFetchOutsideArtIsOffWithOneWarningThatNamesNoHost() {
        SonosSettings given = settings(new ArtRules(OutsideMode.LISTED, Set.of(ART)));

        try (LogCapture logs = new LogCapture(OutsideArtGuard.class)) {
            SonosSettings checked = OutsideArtGuard.checked(given, () -> false);

            assertThat(checked.artRules()).isEqualTo(new ArtRules(OutsideMode.OFF, Set.of()));
            assertThat(checked.artRules().parse("https://art.example.com/a.png")).isEmpty();
            assertThat(checked.withArtRules(given.artRules())).isEqualTo(given);
            assertThat(logs.everything()).hasSize(1).allSatisfy(line -> assertThat(line)
                .startsWith("Outside art is switched off").doesNotContain("example"));
        }
    }

    @Test
    void theRealJdkSwitchesAreRead() {
        String before = System.getProperty(SWITCH);
        SonosSettings given = settings(ArtRules.defaults());
        try {
            assertThat(OutsideArtGuard.checked(given)).isSameAs(given);

            System.setProperty(SWITCH, "true");
            assertThat(OutsideArtGuard.checked(given).artRules().mode()).isEqualTo(OutsideMode.OFF);
        } finally {
            if (before == null) {
                System.clearProperty(SWITCH);
            } else {
                System.setProperty(SWITCH, before);
            }
        }
    }

    @Test
    void theSettingsBeanTurnsOutsideArtOffAtStartUpWhenASwitchIsOnAndChangesNothingElse() {
        SonosProperties properties = new SonosProperties(8781, 3400, 1905, null, List.of(), null, 3, 60, Map.of(),
            null, Duration.ofMinutes(10), new SonosProperties.Pins(Map.of(), Map.of()), true, "224.0.0.251",
            new SonosProperties.Art("any", List.of()), new SonosProperties.Ramps(16));
        String before = System.getProperty(SWITCH);
        try (LogCapture logs = new LogCapture(OutsideArtGuard.class)) {
            SonosSettings normal = new SonosBeans().sonosSettings(properties);
            System.setProperty(SWITCH, "true");
            SonosSettings guarded = new SonosBeans().sonosSettings(properties);

            assertThat(normal.artRules().mode()).isEqualTo(OutsideMode.ANY);
            assertThat(guarded.artRules().mode()).isEqualTo(OutsideMode.OFF);
            assertThat(guarded.withArtRules(normal.artRules())).isEqualTo(normal);
            assertThat(logs.everything()).hasSize(1);
        } finally {
            if (before == null) {
                System.clearProperty(SWITCH);
            } else {
                System.setProperty(SWITCH, before);
            }
        }
    }
}
