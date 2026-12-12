package org.gregochr.home.sonos.device;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Locale;

import org.gregochr.home.platform.core.media.ImageType;
import org.junit.jupiter.api.Test;

/** The results of an art fetch: images compare by content, and a refusal has a name fit for a log. */
class ArtResultTest {

    private static final byte[] BYTES = {1, 2, 3};

    @Test
    void imagesAreEqualWhenTheirTypeAndBytesAre() {
        ArtResult.Image image = new ArtResult.Image(ImageType.PNG, BYTES);

        assertThat(image).isEqualTo(new ArtResult.Image(ImageType.PNG, BYTES.clone()))
            .hasSameHashCodeAs(new ArtResult.Image(ImageType.PNG, BYTES.clone()));
        assertThat(image).isNotEqualTo(new ArtResult.Image(ImageType.JPEG, BYTES))
            .isNotEqualTo(new ArtResult.Image(ImageType.PNG, new byte[] {1, 2, 4}))
            .isNotEqualTo(new ArtResult.NotFound()).isNotEqualTo(null);
        assertThat(image.hashCode()).isNotEqualTo(new ArtResult.Image(ImageType.JPEG, BYTES).hashCode())
            .isNotEqualTo(new ArtResult.Image(ImageType.PNG, new byte[] {1, 2, 4}).hashCode());
    }

    @Test
    void anImageHandsOutCopiesAndKnowsItsSize() {
        byte[] given = BYTES.clone();
        ArtResult.Image image = new ArtResult.Image(ImageType.PNG, given);
        given[0] = 9;
        image.bytes()[1] = 9;

        assertThat(image.bytes()).containsExactly(BYTES);
        assertThat(image.size()).isEqualTo(3);
    }

    @Test
    void aStringShowsTheTypeAndTheSizeOnly() {
        assertThat(new ArtResult.Image(ImageType.JPEG, BYTES).toString()).isEqualTo("Image[type=JPEG, bytes=3]");
    }

    @Test
    void everyRefusalHasALowerCaseDashedLabel() {
        for (ArtRefusal refusal : ArtRefusal.values()) {
            assertThat(refusal.label()).isEqualTo(refusal.name().toLowerCase(Locale.ROOT)
                .replace('_', '-')).doesNotContain("_").isLowerCase();
        }
        assertThat(ArtRefusal.OWN_ADDRESS.label()).isEqualTo("own-address");
    }
}
