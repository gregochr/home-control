package org.gregochr.home.admin.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class AdminSettingsTest {

    private static final String SONOS = "http://127.0.0.1:8781";
    private static final String HUE = "http://127.0.0.1:8782";
    private static final String DECK = "http://127.0.0.1:8783";
    private static final String MUSIC = "http://127.0.0.1:8785";
    private static final Duration REFRESH = Duration.ofSeconds(15);

    private static AdminSettings parse(String sonos, String hue, String deck, Duration refresh) {
        return AdminSettings.parse(new AdminSettings.Raw(sonos, hue, deck, MUSIC, refresh));
    }

    @Test
    void aRefreshThatIsNotWholeSecondsIsRefused() {
        assertThatThrownBy(() -> parse(SONOS, HUE, DECK, Duration.ofMillis(5500)))
            .hasMessage("admin.refresh must be a whole number of seconds");
        assertThatThrownBy(() -> parse(SONOS, HUE, DECK, Duration.ofNanos(1)))
            .hasMessage("admin.refresh must be a whole number of seconds");
    }

    @Test
    void theDefaultsParse() {
        AdminSettings settings = parse(SONOS, HUE, DECK, REFRESH);

        assertThat(settings.sonosUrl()).isEqualTo(URI.create(SONOS));
        assertThat(settings.hueUrl()).isEqualTo(URI.create(HUE));
        assertThat(settings.deck()).contains(URI.create(DECK));
        assertThat(settings.music()).contains(URI.create(MUSIC));
        assertThat(settings.refresh()).isEqualTo(REFRESH);
        assertThat(settings.refreshSeconds()).isEqualTo(15);
    }

    @Test
    void theClientIdIsFixed() {
        assertThat(AdminSettings.CLIENT_ID).isEqualTo("admin");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    void aBlankDeckUrlHidesTheDeckCard(String blank) {
        assertThat(parse(SONOS, HUE, blank, REFRESH).deck()).isEmpty();
    }

    @Test
    void aMissingDeckUrlHidesTheDeckCardToo() {
        assertThat(parse(SONOS, HUE, null, REFRESH).deck()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    void aBlankMusicUrlTurnsTheMusicPageOffAndAMissingOneDoesToo(String blank) {
        assertThat(AdminSettings.parse(new AdminSettings.Raw(SONOS, HUE, DECK, blank, REFRESH)).music()).isEmpty();
        assertThat(AdminSettings.parse(new AdminSettings.Raw(SONOS, HUE, DECK, null, REFRESH)).music()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://music.example:8785", "http://user:secret@127.0.0.1:8785",
        "http://127.0.0.1:8785/v1"})
    void aBadMusicUrlIsRefusedByItsPropertyWithoutItsValue(String url) {
        assertThatThrownBy(() -> AdminSettings.parse(new AdminSettings.Raw(SONOS, HUE, DECK, url, REFRESH)))
            .hasMessageContaining("admin.music-url").hasMessageNotContaining("secret")
            .hasMessageNotContaining("example");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  "})
    void aBlankSonosUrlIsRefusedByName(String blank) {
        assertThatThrownBy(() -> parse(blank, HUE, DECK, REFRESH))
            .isInstanceOf(IllegalArgumentException.class).hasMessage("admin.sonos-url must be set");
    }

    @Test
    void aMissingSonosUrlIsRefusedByName() {
        assertThatThrownBy(() -> parse(null, HUE, DECK, REFRESH)).hasMessage("admin.sonos-url must be set");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  "})
    void aBlankHueUrlIsRefusedByName(String blank) {
        assertThatThrownBy(() -> parse(SONOS, blank, DECK, REFRESH)).hasMessage("admin.hue-url must be set");
    }

    @Test
    void aMissingHueUrlIsRefusedByName() {
        assertThatThrownBy(() -> parse(SONOS, null, DECK, REFRESH)).hasMessage("admin.hue-url must be set");
    }

    @ParameterizedTest
    @ValueSource(strings = {"ftp://127.0.0.1:8781", "http://user:secret@127.0.0.1:8781", "http://127.0.0.1:8781/v1",
        "http://127.0.0.1:8781?x=1", "127.0.0.1:8781"})
    void aUrlThatBreaksTheBaseUrlRulesIsRefusedWithoutItsValue(String url) {
        assertThatThrownBy(() -> parse(url, HUE, DECK, REFRESH)).isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("admin.sonos-url").hasMessageNotContaining("secret")
            .hasMessageNotContaining("8781");
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://localhost:8781", "http://LOCALHOST:8781", "http://127.0.0.1:8781",
        "http://192.0.2.10:8781", "http://[::1]:8781"})
    void anIpLiteralOrLocalhostPasses(String url) {
        assertThat(parse(url, HUE, DECK, REFRESH).sonosUrl().getHost()).isNotEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://sonos.example:8781", "http://lounge.local:8781", "http://example.com:8781"})
    void aHostNameThatIsNotLocalhostIsRefusedByName(String url) {
        assertThatThrownBy(() -> parse(url, HUE, DECK, REFRESH))
            .hasMessageStartingWith("admin.sonos-url must name an IP address or localhost")
            .hasMessageNotContaining("example");
    }

    @Test
    void theHueAndDeckUrlsFollowTheSameRulesAndNameTheirOwnProperty() {
        assertThatThrownBy(() -> parse(SONOS, "http://hue.example:8782", DECK, REFRESH))
            .hasMessageStartingWith("admin.hue-url ");
        assertThatThrownBy(() -> parse(SONOS, HUE, "http://deck.example:8783", REFRESH))
            .hasMessageStartingWith("admin.deck-url ");
    }

    @ParameterizedTest
    @ValueSource(longs = {5, 15, 60})
    void aRefreshFromFiveToSixtySecondsPasses(long seconds) {
        assertThat(parse(SONOS, HUE, DECK, Duration.ofSeconds(seconds)).refreshSeconds()).isEqualTo((int) seconds);
    }

    @Test
    void aRefreshOfZeroTurnsItOff() {
        AdminSettings settings = parse(SONOS, HUE, DECK, Duration.ZERO);

        assertThat(settings.refreshSeconds()).isZero();
    }

    @ParameterizedTest
    @ValueSource(longs = {1, 4, 61, 3600})
    void aRefreshOutsideTheRangeIsRefusedByName(long seconds) {
        assertThatThrownBy(() -> parse(SONOS, HUE, DECK, Duration.ofSeconds(seconds)))
            .hasMessage("admin.refresh must be 0s (off) or between PT5S and PT1M");
    }

    @Test
    void aRefreshOfFourPointNineNinesIsRefused() {
        assertThatThrownBy(() -> parse(SONOS, HUE, DECK, Duration.ofMillis(4999)))
            .hasMessageContaining("admin.refresh");
        assertThatThrownBy(() -> parse(SONOS, HUE, DECK, Duration.ofMillis(60_001)))
            .hasMessageContaining("admin.refresh");
    }

    @Test
    void aMissingRefreshIsRefusedByName() {
        assertThatThrownBy(() -> parse(SONOS, HUE, DECK, null)).hasMessageContaining("admin.refresh");
    }
}
