package org.gregochr.home.platform.core.bind;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetAddress;
import java.net.UnknownHostException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class BindCheckTest {

    @ParameterizedTest
    @ValueSource(strings = {"127.0.0.1", "127.0.0.2", "127.255.255.254", "::1", "0:0:0:0:0:0:0:1"})
    void aLoopbackLiteralPasses(String address) {
        assertThatCode(() -> BindCheck.checkConfigured(address, "8784", null, null)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "0.0.0.0", "::", "192.0.2.10", "localhost", "lounge.example", "10.0.0.1",
        "127.1", "127.0.1", "0177.0.0.1", "127.000.000.001"})
    void anythingElseIsRefusedByNameAndNeverQuotesTheValue(String address) {
        assertThatThrownBy(() -> BindCheck.checkConfigured(address, "8784", null, null))
            .isInstanceOf(IllegalStateException.class).hasMessageStartingWith("server.address must be a loopback")
            .hasMessageNotContaining("192.0.2").hasMessageNotContaining("lounge");
    }

    @Test
    void anUnsetAddressIsRefused() {
        assertThatThrownBy(() -> BindCheck.checkConfigured(null, "8784", null, null))
            .hasMessageStartingWith("server.address must be");
    }

    @Test
    void aHostNameIsNeverResolved() {
        // "localhost" would resolve to a loopback address; the check refuses it because it parses literals only.
        assertThatThrownBy(() -> BindCheck.checkConfigured("localhost", "8784", null, null))
            .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aManagementPortAloneIsRefused() {
        assertThatThrownBy(() -> BindCheck.checkConfigured("127.0.0.1", "8784", "9000", null))
            .hasMessageStartingWith("management.server.address must be a loopback");
        assertThatThrownBy(() -> BindCheck.checkConfigured("127.0.0.1", "8784", "9000", "  "))
            .hasMessageStartingWith("management.server.address must be a loopback");
    }

    @Test
    void aManagementPortWithALoopbackAddressPasses() {
        assertThatCode(() -> BindCheck.checkConfigured("127.0.0.1", "8784", "9000", "127.0.0.1"))
            .doesNotThrowAnyException();
    }

    @Test
    void aManagementPortWithAnAddressThatIsNotLoopbackIsRefused() {
        assertThatThrownBy(() -> BindCheck.checkConfigured("127.0.0.1", "8784", "9000", "0.0.0.0"))
            .hasMessageStartingWith("management.server.address must be a loopback");
    }

    @Test
    void aManagementPortThatIsTheServerPortNeedsNoAddress() {
        assertThatCode(() -> BindCheck.checkConfigured("127.0.0.1", "8784", "8784", null)).doesNotThrowAnyException();
        assertThatCode(() -> BindCheck.checkConfigured("127.0.0.1", " 8784 ", "8784", "")).doesNotThrowAnyException();
    }

    @Test
    void aManagementPortOfZeroIsARandomPortSoItIsAnotherServerEvenIfTheServerPortIsZeroToo() {
        assertThatThrownBy(() -> BindCheck.checkConfigured("127.0.0.1", "0", "0", null))
            .hasMessageStartingWith("management.server.address");
        assertThatThrownBy(() -> BindCheck.checkConfigured("127.0.0.1", "8784", "0", null))
            .hasMessageStartingWith("management.server.address");
    }

    @Test
    void aNegativeManagementPortTurnsManagementOffSoNeedsNoAddress() {
        assertThatCode(() -> BindCheck.checkConfigured("127.0.0.1", "8784", "-1", null)).doesNotThrowAnyException();
    }

    @Test
    void aBlankManagementPortMeansNoSeparateServer() {
        assertThatCode(() -> BindCheck.checkConfigured("127.0.0.1", "8784", "", null)).doesNotThrowAnyException();
        assertThatCode(() -> BindCheck.checkConfigured("127.0.0.1", "8784", "  ", null)).doesNotThrowAnyException();
    }

    @Test
    void aManagementPortThatIsNotANumberIsTreatedAsADifferentPort() {
        assertThatThrownBy(() -> BindCheck.checkConfigured("127.0.0.1", "8784", "http", null))
            .hasMessageStartingWith("management.server.address");
    }

    @Test
    void anUnsetServerPortWithAManagementPortIsTreatedAsDifferent() {
        assertThatThrownBy(() -> BindCheck.checkConfigured("127.0.0.1", null, "9000", null))
            .hasMessageStartingWith("management.server.address");
    }

    @Test
    void theServerAddressIsCheckedBeforeTheManagementOne() {
        assertThatThrownBy(() -> BindCheck.checkConfigured("0.0.0.0", "8784", "9000", "0.0.0.0"))
            .hasMessageStartingWith("server.address");
    }

    @Test
    void anAccessLogThatIsOnIsRefusedByNameBecauseItWouldWriteTheArtIds() {
        assertThatThrownBy(() -> BindCheck.checkLogging(true, null, null)).isInstanceOf(IllegalStateException.class)
            .hasMessageStartingWith("server.tomcat.accesslog.enabled must not be true");
    }

    @Test
    void anAccessLogThatIsOffPasses() {
        assertThatCode(() -> BindCheck.checkLogging(false, null, null)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {"headers", "all", "", "errors"})
    void theHttpClientLogIsRefusedWhateverItIsSetToAndNeverQuoted(String value) {
        assertThatThrownBy(() -> BindCheck.checkLogging(false, value, null)).isInstanceOf(IllegalStateException.class)
            .hasMessageStartingWith("The system property jdk.httpclient.HttpClient.log must not be set")
            .hasMessageNotContaining("headers");
    }

    @ParameterizedTest
    @ValueSource(strings = {"true", "", "all"})
    void theJdkClientDebugPropertyIsRefusedWhateverItIsSetToAndNeverQuoted(String value) {
        assertThatThrownBy(() -> BindCheck.checkLogging(false, null, value)).isInstanceOf(IllegalStateException.class)
            .hasMessageStartingWith("The system property jdk.internal.httpclient.debug must not be set")
            .hasMessageNotContaining("all");
    }

    @Test
    void noSettingAtAllPasses() {
        assertThatCode(() -> BindCheck.checkLogging(false, null, null)).doesNotThrowAnyException();
    }

    @Test
    void aBoundLoopbackAddressPasses() throws UnknownHostException {
        assertThatCode(() -> BindCheck.checkBound(InetAddress.getByAddress(new byte[] {127, 0, 0, 1})))
            .doesNotThrowAnyException();
        assertThatCode(() -> BindCheck.checkBound(InetAddress.getByName("::1"))).doesNotThrowAnyException();
    }

    @Test
    void aBoundAddressThatIsNotLoopbackIsRefused() throws UnknownHostException {
        InetAddress lan = InetAddress.getByAddress(new byte[] {(byte) 192, 0, 2, 10});

        assertThatThrownBy(() -> BindCheck.checkBound(lan)).isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("not loopback").hasMessageNotContaining("192.0.2");
    }

    @Test
    void everyInterfaceIsRefused() throws UnknownHostException {
        assertThatThrownBy(() -> BindCheck.checkBound(null)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> BindCheck.checkBound(InetAddress.getByAddress(new byte[4])))
            .isInstanceOf(IllegalStateException.class);
    }
}
