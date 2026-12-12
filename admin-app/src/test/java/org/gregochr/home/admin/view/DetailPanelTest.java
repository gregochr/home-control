package org.gregochr.home.admin.view;

import static org.assertj.core.api.Assertions.assertThat;

import org.gregochr.home.admin.read.CommandsQuery;
import org.gregochr.home.admin.read.CommandsReads;
import org.gregochr.home.admin.testing.Bodies;
import org.gregochr.home.admin.testing.Reads;
import org.junit.jupiter.api.Test;

/** The detail panel of the Commands page. */
class DetailPanelTest {

    private static final String A1 = "00000000-0000-4000-8000-0000000000a1";
    private static final String A3 = "00000000-0000-4000-8000-0000000000a3";
    private static final String B1 = "00000000-0000-4000-8000-0000000000b1";

    private static CommandsPage page(CommandsQuery query) {
        return CommandsPage.of(Reads.commandsAllWell(query), 15);
    }

    private static CommandsQuery query(String service, String status, String client, String resource, String id) {
        return CommandsQuery.parse(service, status, client, resource, id).orElseThrow();
    }

    @Test
    void theDetailPanelShowsTheOutcomeAndLinksTheCommandItWasMergedInto() {
        CommandsQuery query = query("sonos", "", "", "", "00000000-0000-4000-8000-0000000000a2");
        CommandsReads reads = Reads.commands(query,
            Reads.sonosCommands(Bodies.SONOS_COMMANDS, Bodies.SONOS_STATE_WITH_STATUS),
            Reads.hueCommands(Bodies.HUE_COMMANDS, Bodies.HUE_STATE_WITH_STATUS), Reads.outcome(
                "{\"commandId\":\"00000000-0000-4000-8000-0000000000a2\",\"command\":\"volume-up\","
                    + "\"status\":\"merged\",\"intoCommandId\":\"" + A3 + "\",\"clientId\":\"deck\","
                    + "\"enqueuedAt\":\"e\",\"startedAt\":\"s\",\"finishedAt\":\"f\"}"));

        DetailPanel panel = CommandsPage.of(reads, 15).details().get(0);

        assertThat(panel.detTitle()).isEqualTo("Sonos command");
        assertThat(panel.detMessage()).isEmpty();
        assertThat(panel.detFacts()).extracting(Fact::factLabel).containsExactly("Command id", "Status", "Command",
            "Client", "Enqueued at", "Started at", "Finished at", "Merged into");
        assertThat(panel.detFacts()).extracting(Fact::factValue).containsExactly(
            "00000000-0000-4000-8000-0000000000a2", "merged", "volume-up", "deck", "e", "s", "f", A3);
        assertThat(panel.detFacts().get(1).factTone()).isEqualTo("off");
        assertThat(panel.detFacts().get(7)).isEqualTo(Fact.link("Merged into", A3, "commands?service=sonos&id=" + A3));
        assertThat(panel.detCloseHref()).isEqualTo("commands?service=sonos");
    }

    @Test
    void theDetailPanelShowsTheWholeProblemOfAFailedCommand() {
        CommandsQuery query = query("sonos", "failed", "", "", A1);
        CommandsReads reads = Reads.commands(query,
            Reads.sonosCommands(Bodies.SONOS_COMMANDS, Bodies.SONOS_STATE_WITH_STATUS),
            Reads.hueCommands(Bodies.HUE_COMMANDS, Bodies.HUE_STATE_WITH_STATUS),
            Reads.outcome(Bodies.tree(Bodies.SONOS_COMMANDS).get("commands").get(0).toString()));

        DetailPanel panel = CommandsPage.of(reads, 15).details().get(0);

        assertThat(panel.detFacts()).extracting(Fact::factLabel).containsExactly("Command id", "Status", "Command",
            "Resource", "Client", "Enqueued at", "Started at", "Finished at", "Problem type", "Problem title",
            "Problem detail", "Reason", "Failed step");
        assertThat(panel.detFacts().get(1).factTone()).isEqualTo("bad");
        assertThat(panel.detFacts()).filteredOn(fact -> fact.factLabel().equals("Problem type"))
            .extracting(Fact::factValue).containsExactly("urn:home-control:problem:device-offline");
        assertThat(panel.detFacts()).filteredOn(fact -> fact.factLabel().equals("Problem detail"))
            .extracting(Fact::factValue).containsExactly("The speaker did not answer");
        assertThat(panel.detFacts()).noneMatch(Fact::factLinked);
        assertThat(panel.detCloseHref()).isEqualTo("commands?service=sonos&status=failed");
    }

