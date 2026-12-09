package org.gregochr.home.deck.deck;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.gregochr.home.deck.events.CommandOutcome;
import org.gregochr.home.deck.testing.Layouts;
import org.junit.jupiter.api.Test;

/** The words of {@code deck_last_error} and the list behind {@code GET /v1/variables}. */
class ErrorTextAndListTest {

    private static final Instant WHEN = Instant.parse("2026-12-05T10:00:00Z");

    private static CommandOutcome outcome(String resource, String command, String status, String problem) {
        return new CommandOutcome(resource, command, status, problem, "deck", WHEN);
    }

    @Test
    void aFailedCommandIsKeyCommandAndReason() {
        assertThat(ErrorText.of(outcome("rooms/lounge", "playpause", "failed",
            "urn:home-control:problem:device-offline"))).isEqualTo("lounge playpause: device-offline");
    }

    @Test
    void aCommandDroppedAsStaleSaysStale() {
        assertThat(ErrorText.of(outcome("rooms/lounge", "toggle", "dropped_stale", null)))
            .isEqualTo("lounge toggle: stale");
        assertThat(ErrorText.of(outcome("rooms/lounge", "toggle", "dropped_stale", "urn:x:y:other")))
            .isEqualTo("lounge toggle: stale");
    }

    @Test
    void aFailureWithNoProblemTypeSaysFailed() {
        assertThat(ErrorText.of(outcome("zones/guest_room", "off", "failed", null)))
            .isEqualTo("guest_room off: failed");
        assertThat(ErrorText.of(outcome("zones/guest_room", "off", "failed", "urn:x:y:")))
            .isEqualTo("guest_room off: failed");
    }

    @Test
    void aPartTheEventLacksIsLeftOut() {
        assertThat(ErrorText.of(outcome(null, "toggle", "failed", "urn:x:y:busy"))).isEqualTo("toggle: busy");
        assertThat(ErrorText.of(outcome("rooms/lounge", null, "failed", "urn:x:y:busy")))
            .isEqualTo("lounge: busy");
        assertThat(ErrorText.of(outcome(null, null, "failed", "urn:x:y:busy"))).isEqualTo("busy");
        assertThat(ErrorText.of(outcome("bridge", " ", "failed", "urn:x:y:busy"))).isEqualTo("bridge: busy");
    }

    @Test
    void aResourceWithNoSlashIsTakenWhole() {
        assertThat(ErrorText.of(outcome("lounge", "toggle", "failed", "urn:x:y:busy")))
            .isEqualTo("lounge toggle: busy");
    }

    @Test
    void theWholeTextIsSanitisedAndCutToFortyCodePoints() {
        String text = ErrorText.of(outcome("rooms/lounge", "x$(custom:y)" + "c".repeat(60), "failed",
            "urn:x:y:busy"));

        assertThat(text).hasSize(40).doesNotContain("$(");
    }

    @Test
    void theListHasEveryNameSortedWithItsStatusAndNoValue() {
        List<VariableList.Entry> entries = VariableList.of(Layouts.sample(), name -> "pending");

        assertThat(entries).hasSize(Layouts.sample().variableCount());
        assertThat(entries).extracting(VariableList.Entry::name).isSorted().doesNotHaveDuplicates();
        assertThat(entries).extracting(VariableList.Entry::status).containsOnly("pending");
        assertThat(entries.getFirst()).isEqualTo(new VariableList.Entry("deck_last_error", "pending"));
    }

    @Test
    void theStatusOfEachNameIsAskedByName() {
        List<VariableList.Entry> entries = VariableList.of(Layouts.sample(),
            name -> Map.of("hue_online", "ok").getOrDefault(name, "unpushed"));

        assertThat(entries).contains(new VariableList.Entry("hue_online", "ok"),
            new VariableList.Entry("sonos_online", "unpushed"));
    }
}
