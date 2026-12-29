package org.gregochr.home.sonos.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

import org.junit.jupiter.api.Test;

/**
 * What is drawn, not what the service does: a change of the generator moves every seed it touches, so it is made on
 * purpose, with this digest edited in the same commit, and the pinned seeds looked at again.
 */
class ScenarioDigestTest {

    @Test
    void theScenariosDrawnAreTheOnesLastAgreed() throws NoSuchAlgorithmException {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        for (long seed = 1; seed <= 64; seed++) {
            digest.update(Scenario.of(seed).describe().getBytes(StandardCharsets.UTF_8));
        }

        assertThat(HexFormat.of().formatHex(digest.digest())).isEqualTo(
            "dd45bcc5f9d3f7d45d9eb4cf3697ccfd3dc3cbe103d3f8036ae8139f90e713f8");
    }
}
