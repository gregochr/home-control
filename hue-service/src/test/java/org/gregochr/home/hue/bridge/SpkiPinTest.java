package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.stream.Stream;

import org.gregochr.home.platform.core.testing.TestPki;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class SpkiPinTest {

    private static final String HEX = "0123456789abcdef".repeat(4);

    @Test
    void sixtyFourHexCharactersAreAPin() {
        assertThat(SpkiPin.parse(HEX).hex()).isEqualTo(HEX);
    }

    @Test
    void caseIsIgnored() {
        assertThat(SpkiPin.parse(HEX.toUpperCase()).hex()).isEqualTo(HEX);
    }

    @Test
    void colonsAreAllowed() {
        String withColons = String.join(":", HEX.split("(?<=\\G.{2})"));

        assertThat(SpkiPin.parse(withColons).hex()).isEqualTo(HEX);
    }

    static Stream<String> notPins() {
        return Stream.of("", "abc", "zz".repeat(32), "ab".repeat(31), "ab".repeat(33));
    }

    @ParameterizedTest
    @MethodSource("notPins")
    void anythingElseIsRejected(String text) {
        assertThatIllegalArgumentException().isThrownBy(() -> SpkiPin.parse(text))
            .withMessageContaining("hue.tls.pin-sha256");
    }

    @Test
    void aPinMatchesTheHashOfTheCertificatesPublicKeyInfo() throws Exception {
        TestPki.Issued leaf = TestPki.selfSignedLeaf("pin-test");
        byte[] expected = MessageDigest.getInstance("SHA-256").digest(leaf.keys().getPublic().getEncoded());
        String hex = HexFormat.of().formatHex(expected);

        assertThat(SpkiPin.hashOf(leaf.certificate())).isEqualTo(hex);
        assertThat(SpkiPin.parse(hex).matches(leaf.certificate())).isTrue();
        assertThat(SpkiPin.parse(HEX).matches(leaf.certificate())).isFalse();
    }
}
