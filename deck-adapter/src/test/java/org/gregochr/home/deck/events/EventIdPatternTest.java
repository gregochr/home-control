package org.gregochr.home.deck.events;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Field;
import java.util.regex.Pattern;

import org.gregochr.home.platform.core.testing.SseFraming;
import org.junit.jupiter.api.Test;

/**
 * The services' stream tests check the {@code id:} line of their first frame against {@link SseFraming#EVENT_ID}.
 * This ties that one definition to the pattern the adapter's reader really uses, so the two cannot drift apart.
 */
class EventIdPatternTest {

    @Test
    void theFixturesPatternIsTheOneTheApplierAccepts() throws ReflectiveOperationException {
        Field field = StreamApplier.class.getDeclaredField("EVENT_ID");
        field.setAccessible(true);

        Pattern reader = (Pattern) field.get(null);

        assertThat(reader.pattern()).isEqualTo(SseFraming.EVENT_ID_REGEX);
    }
}
