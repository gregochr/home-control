package org.gregochr.home.sonos.art;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.gregochr.home.sonos.device.ArtResult;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.LogCapture;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;

/** Nothing about art that identifies it or its source reaches a log line, even at the lowest level. */
class ArtLogCaptureTest {

    private static final String SECRET_PATH = "/getaa?s=1&u=x-sonos-" + "http:secret-track-name";

    @Test
    void oneDebugLineIsLoggedPerFetchWithItsFieldsAndNothingElseAboutTheArt() {
        try (LogCapture logs = new LogCapture()) {
            ArtRig rig = new ArtRig(ArtRig.limits(), Topologies.of(1, Map.of(1, 1401), 1));
            rig.plays(1, SECRET_PATH);
            rig.sonos.art().of(1, ArtRig.PNG);

            rig.room(1);
            rig.room(1);

            List<String> fetchLines = logs.messages().stream().filter(line -> line.startsWith("Art fetch ended"))
                .toList();
            assertThat(fetchLines).containsExactly("Art fetch ended: outcome=Image type=PNG bytes="
                + ArtRig.PNG.size() + " elapsedMs=0 source=speaker redirectFollowed=false");
        }
    }

    @Test
    void noLineAtAnyLevelCarriesAReferenceAPathAnArtIdAFavouriteNameOrAPlayer() {
        try (LogCapture logs = new LogCapture()) {
            ArtRig rig = new ArtRig(ArtRig.limits(), Topologies.of(1, Map.of(1, 1401, 2, 1402), 1, 2));
            rig.plays(1, SECRET_PATH);
            rig.plays(2, "http://127.0.0.1:1401/getaa?s=9&u=secret-other");
            rig.sonos.art().of(1, ArtRig.PNG);
            String favourite = rig.favourite("Secret Station", SECRET_PATH);
            String id = rig.idOf(1);

            rig.room(1);
            rig.room(2);
            rig.art.favourite(favourite, ArtRig.ANY);
            rig.art.room("room_1", new ArtRequest("\"" + id + "\"", mediaType -> true));
            rig.art.room("room_1", new ArtRequest(null, mediaType -> false));
            rig.sonos.art().of(1, new ArtResult.SpeakerError());
            rig.ticker.advance(Duration.ofMinutes(11));
            rig.room(1);
            rig.sonos.art().of(1, new ArtResult.TimedOut());
            rig.ticker.advance(Duration.ofMinutes(11));
            rig.room(1);
            rig.sonos.statusOf(1, false, false);
            rig.room(1);

            String everything = String.join("\n", logs.everything());
            assertThat(everything).isNotEmpty().doesNotContain("getaa").doesNotContain("secret")
                .doesNotContain("Secret").doesNotContain(id).doesNotContain(FakeIds.player(1).hashed())
                .doesNotContain(FakeIds.player(1).uuid()).doesNotContain("127.0.0.1:1401");
        }
    }
}
