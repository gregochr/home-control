package org.gregochr.home.sonos.testing;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.concurrent.CountDownLatch;

import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.testing.FakeSpeaker.Answer;
import org.gregochr.home.sonos.testing.FakeSpeaker.Held;
import org.junit.jupiter.api.Test;

/** The fake speaker lets go of every request it holds when it closes, whoever made the gate. */
class FakeSpeakerTest {

    @Test
    void closingTheSpeakerOpensAHeldGateTheTestMadeItself() throws Exception {
        CountDownLatch gate = new CountDownLatch(1);
        FakeSpeaker speaker = FakeSpeaker.start();
        speaker.always(FakeSpeaker.get("/held"), new Held(gate, new Answer(200, "")));
        try (HttpClient client = HttpClient.newHttpClient()) {
            client.sendAsync(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + speaker.address().getPort()
                + "/held")).build(), HttpResponse.BodyHandlers.ofString()).exceptionally(failure -> null);
            speaker.awaitRequest();
            assertThat(gate.getCount()).as("held until the speaker closes").isEqualTo(1);

            speaker.close();

            Eventually.await("the held gate to open", () -> gate.getCount() == 0);
        }
    }

    @Test
    void closingTheSpeakerOpensAGateItMade() {
        FakeSpeaker speaker = FakeSpeaker.start();
        CountDownLatch gate = speaker.gate();

        speaker.close();

        assertThat(gate.getCount()).isZero();
    }
}
