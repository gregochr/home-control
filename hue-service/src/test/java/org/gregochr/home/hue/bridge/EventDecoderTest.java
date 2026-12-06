package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

/** Decoding an event-stream payload into cache events. */
class EventDecoderTest {

    private final EventDecoder decoder = new EventDecoder();

    private static String container(String type, String... resourceIds) {
        StringBuilder data = new StringBuilder();
        for (String id : resourceIds) {
            data.append(data.length() == 0 ? "" : ",").append("{\"id\":\"").append(id)
                .append("\",\"type\":\"light\"}");
        }
        return "{\"type\":\"" + type + "\",\"data\":[" + data + "]}";
    }

    private static List<String> ids(List<CacheEvent> events) {
        return events.stream().map(event -> event.data().path("id").asString()).toList();
    }

    @Test
    void updateAddAndDeleteBecomeEventsOfThoseKindsInOrder() {
        Optional<List<CacheEvent>> decoded = decoder.decode("[" + container("update", "a") + ","
            + container("add", "b") + "," + container("delete", "c") + "]");

        assertThat(decoded).isPresent();
        assertThat(decoded.get()).extracting(CacheEvent::kind).containsExactly(CacheEvent.Kind.UPDATE,
            CacheEvent.Kind.ADD, CacheEvent.Kind.DELETE);
        assertThat(ids(decoded.get())).containsExactly("a", "b", "c");
    }

    @Test
    void everyResourceOfAContainerBecomesItsOwnEvent() {
        Optional<List<CacheEvent>> decoded = decoder.decode("[" + container("update", "a", "b", "c") + "]");

        assertThat(ids(decoded.orElseThrow())).containsExactly("a", "b", "c");
    }

    @Test
    void anErrorContainerIsLoggedByCountAndChangesNothing() {
        try (LogCapture log = LogCapture.of(EventDecoder.class)) {
            Optional<List<CacheEvent>> decoded = decoder.decode(
                "[{\"type\":\"error\",\"data\":[{\"secret\":\"body\"}]},{\"type\":\"error\",\"data\":[]}]");

            assertThat(decoded).contains(List.of());
            assertThat(log.everything()).anyMatch(line -> line.contains("2 error event(s)"))
                .noneMatch(line -> line.contains("secret") || line.contains("body"));
        }
    }

    @Test
    void anUnknownContainerTypeIsIgnored() {
        Optional<List<CacheEvent>> decoded = decoder.decode("[{\"type\":\"mystery\",\"data\":[{\"id\":\"x\"}]},"
            + container("update", "a") + "]");

        assertThat(ids(decoded.orElseThrow())).containsExactly("a");
    }

    @Test
    void aContainerWithoutADataArrayMakesNoEvents() {
        assertThat(decoder.decode("[{\"type\":\"update\"}]")).contains(List.of());
    }

    @Test
    void anEmptyArrayMakesNoEventsAndIsNotMalformed() {
        assertThat(decoder.decode("[]")).contains(List.of());
    }

    @Test
    void textThatIsNotJsonIsMalformed() {
        assertThat(decoder.decode("this is {not json")).isEmpty();
    }

    @Test
    void jsonThatIsNotAnArrayIsMalformed() {
        assertThat(decoder.decode("{\"type\":\"update\"}")).isEmpty();
    }

    @Test
    void aDecodedListCannotBeChanged() {
        List<CacheEvent> events = decoder.decode("[" + container("update", "a") + "]").orElseThrow();

        org.assertj.core.api.Assertions.assertThatThrownBy(events::clear)
            .isInstanceOf(UnsupportedOperationException.class);
    }
}
