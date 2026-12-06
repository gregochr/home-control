package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class BridgeSettingsTest {

    private static final String ID = "00000000000000AA";
    private static final String PIN = "ab".repeat(32);

    @ParameterizedTest
    @ValueSource(strings = {"192.168.1.10", "0.0.0.0", "255.255.255.255", "10.0.0.1", "::1", "fe80::1",
        "2001:db8::8a2e:370:7334", "::ffff:192.0.2.1"})
    void anIpLiteralIsAccepted(String address) {
        assertThat(BridgeSettings.of(address, ID, null).bridgeIp()).isEqualTo(address);
    }

    @ParameterizedTest
    @ValueSource(strings = {"bridge.local", "localhost", "256.1.1.1", "1.2.3", "1.2.3.4.5", "01.2.3.4", "1.2.3.-4",
        "", " ", "1:2", ":::", "fe80::1%eth0", "[::1]", "g::1", "1.2.3.4 "})
    void aHostNameOrBrokenAddressFailsStartup(String address) {
        assertThatIllegalArgumentException().isThrownBy(() -> BridgeSettings.of(address, ID, null))
            .withMessageContaining("hue.bridge-ip");
    }

    @Test
    void aMissingAddressFailsStartup() {
        assertThatIllegalArgumentException().isThrownBy(() -> BridgeSettings.of(null, ID, null))
            .withMessageContaining("hue.bridge-ip");
    }

    @Test
    void theBridgeIdIsSixteenHexCharactersAndIsKeptInLowerCase() {
        assertThat(BridgeSettings.of("192.0.2.1", ID, null).bridgeId()).isEqualTo("00000000000000aa");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "0000000000000aa", "000000000000000aa", "00000000000000ag", "00000000000000 a"})
    void aBadBridgeIdFailsStartup(String id) {
        assertThatIllegalArgumentException().isThrownBy(() -> BridgeSettings.of("192.0.2.1", id, null))
            .withMessageContaining("hue.bridge-id");
    }

    @Test
    void aMissingBridgeIdFailsStartup() {
        assertThatIllegalArgumentException().isThrownBy(() -> BridgeSettings.of("192.0.2.1", null, null))
            .withMessageContaining("hue.bridge-id");
    }

    @Test
    void withNoPinTheBundledRootIsUsed() {
        assertThat(BridgeSettings.of("192.0.2.1", ID, null).pin()).isEmpty();
        assertThat(BridgeSettings.of("192.0.2.1", ID, "").pin()).isEmpty();
        assertThat(BridgeSettings.of("192.0.2.1", ID, "   ").pin()).isEmpty();
    }

    @Test
    void aPinIsParsed() {
        assertThat(BridgeSettings.of("192.0.2.1", ID, PIN).pin()).map(SpkiPin::hex).contains(PIN);
    }

    @Test
    void aMalformedPinFailsStartup() {
        assertThatIllegalArgumentException().isThrownBy(() -> BridgeSettings.of("192.0.2.1", ID, "not-a-pin"))
            .withMessageContaining("hue.tls.pin-sha256");
    }
}
