package org.gregochr.home.admin.read;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/** What a request may ask of the Commands page: each value is checked, and a value that passes is safe to print. */
class CommandsQueryTest {

    private static final String ID = "00000000-0000-4000-8000-0000000000a1";

    @Test
    void anEmptyRequestAsksForNothing() {
        assertThat(CommandsQuery.parse(null, null, null, null, null)).contains(CommandsQuery.NONE);
        assertThat(CommandsQuery.parse("", "", "", "", "")).contains(CommandsQuery.NONE);
    }

    @Test
    void everyValidValueIsKept() {
        assertThat(CommandsQuery.parse("hue", "failed", "deck", "rooms/lounge", ID))
            .contains(new CommandsQuery("hue", "failed", "deck", "rooms/lounge", ID));
        assertThat(CommandsQuery.parse("sonos", null, null, null, null))
            .contains(new CommandsQuery("sonos", "", "", "", ""));
    }

    @ParameterizedTest
    @ValueSource(strings = {"succeeded", "failed", "merged", "superseded", "dropped_stale", "abandoned",
        "cancelled"})
    void everyFinalStatusIsAccepted(String status) {
        assertThat(CommandsQuery.parse(null, status, null, null, null)).isPresent();
    }

    @ParameterizedTest
    @ValueSource(strings = {"queued", "running", "Failed", "failed ", "fail", "succeeded,failed", "<script>"})
    void aStatusOutsideTheListIsRefused(String status) {
        assertThat(CommandsQuery.parse(null, status, null, null, null)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Hue", "SONOS", "deck", "hue,sonos", "hue ", "all"})
    void aServiceThatIsNotOneIsRefused(String service) {
        assertThat(CommandsQuery.parse(service, null, null, null, null)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Deck", "1deck", "de ck", "deck/x", "d-eck", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", "<b>",
        "%64eck"})
    void aClientThatIsNotAKeyIsRefused(String client) {
        assertThat(CommandsQuery.parse(null, null, client, null, null)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"rooms", "/lounge", "rooms/", "rooms/lounge/x", "Rooms/lounge", "rooms/Lounge",
        "rooms/1x", "rooms\\lounge", "../x", "rooms/%2e%2e"})
    void aResourceThatIsNotAPathOfTwoKeysIsRefused(String resource) {
        assertThat(CommandsQuery.parse(null, null, null, resource, null)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"bridge/home", "household/home", "rooms/bed1", "zones/bed_zone"})
    void aResourcePathOfTwoKeysIsAccepted(String resource) {
        assertThat(CommandsQuery.parse(null, null, null, resource, null)).isPresent();
    }

    @ParameterizedTest
    @ValueSource(strings = {"00000000-0000-4000-8000-00000000000A", "00000000-0000-4000-8000-0000000000a",
        "00000000-0000-4000-8000-0000000000a11", "0000000000004000800000000000000a1", "x", "../etc",
        "00000000-0000-4000-8000-0000000000a1\n", " 00000000-0000-4000-8000-0000000000a1"})
    void anIdThatIsNotALowercaseUuidIsRefused(String id) {
        assertThat(CommandsQuery.parse("hue", null, null, null, id)).isEmpty();
    }

    @Test
    void anIdNeedsItsService() {
        assertThat(CommandsQuery.parse(null, null, null, null, ID)).isEmpty();
        assertThat(CommandsQuery.parse("", null, null, null, ID)).isEmpty();
        assertThat(CommandsQuery.parse("sonos", null, null, null, ID)).isPresent();
    }

    @Test
    void theConstructorRefusesWhatParseRefuses() {
        assertThatThrownBy(() -> new CommandsQuery("deck", "", "", "", "")).isInstanceOf(IllegalArgumentException.class)
            .hasMessage("not a service");
        assertThatThrownBy(() -> new CommandsQuery("", "x", "", "", "")).isInstanceOf(IllegalArgumentException.class)
            .hasMessage("not a status");
        assertThatThrownBy(() -> new CommandsQuery("", "", "X", "", "")).isInstanceOf(IllegalArgumentException.class)
            .hasMessage("not a client");
        assertThatThrownBy(() -> new CommandsQuery("", "", "", "x", "")).isInstanceOf(IllegalArgumentException.class)
            .hasMessage("not a resource");
        assertThatThrownBy(() -> new CommandsQuery("hue", "", "", "", "x")).isInstanceOf(IllegalArgumentException.class)
            .hasMessage("not a command id");
        assertThatThrownBy(() -> new CommandsQuery("", "", "", "", ID)).isInstanceOf(IllegalArgumentException.class)
            .hasMessage("a command id needs its service");
    }

    @Test
    void aNullPartIsRefused() {
        assertThatThrownBy(() -> new CommandsQuery(null, "", "", "", "")).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new CommandsQuery("", null, "", "", "")).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new CommandsQuery("", "", null, "", "")).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new CommandsQuery("", "", "", null, "")).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new CommandsQuery("", "", "", "", null)).isInstanceOf(NullPointerException.class);
    }

    @ParameterizedTest
    @NullAndEmptySource
    void theCheckersRefuseWhatIsNotThere(String text) {
        assertThat(CommandsQuery.isClient(text)).isFalse();
        assertThat(CommandsQuery.isResource(text)).isFalse();
        assertThat(CommandsQuery.isCommandId(text)).isFalse();
    }

    @Test
    void aServiceShowsItsSectionOrBothWhenNoneIsChosen() {
        CommandsQuery both = CommandsQuery.NONE;
        CommandsQuery hue = new CommandsQuery("hue", "", "", "", "");

        assertThat(both.shows(CommandsQuery.HUE)).isTrue();
        assertThat(both.shows(CommandsQuery.SONOS)).isTrue();
        assertThat(hue.shows(CommandsQuery.HUE)).isTrue();
        assertThat(hue.shows(CommandsQuery.SONOS)).isFalse();
    }

    @Test
    void theDetailPanelIsAskedForByAnId() {
        assertThat(CommandsQuery.NONE.hasId()).isFalse();
        assertThat(new CommandsQuery("hue", "", "", "", ID).hasId()).isTrue();
    }
}
