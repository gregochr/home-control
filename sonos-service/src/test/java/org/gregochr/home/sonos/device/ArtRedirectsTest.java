package org.gregochr.home.sonos.device;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** What a {@code Location} comes to once it is checked raw, resolved and judged by the outside rules (ADR-0034). */
class ArtRedirectsTest {

    private static final OutsideTarget FROM = new OutsideTarget(new OutsideHost("art.example.com"),
        new OutsidePath("/dir/a.png?src=1"));

    private static Optional<OutsideTarget> judged(String location) {
        return ArtRedirects.resolve(FROM, location).flatMap(ArtRules.defaults()::outside);
    }

    private static OutsideTarget target(String host, String path) {
        return new OutsideTarget(new OutsideHost(host), new OutsidePath(path));
    }

    @Test
    void anAbsolutePathMeansTheSameHost() {
        assertThat(judged("/next.jpg?t=17")).contains(target("art.example.com", "/next.jpg?t=17"));
    }

    @Test
    void aRelativePathMeansTheSameHostAndTheSameDirectory() {
        assertThat(judged("next.jpg")).contains(target("art.example.com", "/dir/next.jpg"));
    }

    @Test
    void aNetworkPathNamesAnotherHost() {
        assertThat(judged("//cdn.example.com/p.jpg?t=1")).contains(target("cdn.example.com", "/p.jpg?t=1"));
    }

    @Test
    void anAbsoluteHttpsUrlNamesItsOwnHostAndTheSchemeAndHostAreCaseInsensitive() {
        assertThat(judged("https://cdn.example.com/p.jpg")).contains(target("cdn.example.com", "/p.jpg"));
        assertThat(judged("HTTPS://CDN.Example.COM:443/p.jpg")).contains(target("cdn.example.com", "/p.jpg"));
    }

    @Test
    void aQueryMayCarryAnEncodedSlashAsTheImageServiceNeedsButAPathMayNot() {
        assertThat(judged("/img?u=https%3A%2F%2Fcdn.example.com%2Fa.jpg")).isPresent();
        assertThat(judged("/img%2Fa.jpg")).isEmpty();
        assertThat(judged("/img%2fa.jpg")).isEmpty();
        assertThat(judged("/img%5Ca.jpg")).isEmpty();
        assertThat(judged("/img%2ea.jpg")).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"../x", "./x", "/a/../x", "/a/./x", "..", ".", "%2e%2e/x", "/%2E%2E/x", "/a/%2e/x"})
    void aDotSegmentOrAnEncodedOneIsRefusedBeforeResolutionCanNormaliseItAway(String location) {
        assertThat(ArtRedirects.resolve(FROM, location)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "?q", "?", "/a b", "/a\tb", "/a\\b", "/a\nb", "/a#frag", "#frag", "/café.jpg",
        "https://café.example.com/x", "//hüst.example.com/x", "/a%zz", "/a%2", "%"})
    void aValueThatIsEmptyQueryOnlyOrNotPlainUriTextIsRefused(String location) {
        assertThat(ArtRedirects.resolve(FROM, location)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://art.example.com/x", "//art.example.com:8443/x", "//user@art.example.com/x",
        "//h:443@art.example.com/x", "https:/x", "https:x", "https:", "ftp://art.example.com/x",
        "//%65vil.example.com/x", "//127.0.0.1/x", "//[::1]/x", "//2130706433/x", "//0x7f.0x1/x", "//localhost/x",
        "//printer.local/x", "//art.example.com./x"})
    void aValueTheOutsideRulesRefuseIsNoRedirect(String location) {
        assertThat(judged(location)).isEmpty();
    }

    @Test
    void theLongestAcceptedLocationIsAtItsLimitAndOneMoreIsRefused() {
        String authority = "//cdn.example.com";
        String atPathLimit = authority + "/" + "a".repeat(OutsidePath.MAX_LENGTH - 1);
        String overPathLimit = authority + "/" + "a".repeat(OutsidePath.MAX_LENGTH);

        assertThat(ArtRedirects.resolve(FROM, atPathLimit)).isPresent();
        assertThat(judged(atPathLimit)).isPresent();
        assertThat(judged(overPathLimit)).as("the outside path rule refuses it after resolution").isEmpty();
        String atRawLimit = "/" + "a".repeat(ArtRedirects.MAX_LENGTH - 1);
        assertThat(ArtRedirects.resolve(FROM, atRawLimit)).isPresent();
        assertThat(ArtRedirects.resolve(FROM, atRawLimit + "a")).isEmpty();
    }

    @Test
    void theRawLimitIsThePathLimitPlusRoomForAnAuthority() {
        assertThat(ArtRedirects.MAX_LENGTH).isEqualTo(2_400);
    }

    @Test
    void aFailureOfResolutionIsNeverThrownAndNeverCarriesTheText() {
        assertThat(ArtRedirects.resolve(FROM, "//[::1")).isEmpty();
        assertThat(ArtRedirects.resolve(FROM, "//a b/x")).isEmpty();
        assertThatThrownBy(() -> ArtRedirects.resolve(FROM, null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void aMovedAndADoneRequireTheirParts() {
        assertThatThrownBy(() -> new Fetched.Moved(null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new Fetched.Done(null)).isInstanceOf(NullPointerException.class);
        assertThat(new Fetched.Done(new ArtResult.NotFound())).hasToString("Done[result=NotFound[]]");
    }
}
