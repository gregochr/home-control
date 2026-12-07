package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;

import org.gregochr.home.platform.core.http.Exchange;
import org.gregochr.home.platform.core.http.FailureKind;
import org.gregochr.home.sonos.device.Reason;
import org.junit.jupiter.api.Test;

class GenaMappingTest {

    private static final String SID = "uuid:FAKE-SID-1";

    @Test
    void everyFailureKindOfTheExchangeMapsToAResult() {
        assertThat(GenaClient.failure(failed(FailureKind.CONNECT_REFUSED)))
            .isEqualTo(new GenaResult.Unreachable(Reason.CONNECT_REFUSED));
        assertThat(GenaClient.failure(failed(FailureKind.NO_ROUTE)))
            .isEqualTo(new GenaResult.Unreachable(Reason.NO_ROUTE));
        assertThat(GenaClient.failure(failed(FailureKind.RESET))).isInstanceOf(GenaResult.Failed.class);
        assertThat(GenaClient.failure(failed(FailureKind.OTHER))).isInstanceOf(GenaResult.Failed.class);
        assertThat(GenaClient.failure(new Exchange.TimedOut())).isInstanceOf(GenaResult.TimedOut.class);
        assertThat(GenaClient.failure(new Exchange.TooLarge(200, 4))).isInstanceOf(GenaResult.Failed.class);
    }

    private static Exchange.Failed failed(FailureKind kind) {
        return new Exchange.Failed(kind, new IOException("x"), false);
    }

    @Test
    void everyResultHasItsKind() {
        assertThat(new GenaResult.Granted(SID, 60).kind()).isEqualTo(GenaResult.Kind.GRANTED);
        assertThat(new GenaResult.Disabled().kind()).isEqualTo(GenaResult.Kind.DISABLED);
        assertThat(new GenaResult.Unreachable(Reason.NO_ROUTE).kind()).isEqualTo(GenaResult.Kind.UNREACHABLE);
        assertThat(new GenaResult.TimedOut().kind()).isEqualTo(GenaResult.Kind.TIMED_OUT);
        assertThat(new GenaResult.PreconditionFailed().kind()).isEqualTo(GenaResult.Kind.PRECONDITION_FAILED);
        assertThat(new GenaResult.Released().kind()).isEqualTo(GenaResult.Kind.OTHER);
        assertThat(new GenaResult.Failed().kind()).isEqualTo(GenaResult.Kind.OTHER);
    }
}
