package org.gregochr.home.deck.events;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import au.com.dius.pact.consumer.MockServer;
import au.com.dius.pact.core.model.V4Interaction;
import au.com.dius.pact.core.model.V4Pact;

/**
 * Feeds the messages of a pact to the adapter's real reader, one at a time, the way a stream would: through
 * {@link EnvelopeDecoder} and {@link StreamApplier} into a {@link Mirror}. What the pact says is what the adapter is
 * shown, so a message the adapter cannot use fails here, in the consumer's own build.
 */
final class PactFeed {

    private final V4Pact pact;
    private final EnvelopeDecoder decoder;
    private final StreamApplier applier;
    private final Mirror mirror;
    private final long generation;

    /**
     * Starts a feed that has seen nothing: a fresh mirror, on its first connection.
     *
     * @param service the service whose pact it is
     * @param pact the pact whose messages are fed
     */
    PactFeed(ServiceName service, V4Pact pact) {
        this.pact = pact;
        this.decoder = new EnvelopeDecoder(service);
        this.mirror = new Mirror(service, 100, changed -> { });
        this.applier = new StreamApplier(service, mirror, PactBodies.DECK);
        this.generation = applier.begin(false);
    }

    /**
     * The content of the message with this description, as JSON text.
     *
     * @param pact the pact
     * @param description the message's description
     * @return the text
     */
    static String content(V4Pact pact, String description) {
        return pact.getInteractions().stream().filter(V4Interaction.AsynchronousMessage.class::isInstance)
            .map(V4Interaction.AsynchronousMessage.class::cast)
            .filter(message -> description.equals(message.getDescription()))
            .map(message -> message.getContents().getContents().valueAsString())
            .findFirst().orElseThrow(() -> new AssertionError("The pact has no message " + description));
    }

    /**
     * Decodes a message without applying it.
     *
     * @param description the message's description
     * @return what the decoder made of it
     */
    Envelope decode(String description) {
        return decoder.decode(content(pact, description))
            .orElseThrow(() -> new AssertionError("The decoder could not read " + description));
    }

    /**
     * Decodes a message and applies it to the mirror.
     *
     * @param description the message's description
     * @return what became of it
     */
    StreamApplier.Result apply(String description) {
        Envelope envelope = decode(description);
        return applier.apply(generation, envelope, envelope.epoch() + "-" + envelope.seq());
    }

    Mirror mirror() {
        return mirror;
    }

    /**
     * Opens the event stream as the adapter does, against the mock server, and returns how the connection ended.
     *
     * @param service the service whose pact is being run
     * @param server the pact's mock server
     * @return how the session ended
     * @throws Exception if the session is interrupted
     */
    static StreamSession.Result openAgainst(ServiceName service, MockServer server) throws Exception {
        HttpClient client = HttpClient.newHttpClient();
        StreamSettings settings = StreamRig.settings(Duration.ofMillis(300), 1_048_576L, 1_000);
        try (StreamRig rig = new StreamRig(service, settings)) {
            Mirror mirror = new Mirror(service, 10, changed -> { });
            StreamApplier applier = new StreamApplier(service, mirror, PactBodies.DECK);
            Freshness freshness = new Freshness(Duration.ofSeconds(30), rig.clock.ticker());
            StreamSession.Parts parts = new StreamSession.Parts(client, URI.create(server.getUrl() + "/v1/events"),
                settings, rig.environment(), applier, new EnvelopeDecoder(service), freshness,
                () -> { }, new AtomicInteger(), service, () -> { }, () -> { });
            StreamSession.Result result = new StreamSession(parts, applier.begin(false), null).run();
            assertThat(mirror.views()).as("a refused open leaves the mirror empty").isEmpty();
            return result;
        } finally {
            client.shutdownNow();
        }
    }
}
