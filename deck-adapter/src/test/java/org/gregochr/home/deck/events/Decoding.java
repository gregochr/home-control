package org.gregochr.home.deck.events;

import java.util.Optional;

import org.gregochr.home.platform.client.follow.EventReader;

/** A payload's text read as the adapter reads it: the follower's header reader, then the decoder. */
final class Decoding {

    private final EventReader reader;
    private final EnvelopeDecoder decoder;

    Decoding(ServiceName service) {
        this.reader = new EventReader(service.wire());
        this.decoder = new EnvelopeDecoder(service);
    }

    Optional<Envelope> decode(String payload) {
        return reader.read(payload, null).map(decoder::decode);
    }
}
