package org.gregochr.home.deck.events;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.gregochr.home.platform.core.media.MusicItem;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** Which path is which view. */
class ViewReaderTest {

    private static final String REPORTED = "{\"reported\":{\"online\":true},\"desired\":null}";

    private final ViewReader sonos = new ViewReader(ServiceName.SONOS);
    private final ViewReader hue = new ViewReader(ServiceName.HUE);

    private static tools.jackson.databind.JsonNode state() {
        return JsonMapper.builder().build().readTree(REPORTED);
    }

    @Test
    void aPathWithNoKindIsNotKept() {
        assertThat(sonos.read("/home", state())).isEmpty();
        assertThat(sonos.read("home", state())).isEmpty();
        assertThat(hue.read("/home", state())).isEmpty();
    }

    @Test
    void theStatusResourceIsTheOneKeyedHomeInTheServicesStatusKind() {
        assertThat(sonos.read("household/home", state()).orElseThrow().view()).isEqualTo(new SonosHomeView(true));
        assertThat(hue.read("bridge/home", state()).orElseThrow().view()).isEqualTo(new HueHomeView(true));
        assertThat(sonos.read("bridge/home", state())).isEmpty();
        assertThat(hue.read("household/home", state())).isEmpty();
    }

    private SonosRoomView room(String reported) {
        return (SonosRoomView) sonos.read("rooms/lounge",
            JsonMapper.builder().build().readTree("{\"reported\":" + reported + ",\"desired\":null}"))
            .orElseThrow().view();
    }

    @Test
    void anItemIsReadOnlyIfItsProviderTypeAndIdAreOnes() {
        String track = "{\"item\":{\"provider\":\"apple-music\",\"type\":\"track\",\"id\":\"4321\"}}";

        assertThat(room(track).item())
            .isEqualTo(new MusicItem(MusicItem.Provider.APPLE_MUSIC, MusicItem.Type.TRACK, "4321"));
        for (String reported : List.of("{}", "{\"item\":null}", "{\"item\":\"apple-music:track:4321\"}",
            "{\"item\":{\"provider\":\"zz\",\"type\":\"track\",\"id\":\"4321\"}}",
            "{\"item\":{\"provider\":\"apple-music\",\"type\":\"zz\",\"id\":\"4321\"}}",
            "{\"item\":{\"provider\":\"apple-music\",\"type\":\"track\"}}",
            "{\"item\":{\"provider\":\"apple-music\",\"type\":\"track\",\"id\":\"a b\"}}",
            "{\"item\":{\"provider\":\"apple-music\",\"type\":\"playlist\",\"id\":\"4321\"}}")) {
            assertThat(room(reported).item()).as(reported).isNull();
        }
    }

    private final ViewReader music = new ViewReader(ServiceName.MUSIC);

    private MusicEntryView entry(String reported) {
        return (MusicEntryView) music.read("entries/dinner",
            JsonMapper.builder().build().readTree("{\"reported\":" + reported + ",\"desired\":null}"))
            .orElseThrow().view();
    }

    @Test
    void theMusicServiceHasItsEntriesAndItsLibrary() {
        assertThat(music.read("library/home", JsonMapper.builder().build()
            .readTree("{\"reported\":{\"online\":true,\"list\":\"stale\"}}")).orElseThrow().view())
            .isEqualTo(new MusicHomeView(true, "stale"));
        for (String path : List.of("library/other", "household/home", "rooms/lounge", "entries/Not A Key",
            "entries/")) {
            assertThat(music.read(path, state())).as(path).isEmpty();
        }
        assertThat(sonos.read("entries/dinner", state())).isEmpty();
        assertThat(hue.read("library/home", state())).isEmpty();
    }

    @Test
    void anEntryIsReadWholeOrGivesNoItem() {
        String item = "\"item\":{\"provider\":\"apple-music\",\"type\":\"album\",\"id\":\"4321\"}";
        MusicItem album = new MusicItem(MusicItem.Provider.APPLE_MUSIC, MusicItem.Type.ALBUM, "4321");

        assertThat(entry("{\"name\":\"Dinner\"," + item + ",\"shuffle\":false}"))
            .isEqualTo(new MusicEntryView(false, "Dinner", album, false));
        assertThat(entry("{\"name\":\"Dinner\"," + item + ",\"shuffle\":null}"))
            .isEqualTo(new MusicEntryView(false, "Dinner", album, null));
        assertThat(entry("{\"name\":\"Dinner\"," + item + "}").item()).isEqualTo(album);
        assertThat(entry("{\"name\":\"Dinner\"," + item + ",\"shuffle\":\"yes\"}").item()).isNull();
        assertThat(entry("{\"name\":7," + item + "}").name()).isNull();
        assertThat(entry("{\"name\":\"Dinner\"}").item()).isNull();
        assertThat(entry("{\"gone\":true}").gone()).isTrue();
        assertThat(entry("null")).isEqualTo(new MusicEntryView(false, null, null, null));
    }

    /** A sleeping speaker as sonos-service sends it (ADR-0045): the deck shows the same with or without the list. */
    @Test
    void aSonosRoomThatSaysWhatItDoesNotKnowReadsAsItWouldWithoutSayingSo() throws Exception {
        String reported = "{\"reported\":{\"id\":\"a1\",\"online\":false,\"coordinator\":null,\"members\":[]%s}}";
        String unknown = ",\"unknown\":[\"apiDisabled\",\"favourite\",\"playback\",\"volume\"]";

        assertThat(sonos.read("rooms/lounge", JsonMapper.shared().readTree(reported.formatted(unknown))))
            .isEqualTo(sonos.read("rooms/lounge", JsonMapper.shared().readTree(reported.formatted(""))));
    }
}
