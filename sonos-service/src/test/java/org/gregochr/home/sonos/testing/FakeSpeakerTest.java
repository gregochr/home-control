package org.gregochr.home.sonos.testing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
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
    void aSpeakerThatHasResetManyConnectionsStillAnswers() throws Exception {
        try (FakeSpeaker speaker = FakeSpeaker.start(); HttpClient client = HttpClient.newHttpClient()) {
            HttpRequest post = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + speaker.address().getPort()
                + "/reset")).POST(HttpRequest.BodyPublishers.ofString("x")).build();
            speaker.always("POST /reset", new FakeSpeaker.Reset());
            for (int number = 0; number < 100; number++) {
                assertThatThrownBy(() -> client.send(post, HttpResponse.BodyHandlers.ofString()))
                    .isInstanceOf(IOException.class);
            }
            assertThat(speaker.requests()).hasSize(100);
            speaker.always("POST /reset", new Answer(200, "back"));

            assertThat(client.send(post, HttpResponse.BodyHandlers.ofString()).body()).isEqualTo("back");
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
