package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import org.gregochr.home.platform.core.media.ImageType;
import org.gregochr.home.sonos.device.ArtRefusal;
import org.gregochr.home.sonos.device.ArtResult;
import org.gregochr.home.sonos.testing.Fetches;
import org.gregochr.home.sonos.testing.Images;
import org.junit.jupiter.api.Test;

/** An outside host that labels its images {@code image/jpg} (CloudFront does): the alias is JPEG, the bytes decide. */
class OutsideResponsesImageJpgTest {

    private static final long CAP = 1_024;

    private static ArtResult read(String contentType, byte[] body) throws IOException {
        ByteArrayOutputStream wire = new ByteArrayOutputStream();
        wire.writeBytes(("HTTP/1.1 200 OK\r\nContent-Type: " + contentType + "\r\nContent-Length: " + body.length
            + "\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
        wire.writeBytes(body);
        return Fetches.result(OutsideResponses.read(new ByteArrayInputStream(wire.toByteArray()), CAP));
    }

    @Test
    void aJpegSentAsImageJpgIsAnImageOfTypeJpeg() throws IOException {
        byte[] jpeg = Images.jpeg(300, 300);

        assertThat(read("image/jpg", jpeg)).isEqualTo(new ArtResult.Image(ImageType.JPEG, jpeg));
    }

    @Test
    void aPngOrGarbageSentAsImageJpgIsRefusedAsContent() throws IOException {
        assertThat(read("image/jpg", Images.png(300, 300))).isEqualTo(new ArtResult.Refused(ArtRefusal.CONTENT));
        assertThat(read("image/jpg", "<html>".getBytes(StandardCharsets.UTF_8)))
            .isEqualTo(new ArtResult.Refused(ArtRefusal.CONTENT));
    }
}
