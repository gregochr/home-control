package org.gregochr.home.sonos.room;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;

import org.gregochr.home.sonos.device.ArtRules;
import org.gregochr.home.sonos.device.ArtRef;
import org.junit.jupiter.api.Test;

/** The keyed ids of art: stable for a key, different for another, and not a plain hash of the reference. */
class ArtIdsTest {

    private static final byte[] KEY = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.US_ASCII);
    private static final ArtRef REF = new ArtRef("/getaa?s=1&u=x-sonos-" + "http:lounge");

    @Test
    void anIdIsSixteenLowerCaseHexCharacters() {
        assertThat(new ArtIds(KEY).of(REF)).matches("[0-9a-f]{16}");
    }

    @Test
    void theSameKeyAndReferenceGiveTheSameId() {
        assertThat(new ArtIds(KEY).of(REF)).isEqualTo(new ArtIds(KEY.clone()).of(new ArtRef(REF.uri())));
    }

    @Test
    void anotherReferenceGivesAnotherId() {
        assertThat(new ArtIds(KEY).of(REF)).isNotEqualTo(new ArtIds(KEY).of(new ArtRef("/getaa?s=2")));
    }

    @Test
    void anotherKeyGivesAnotherIdForTheSameReference() {
        byte[] other = KEY.clone();
        other[0] ^= 1;

        assertThat(new ArtIds(other).of(REF)).isNotEqualTo(new ArtIds(KEY).of(REF));
    }

    @Test
    void theIdIsTheHmacSha256OfTheReferenceCutToSixtyFourBits() {
        assertThat(new ArtIds(KEY).of(new ArtRef("abc"))).isEqualTo("a60c859a6827c5ea");
    }

    @Test
    void theKeyIsCopiedSoChangingTheArrayLaterChangesNothing() {
        byte[] key = KEY.clone();
        ArtIds ids = new ArtIds(key);
        String before = ids.of(REF);
        key[0] ^= 1;

        assertThat(ids.of(REF)).isEqualTo(before);
    }

    @Test
    void twoRandomKeysGiveDifferentIds() {
        assertThat(ArtIds.random(ArtRules.defaults()).of(REF)).isNotEqualTo(ArtIds.random(ArtRules.defaults()).of(REF));
    }

    @Test
    void anEmptyOrNullKeyIsRefused() {
        assertThatThrownBy(() -> new ArtIds(new byte[0])).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ArtIds(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void neitherTheIdsNorTheReferenceShowTheirSecretInAString() {
        assertThat(new ArtIds(KEY)).hasToString("ArtIds[redacted]");
        assertThat(new ArtIds(KEY).toString()).doesNotContain("0123");
        assertThat(REF.toString()).doesNotContain("lounge").doesNotContain("getaa");
    }

    @Test
    void aMacThePlatformDoesNotHaveIsAnErrorNamingIt() {
        assertThatThrownBy(() -> ArtIds.hmac("NoSuchMac", KEY, KEY)).isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("NoSuchMac");
    }
}
