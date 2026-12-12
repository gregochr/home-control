package org.gregochr.home.admin.read;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.gregochr.home.admin.testing.Bodies;
import org.junit.jupiter.api.Test;

/** The outcome reader keeps the services' order, takes absent members as unknown and shows any status as given. */
class OutcomeReaderTest {

    private static List<Outcome> list(String body) {
        return ((Read.Got<List<Outcome>>) OutcomeReader.list(Bodies.tree(body))).value();
    }

    private static Outcome one(String body) {
        return ((Read.Got<Outcome>) OutcomeReader.one(Bodies.tree(body))).value();
    }

    @Test
    void aListKeepsTheServicesOrderAndEveryMember() {
        List<Outcome> outcomes = list(Bodies.SONOS_COMMANDS);

        assertThat(outcomes).extracting(Outcome::commandId).containsExactly("00000000-0000-4000-8000-0000000000a1",
            "00000000-0000-4000-8000-0000000000a2", "00000000-0000-4000-8000-0000000000a3");
        Outcome failed = outcomes.get(0);
        assertThat(failed.command()).isEqualTo("play");
        assertThat(failed.status()).isEqualTo("failed");
        assertThat(failed.resource()).isEqualTo("rooms/lounge");
        assertThat(failed.clientId()).isEqualTo("deck");
        assertThat(failed.enqueuedAt()).isEqualTo("2026-12-12T10:00:01Z");
        assertThat(failed.startedAt()).isEqualTo("2026-12-12T10:00:02Z");
        assertThat(failed.finishedAt()).isEqualTo("2026-12-12T10:00:03Z");
        assertThat(failed.intoCommandId()).isNull();
        assertThat(failed.problem()).isEqualTo(new OutcomeProblem("urn:home-control:problem:device-offline",
            "Device offline", "The speaker did not answer", "connect-refused", "play"));
    }

    @Test
    void aMergedOutcomeNamesTheCommandThatCarriesItsEffect() {
        Outcome merged = list(Bodies.SONOS_COMMANDS).get(1);

        assertThat(merged.status()).isEqualTo("merged");
        assertThat(merged.intoCommandId()).isEqualTo("00000000-0000-4000-8000-0000000000a3");
        assertThat(merged.problem()).isNull();
        assertThat(merged.startedAt()).isNull();
    }

    @Test
    void anAbsentMemberIsNullAndTheOthersAreKept() {
        Outcome outcome = list("{\"commands\":[{\"commandId\":\"x\"}]}").get(0);

        assertThat(outcome).isEqualTo(new Outcome("x", null, null, null, null, null, null, null, null, null));
    }

    @Test
    void aMemberOfAnotherTypeIsNullForThatOutcomeOnly() {
        List<Outcome> outcomes = list("{\"commands\":[{\"commandId\":5,\"command\":\"on\",\"status\":{},"
            + "\"clientId\":true,\"problem\":\"text\"},{\"commandId\":\"y\",\"status\":\"succeeded\"}]}");

        assertThat(outcomes.get(0)).isEqualTo(new Outcome(null, "on", null, null, null, null, null, null, null, null));
        assertThat(outcomes.get(1).status()).isEqualTo("succeeded");
    }

    @Test
    void aStatusThisAppDoesNotKnowIsKeptAsGiven() {
        assertThat(list("{\"commands\":[{\"status\":\"paused_by_robot\"}]}").get(0).status())
            .isEqualTo("paused_by_robot");
    }

    @Test
    void anItemThatIsNotAnObjectIsSkipped() {
        assertThat(list("{\"commands\":[1,\"a\",null,[],{\"status\":\"failed\"}]}")).extracting(Outcome::status)
            .containsExactly("failed");
    }

    @Test
    void anEmptyListIsGood() {
        assertThat(list("{\"commands\":[]}")).isEmpty();
    }

    @Test
    void aBodyWithoutAListOfCommandsIsBadJson() {
        assertThat(OutcomeReader.list(Bodies.tree("{}"))).isEqualTo(new Read.Missing<>(Read.BAD_JSON));
        assertThat(OutcomeReader.list(Bodies.tree("{\"commands\":{}}"))).isEqualTo(new Read.Missing<>(Read.BAD_JSON));
        assertThat(OutcomeReader.list(Bodies.tree("[]"))).isEqualTo(new Read.Missing<>(Read.BAD_JSON));
    }

    @Test
    void aSingleOutcomeIsReadLikeAListItem() {
        Outcome outcome = one("{\"commandId\":\"z\",\"command\":\"on\",\"status\":\"running\",\"clientId\":\"deck\","
            + "\"enqueuedAt\":\"e\",\"startedAt\":\"s\"}");

        assertThat(outcome).isEqualTo(new Outcome("z", "on", "running", null, "deck", "e", "s", null, null, null));
    }

    @Test
    void aSingleOutcomeThatIsNotAnObjectIsBadJson() {
        assertThat(OutcomeReader.one(Bodies.tree("[]"))).isEqualTo(new Read.Missing<>(Read.BAD_JSON));
        assertThat(OutcomeReader.one(Bodies.tree("\"x\""))).isEqualTo(new Read.Missing<>(Read.BAD_JSON));
    }

    @Test
    void textIsCleanedAndBounded() {
        String hostile = "a\\u0000b\\u202ec" + "x".repeat(300);
        Outcome outcome = one("{\"command\":\"" + hostile + "\",\"problem\":{\"detail\":\"" + hostile + "\"}}");

        assertThat(outcome.command()).doesNotContain("\u0000").doesNotContain("\u202e").hasSizeLessThanOrEqualTo(200);
        assertThat(outcome.problem().detail()).doesNotContain("\u0000").hasSizeLessThanOrEqualTo(200);
    }

    @Test
    void aProblemKeepsOnlyTheMembersItHas() {
        Outcome outcome = one("{\"problem\":{\"type\":\"t\",\"reason\":\"r\",\"status\":503}}");

        assertThat(outcome.problem()).isEqualTo(new OutcomeProblem("t", null, null, "r", null));
    }
}
