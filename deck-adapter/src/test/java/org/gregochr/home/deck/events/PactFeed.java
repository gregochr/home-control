package org.gregochr.home.deck.events;


import java.net.URI;

import au.com.dius.pact.consumer.MockServer;
import au.com.dius.pact.core.model.V4Interaction;
import au.com.dius.pact.core.model.V4Pact;
import org.gregochr.home.platform.client.follow.EventReader;
import org.gregochr.home.platform.client.follow.FollowKit;
import org.gregochr.home.platform.client.follow.StreamHandler;

/**
 * Feeds the messages of a pact to the adapter's real reader, one at a time, the way a stream would: through the
 * follower's reader and ordering into {@link MirrorFeed} and a {@link Mirror}. What the pact says is what the adapter
 * is shown, so a message the adapter cannot use fails here, in the consumer's own build.
 */
final class PactFeed {

    private final V4Pact pact;
    private final EnvelopeDecoder decoder;
    private final Mirror mirror;
    private final FollowKit follower;
    private MirrorFeed.Applied applied;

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
        MirrorFeed feed = new MirrorFeed(mirror, PactBodies.DECK);
        this.follower = new FollowKit(service.wire(), event -> {
            applied = feed.apply(decoder.decode(event));
            return StreamHandler.NOTHING;
        });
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
        return decoder.decode(new EventReader("pact").read(content(pact, description), null)
            .orElseThrow(() -> new AssertionError("The follower could not read " + description)));
    }

    /**
     * Takes a message and applies it to the mirror.
     *
     * @param description the message's description
     * @return what became of it
     */
    MirrorFeed.Applied apply(String description) {
        follower.take(content(pact, description));
        return applied;
    }

    Mirror mirror() {
        return mirror;
    }

    /**
     * Opens the event stream as the adapter does, against the mock server, and returns how the connection ended.
     *
     * @param service the service whose pact is being run
     * @param server the pact's mock server
     * @return how the connection ended
     * @throws Exception if the connection is interrupted
     */
    static FollowKit.Refused openAgainst(ServiceName service, MockServer server) throws Exception {
        return FollowKit.openRefused(MirrorFeed.stream(service, URI.create(server.getUrl() + "/v1/events")));
    }
}