    @Test
    void aSupersededCommandLinksItsSurvivorAndAnotherStatusSaysIntoCommand() {
        CommandsQuery query = query("hue", "", "", "", "00000000-0000-4000-8000-0000000000b2");

        DetailPanel superseded = detail(query, "{\"status\":\"superseded\",\"intoCommandId\":\"" + B1 + "\"}");
        DetailPanel odd = detail(query, "{\"status\":\"running\",\"intoCommandId\":\"" + B1 + "\"}");
        DetailPanel noStatus = detail(query, "{\"intoCommandId\":\"" + B1 + "\"}");
        DetailPanel badInto = detail(query, "{\"status\":\"merged\",\"intoCommandId\":\"not-an-id\"}");

        assertThat(superseded.detTitle()).isEqualTo("Hue command");
        assertThat(superseded.detFacts()).contains(Fact.link("Superseded by", B1, "commands?service=hue&id=" + B1));
        assertThat(odd.detFacts()).contains(Fact.link("Into command", B1, "commands?service=hue&id=" + B1));
        assertThat(noStatus.detFacts()).contains(Fact.link("Into command", B1, "commands?service=hue&id=" + B1));
        assertThat(noStatus.detFacts()).extracting(Fact::factLabel).doesNotContain("Status");
        assertThat(badInto.detFacts()).contains(Fact.of("Merged into", "not-an-id"));
    }

    private static DetailPanel detail(CommandsQuery query, String body) {
        CommandsReads reads = Reads.commands(query,
            Reads.sonosCommands(Bodies.SONOS_COMMANDS, Bodies.SONOS_STATE_WITH_STATUS),
            Reads.hueCommands(Bodies.HUE_COMMANDS, Bodies.HUE_STATE_WITH_STATUS), Reads.outcome(body));
        return CommandsPage.of(reads, 15).details().get(0);
    }

    @Test
    void aCommandTheServiceDoesNotKnowIsNotFoundAndOutcomesAreKeptTenMinutes() {
        CommandsQuery query = query("hue", "", "", "", B1);
        CommandsReads reads = Reads.commands(query,
            Reads.sonosCommands(Bodies.SONOS_COMMANDS, Bodies.SONOS_STATE_WITH_STATUS),
            Reads.hueCommands(Bodies.HUE_COMMANDS, Bodies.HUE_STATE_WITH_STATUS), Reads.missing("status 404"));

        DetailPanel panel = CommandsPage.of(reads, 15).details().get(0);

        assertThat(panel.detMessage()).isEqualTo("not found: outcomes are kept for 10 minutes");
        assertThat(panel.detFacts()).isEmpty();
    }

    @Test
    void aDetailThatCouldNotBeReadSaysWhyAndIsNotNotFound() {
        CommandsQuery query = query("sonos", "", "", "", A1);
        CommandsReads reads = Reads.commands(query,
            Reads.sonosCommands(Bodies.SONOS_COMMANDS, Bodies.SONOS_STATE_WITH_STATUS),
            Reads.hueCommands(Bodies.HUE_COMMANDS, Bodies.HUE_STATE_WITH_STATUS), Reads.missing("timeout"));

        assertThat(CommandsPage.of(reads, 15).details().get(0).detMessage()).isEqualTo("could not be read (timeout)");
    }

    @Test
    void withNoIdThereIsNoPanel() {
        assertThat(page(CommandsQuery.NONE).details()).isEmpty();
    }
}
