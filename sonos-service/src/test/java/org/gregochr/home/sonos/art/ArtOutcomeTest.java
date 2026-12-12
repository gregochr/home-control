package org.gregochr.home.sonos.art;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.ByteBuffer;

import org.gregochr.home.platform.core.media.ImageType;
import org.junit.jupiter.api.Test;

/** The served outcome compares its bytes by content, hands out copies, and shows no bytes in a string. */
class ArtOutcomeTest {

    private static final byte[] BYTES = {1, 2, 3};

    @Test
    void servedOutcomesAreEqualWhenTypeIdAndBytesAre() {
        ArtOutcome.Served served = new ArtOutcome.Served(ImageType.PNG, BYTES, "a");

        assertThat(served).isEqualTo(new ArtOutcome.Served(ImageType.PNG, BYTES.clone(), "a"))
            .hasSameHashCodeAs(new ArtOutcome.Served(ImageType.PNG, BYTES.clone(), "a"));
        assertThat(served).isNotEqualTo(new ArtOutcome.Served(ImageType.JPEG, BYTES, "a"))
            .isNotEqualTo(new ArtOutcome.Served(ImageType.PNG, BYTES, "b"))
            .isNotEqualTo(new ArtOutcome.Served(ImageType.PNG, new byte[] {1, 2, 4}, "a"))
            .isNotEqualTo(new ArtOutcome.NotModified("a")).isNotEqualTo(null);
        assertThat(served.hashCode()).isNotEqualTo(new ArtOutcome.Served(ImageType.JPEG, BYTES, "a").hashCode())
            .isNotEqualTo(new ArtOutcome.Served(ImageType.PNG, BYTES, "b").hashCode())
            .isNotEqualTo(new ArtOutcome.Served(ImageType.PNG, new byte[] {1, 2, 4}, "a").hashCode());
    }

    @Test
    void theBytesGivenAreCopiedInAndTheContentIsReadOnlyAndEachReadStartsAtTheStart() {
        byte[] given = BYTES.clone();
        ArtOutcome.Served served = new ArtOutcome.Served(ImageType.PNG, given, "a");
        given[0] = 9;

        ByteBuffer first = served.content();
        first.get();
        byte[] read = new byte[served.content().remaining()];
        served.content().get(read);

        assertThat(first.isReadOnly()).isTrue();
        assertThat(read).containsExactly(BYTES);
    }

    @Test
    void aStringShowsTheTypeAndTheSizeAndNeitherTheBytesNorTheId() {
        assertThat(new ArtOutcome.Served(ImageType.PNG, BYTES, "secretid").toString())
            .isEqualTo("Served[type=PNG, bytes=3]");
    }
}
