package org.gregochr.home.sonos.room;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.GlobalPlayer;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class StationTitlesTest {

    private static final PlayerId ONE = FakeIds.player(1);
    private static final PlayerId TWO = FakeIds.player(2);
    private static final PlayerId THREE = FakeIds.player(3);

    private final StationTitles titles = new StationTitles();

    private static Favourite station(int number, String title) {
        return GlobalPlayer.station("global_svc_" + number, title, "/art");
    }

    private String titleFor(PlayerId player, int number) {
        return titles.titled(player, station(number, "Own")).title();
    }

    @Test
    void eachPlayerKeepsWhatItWasLoadedWithAndNoOtherPlayersTitle() {
        titles.loaded(List.of(ONE), station(901, "First"));
        titles.loaded(List.of(TWO), station(901, "Second"));

        assertThat(titleFor(ONE, 901)).isEqualTo("First");
        assertThat(titleFor(TWO, 901)).isEqualTo("Second");
        assertThat(titleFor(THREE, 901)).isEqualTo("Own");
        assertThat(titleFor(ONE, 902)).isEqualTo("Own");
        assertThat(titles.titled(ONE, station(901, "Own")).artUri()).isEqualTo("/art");
    }

    @Test
    void aLoadOfSomethingElseForgetsIt() {
        titles.loaded(List.of(ONE, TWO), station(901, "First"));

        titles.loaded(List.of(ONE), null);

        assertThat(titleFor(ONE, 901)).isEqualTo("Own");
        assertThat(titleFor(TWO, 901)).isEqualTo("First");
    }

    @ParameterizedTest
    @CsvSource(textBlock = """
        x-rincon-queue:queue#0, false, Own
        x-sonosapi-stream:global_svc_902?sid=279,   false, Own
        x-sonosapi-stream:global_svc_901?sid=279,   false, First
        x-rincon-mp3radio://127.0.0.1:8791/radio/global_svc_901, false, First
        x-rincon:leader,                             false, First
        x-sonosapi-stream:global_svc_901?sid=279,   true,  Own
        """)
    void aReportOfOtherMediaForgetsItAndOneOfTheStationKeepsIt(String now, boolean relayed, String title) {
        titles.loaded(List.of(ONE), station(901, "First"));
        String before = relayed ? "x-rincon-mp3radio://127.0.0.1:8791/radio/global_svc_901" : "x-rincon-queue:before#0";

        titles.reported(ONE, before, now, relayed);

        assertThat(titleFor(ONE, 901)).isEqualTo(title);
    }

    @Test
    void aReportThatChangesNothingSaysNothing() {
        titles.loaded(List.of(ONE), station(901, "First"));

        titles.reported(ONE, "x-rincon-queue:a#0", "x-rincon-queue:a#0", false);
        titles.reported(ONE, "x-rincon-queue:a#0", null, false);

        assertThat(titleFor(ONE, 901)).isEqualTo("First");
    }

    @Test
    void whoeverJoinsTakesTheLeadersTitleAndKeepsItWhenItTakesTheMusicOver() {
        titles.grouped(Topologies.groups(1, new int[] {1}, new int[] {2}, new int[] {3}));
        titles.loaded(List.of(ONE), station(901, "Morning"));
        titles.loaded(List.of(TWO), station(901, "Dinner"));
        titles.loaded(List.of(THREE), station(901, "Third"));

        titles.grouped(Topologies.groups(2, new int[] {2, 1}, new int[] {3}));
        assertThat(titleFor(ONE, 901)).isEqualTo("Dinner");

        titles.grouped(Topologies.groups(3, new int[] {1}, new int[] {2}, new int[] {3}));
        assertThat(titleFor(ONE, 901)).isEqualTo("Dinner");
        assertThat(titleFor(THREE, 901)).isEqualTo("Third");
    }

    @Test
    void joiningALeaderWithNoneLeavesNoneAndStayingInAGroupChangesNothing() {
        titles.grouped(Topologies.groups(1, new int[] {1, 2}, new int[] {3}));
        titles.loaded(List.of(TWO), station(901, "Own of two"));

        titles.grouped(Topologies.groups(2, new int[] {1, 2}, new int[] {3}));
        assertThat(titleFor(TWO, 901)).isEqualTo("Own of two");

        titles.grouped(Topologies.groups(3, new int[] {3, 2}, new int[] {1}));
        assertThat(titleFor(TWO, 901)).isEqualTo("Own");
    }
}
