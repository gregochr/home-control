package org.gregochr.home.sonos.upnp;

import java.util.Optional;

import org.gregochr.home.platform.core.media.ImageType;
import org.gregochr.home.sonos.device.ArtRefusal;
import org.gregochr.home.sonos.device.ArtResult;

/**
 * The image check both art fetchers share: a JPEG or PNG on the bytes, with a {@code Content-Type} that says the
 * same ({@code image/jpg} counts as JPEG, as some hosts send it), and dimensions within the limits. The image is never
 * decoded.
 */
final class ImageChecks {

    private static final ImageType.Limits UNLIMITED = new ImageType.Limits(Integer.MAX_VALUE, Long.MAX_VALUE);

    private ImageChecks() {
    }

    /**
     * Judges the body of a 200.
     *
     * @param contentType the {@code Content-Type} value, or null
     * @param body the body
     * @return the image, or why it is refused
     */
    static ArtResult image(String contentType, byte[] body) {
        Optional<ImageType> claimed = ImageType.fromClaimedContentType(contentType);
        if (claimed.isEmpty()) {
            return new ArtResult.Refused(ArtRefusal.CONTENT_TYPE);
        }
        Optional<ImageType.Image> measured = ImageType.inspect(body, UNLIMITED);
        if (measured.isEmpty() || measured.get().type() != claimed.get()) {
            return new ArtResult.Refused(ArtRefusal.CONTENT);
        }
        return ImageType.inspect(body).isPresent() ? new ArtResult.Image(claimed.get(), body)
            : new ArtResult.Refused(ArtRefusal.DIMENSIONS);
    }
}
