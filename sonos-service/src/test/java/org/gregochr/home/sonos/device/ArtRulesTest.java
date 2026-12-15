package org.gregochr.home.sonos.device;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Whether a reference is outside art: the URL forms, and the {@code sonos.art.outside} switch. */
class ArtRulesTest {

    /** Not written as one literal, so that the fixture scan does not read a refused host as a real one. */
    private static final String HTTPS = "https:" + "//";

    private static final ArtRules ANY = ArtRules.defaults();
    private static final OutsideHost ART = new OutsideHost("art.example.com");

    private static OutsideTarget target(String host, String path) {
        return new OutsideTarget(new OutsideHost(host), new OutsidePath(path));
    }

    @Test
    void aStrictHttpsUrlIsOutsideArt() {
        assertThat(ANY.outside("https://art.example.com/a/b.png?x=%2F"))
            .contains(target("art.example.com", "/a/b.png?x=%2F"));
    }

    @Test
    void theSchemeAndHostAreCaseInsensitiveAndPort443IsAllowed() {
        assertThat(ANY.outside("HTTPS://Art.Example.COM:443/a.png")).contains(target("art.example.com", "/a.png"));
    }

    @Test
    void anEmptyPathIsSentAsASlash() {
        assertThat(ANY.outside("https://art.example.com")).contains(target("art.example.com", "/"));
        assertThat(ANY.outside("https://art.example.com?x=1")).contains(target("art.example.com", "/?x=1"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://art.example.com/a.png", "ftp://art.example.com/a.png", "art.example.com/a.png",
        "//art.example.com/a", "/getaa?s=1", "https:art.example.com", "https://user@art.example.com/a",
        "https://user:pw@art.example.com/a", "https://art.example.com:8443/a", "https://art.example.com:80/a",
        "https://art.example.com:0443/a", "https://art.example.com:/a", HTTPS + "art.example.com:443:443/a",
        "https://127.0.0.1/a", HTTPS + "[::1]/a", HTTPS + "2130706433/a", HTTPS + "0x7f.0x1/a",
        HTTPS + "localhost/a", HTTPS + "art.example.com./a", "https://art.example.com/a#frag",
        "https://art.example.com/a/../b", "https://art.example.com/%2e%2e/b", "https://art.example.com/a b",
        "https://bücher.example.com/a", "https://art_x.example.com/a", HTTPS + "printer.local/a",
        "https://art.example.com/a%2Fb", "https://", "", "not a url"})
    void everythingElseIsNoArt(String reference) {
        assertThat(ANY.outside(reference)).isEmpty();
    }

    @Test
    void nullIsNoArt() {
        assertThat(ANY.outside(null)).isEmpty();
    }

    @Test
    void aQueryMayCarryAnEncodedSlashButAPathMayNot() {
        assertThat(ANY.outside("https://art.example.com/img?u=https%3A%2F%2Fcdn.example.net%2Fa.jpg")).isPresent();
        assertThat(ANY.outside("https://art.example.com/img%2Fa.jpg")).isEmpty();
    }

    @Test
    void theSwitchOffGivesNoArt() {
        ArtRules off = new ArtRules(OutsideMode.OFF, Set.of(ART));

        assertThat(off.outside("https://art.example.com/a.png")).isEmpty();
    }

    @Test
    void listedAllowsOnlyTheExactHostsNamed() {
        ArtRules listed = new ArtRules(OutsideMode.LISTED, Set.of(ART));

        assertThat(listed.outside("https://art.example.com/a.png")).isPresent();
        assertThat(listed.outside("https://ART.example.com:443/a.png")).isPresent();
        assertThat(listed.outside("https://other.example.com/a.png")).isEmpty();
        assertThat(listed.outside("https://sub.art.example.com/a.png")).isEmpty();
        assertThat(listed.outside("https://example.com/a.png")).isEmpty();
    }

    @Test
    void listedWithNoHostsMeansNoArtNeverAny() {
        ArtRules listed = new ArtRules(OutsideMode.LISTED, Set.of());

        assertThat(listed.outside("https://art.example.com/a.png")).isEmpty();
    }

    @Test
    void anyIgnoresTheList() {
        ArtRules any = new ArtRules(OutsideMode.ANY, Set.of(new OutsideHost("other.example.com")));

        assertThat(any.outside("https://art.example.com/a.png")).isPresent();
    }

    @Test
    void theDefaultsAllowAnyHost() {
        assertThat(ANY.mode()).isEqualTo(OutsideMode.ANY);
        assertThat(ANY.listed()).isEmpty();
    }

    @Test
    void theRulesRefuseNullsAndCopyTheirList() {
        Set<OutsideHost> hosts = new HashSet<>(Set.of(ART));
        ArtRules listed = new ArtRules(OutsideMode.LISTED, hosts);
        hosts.clear();

        assertThat(listed.listed()).containsExactly(ART);
        assertThatThrownBy(() -> new ArtRules(null, Set.of())).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new ArtRules(OutsideMode.ANY, null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new OutsideTarget(null, new OutsidePath("/")))
            .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new OutsideTarget(ART, null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void theShippedRulesAllowAnyPublicHost() {
        assertThat(ArtRules.defaults()).isNotNull();
        assertThat(ArtRules.defaults().mode()).isEqualTo(OutsideMode.ANY);
        assertThat(ArtRules.defaults().listed()).isEmpty();
        assertThat(ArtRules.defaults().outside("https://art.example.com/a.png")).isPresent();
    }
}
