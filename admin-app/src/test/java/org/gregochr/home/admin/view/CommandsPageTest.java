package org.gregochr.home.admin.view;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.gregochr.home.admin.read.CommandsQuery;
import org.gregochr.home.admin.read.CommandsReads;
import org.gregochr.home.admin.read.HueState;
import org.gregochr.home.admin.read.HueStatus;
import org.gregochr.home.admin.read.ServiceCommands;
import org.gregochr.home.admin.read.SonosState;
import org.gregochr.home.admin.read.SonosStatus;
import org.gregochr.home.admin.testing.Bodies;
import org.gregochr.home.admin.testing.Reads;
import org.junit.jupiter.api.Test;

/** The Commands page's model: sections that never merge, filters as links, pending, the detail panel. */
class CommandsPageTest {

    private static final String A1 = "00000000-0000-4000-8000-0000000000a1";
    private static final String A3 = "00000000-0000-4000-8000-0000000000a3";
    private static final String B1 = "00000000-0000-4000-8000-0000000000b1";
    private static final String C1 = "00000000-0000-4000-8000-0000000000c1";
    private static final String C2 = "00000000-0000-4000-8000-0000000000c2";

    private static CommandsPage page(CommandsQuery query) {
        return CommandsPage.of(Reads.commandsAllWell(query), 15);
    }

    private static CommandsQuery query(String service, String status, String client, String resource, String id) {
        return CommandsQuery.parse(service, status, client, resource, id).orElseThrow();
    }

    private static CommandSection section(CommandsPage page, String title) {
        return page.sections().stream().filter(each -> each.secTitle().equals(title)).findFirst().orElseThrow();
    }

    private static CommandsReads withOutcomes(CommandsQuery query, String sonosOutcomes, String hueOutcomes) {
        return Reads.commands(query, Reads.sonosCommands(sonosOutcomes, Bodies.SONOS_STATE_WITH_STATUS),
            Reads.hueCommands(hueOutcomes, Bodies.HUE_STATE_WITH_STATUS), Reads.missing(CommandsReads.NOT_READ));
    }

    @Test
    void thereIsOneSectionForEachServiceHueFirst() {
        CommandsPage page = page(CommandsQuery.NONE);

        assertThat(page.sections()).extracting(CommandSection::secTitle).containsExactly("Hue", "Sonos");
        assertThat(page.sections()).extracting(CommandSection::secId).containsExactly("hue-commands",
            "sonos-commands");
    }

    @Test
    void eachSectionKeepsItsServicesOwnOrderAndNothingIsMerged() {
        CommandsPage page = page(CommandsQuery.NONE);

        assertThat(section(page, "Hue").secRows()).extracting(CommandRow::rowCommand)
            .containsExactly("on", "light", "all-off");
        assertThat(section(page, "Sonos").secRows()).extracting(CommandRow::rowCommand)
            .containsExactly("play", "volume-up", "volume-up");
        assertThat(section(page, "Sonos").secRows()).extracting(CommandRow::rowStatus)
            .containsExactly("failed", "merged", "succeeded");
    }

    @Test
    void anOrderThatDisagreesWithTheClocksIsStillTheServicesOrder() {
        String older = "{\"commands\":[{\"commandId\":\"x\",\"command\":\"first\",\"status\":\"succeeded\","
            + "\"finishedAt\":\"2026-12-12T01:00:00Z\"},{\"commandId\":\"y\",\"command\":\"second\","
            + "\"status\":\"succeeded\",\"finishedAt\":\"2026-12-12T09:00:00Z\"},{\"commandId\":\"z\","
            + "\"command\":\"third\",\"status\":\"succeeded\"}]}";

        CommandsPage page = CommandsPage.of(withOutcomes(CommandsQuery.NONE, older, older), 15);

        assertThat(section(page, "Sonos").secRows()).extracting(CommandRow::rowCommand)
            .containsExactly("first", "second", "third");
        assertThat(section(page, "Sonos").secRows()).extracting(CommandRow::rowTime)
            .containsExactly("2026-12-12T01:00:00Z", "2026-12-12T09:00:00Z", "-");
    }

    @Test
    void aServiceFilterShowsOneSectionAndOnlyItsBanners() {
        CommandsReads reads = Reads.commands(query("hue", "", "", "", ""),
            new ServiceCommands<SonosState, SonosStatus>(Reads.missing("timeout"), Reads.missing("timeout"),
                Reads.missing("timeout"), Reads.missing("timeout")),
            Reads.hueCommands(Bodies.HUE_COMMANDS, Bodies.HUE_STATE_WITH_STATUS), Reads.missing("not read"));

        CommandsPage page = CommandsPage.of(reads, 15);

        assertThat(page.sections()).extracting(CommandSection::secTitle).containsExactly("Hue");
        assertThat(page.banners()).isEmpty();
        CommandsPage sonosOnly = CommandsPage.of(Reads.commands(query("sonos", "", "", "", ""),
            Reads.sonosCommands("{\"commands\":[]}", Bodies.SONOS_STATE_WITH_STATUS),
            new ServiceCommands<HueState, HueStatus>(Reads.missing("timeout"), Reads.missing("timeout"),
                Reads.missing("timeout"), Reads.missing("timeout")), Reads.missing("not read")), 15);
        assertThat(sonosOnly.sections()).extracting(CommandSection::secTitle).containsExactly("Sonos");
        assertThat(sonosOnly.banners()).isEmpty();
    }

    @Test
    void aFailedReadIsABannerAndAnEmptySection() {
        CommandsReads reads = Reads.commands(CommandsQuery.NONE,
            new ServiceCommands<>(Reads.missing("timeout"), Reads.missing("status 500"), Reads.missing("status 500"),
                Reads.missing("unreachable")), Reads.hueCommands(Bodies.HUE_COMMANDS, Bodies.HUE_STATE_WITH_STATUS),
            Reads.missing("not read"));

        CommandsPage page = CommandsPage.of(reads, 15);

        assertThat(page.banners()).extracting(Banner::bannerText).containsExactly(
            "Sonos commands could not be read (timeout).", "Sonos state could not be read (status 500).");
        assertThat(section(page, "Sonos").secRows()).isEmpty();
        assertThat(section(page, "Sonos").secHasRows()).isFalse();
        assertThat(section(page, "Hue").secHasRows()).isTrue();
    }

    @Test
    void theHueReadsBannerComesBeforeTheSonosOnes() {
        CommandsReads reads = Reads.commands(CommandsQuery.NONE,
            new ServiceCommands<>(Reads.missing("a"), Reads.missing("b"), Reads.missing("b"), Reads.missing("b")),
            new ServiceCommands<>(Reads.missing("c"), Reads.missing("d"), Reads.missing("d"), Reads.missing("d")),
            Reads.missing("not read"));

        assertThat(CommandsPage.of(reads, 15).banners()).extracting(Banner::bannerText).containsExactly(
            "Hue commands could not be read (c).", "Hue state could not be read (d).",
            "Sonos commands could not be read (a).", "Sonos state could not be read (b).");
    }

    @Test
    void theStatusFilterAppliesToTheListAndTheLabelSaysInTheLastTwoHundred() {
        CommandsPage page = page(query("", "merged", "", "", ""));

        assertThat(section(page, "Sonos").secRows()).extracting(CommandRow::rowStatus).containsExactly("merged");
        assertThat(section(page, "Sonos").secNote()).isEqualTo("Showing 1 merged outcomes in the newest 200 "
            + "listed, newest first. Pending commands are not listed under a status or client filter.");
        assertThat(section(page, "Hue").secRows()).isEmpty();
        assertThat(section(page, "Hue").secNote()).contains("Showing 0 merged outcomes in the newest 200 listed");
    }

    @Test
    void aClientOrStatusFilterSaysPendingCommandsAreNotListedAndNoFilterOrAResourceFilterDoesNot() {
        String line = "Pending commands are not listed under a status or client filter.";

        assertThat(section(page(query("", "", "deck", "", "")), "Sonos").secNote()).endsWith(line);
        assertThat(section(page(query("", "failed", "", "", "")), "Hue").secNote()).endsWith(line);
        assertThat(section(page(CommandsQuery.NONE), "Sonos").secNote()).doesNotContain("Pending");
        assertThat(section(page(query("", "", "", "rooms/lounge", "")), "Sonos").secNote())
            .doesNotContain("Pending");
    }

    @Test
    void aListThatReachedTheTwoHundredCapSaysItWasCut() {
        String outcome = "{\"commandId\":\"" + A1 + "\",\"command\":\"on\",\"status\":\"succeeded\"}";
        String atCap = "{\"commands\":[" + String.join(",", java.util.Collections.nCopies(200, outcome)) + "]}";
        String justUnder = "{\"commands\":[" + String.join(",", java.util.Collections.nCopies(199, outcome)) + "]}";

        CommandsPage capped = CommandsPage.of(withOutcomes(CommandsQuery.NONE, atCap, justUnder), 15);

        assertThat(section(capped, "Sonos").secNote())
            .isEqualTo("Showing 200 recent outcomes, newest recorded first. The service's list was cut at 200.");
        assertThat(section(capped, "Hue").secNote())
            .isEqualTo("Showing 199 recent outcomes, newest recorded first.");
    }

    @Test
    void withoutAStatusFilterTheNoteCountsWhatIsShown() {
        assertThat(section(page(CommandsQuery.NONE), "Sonos").secNote())
            .isEqualTo("Showing 3 recent outcomes, newest recorded first.");
    }

    @Test
    void aStatusFilterMatchesTheWholeStatusAndNotAPartOfIt() {
        String body = "{\"commands\":[{\"command\":\"a\",\"status\":\"failed\"},{\"command\":\"b\","
            + "\"status\":\"failed_late\"},{\"command\":\"c\"}]}";

        CommandsPage page = CommandsPage.of(withOutcomes(query("", "failed", "", "", ""), body, body), 15);

        assertThat(section(page, "Hue").secRows()).extracting(CommandRow::rowCommand).containsExactly("a");
    }

    @Test
    void theColumnsAreAsTheServiceGaveThem() {
        CommandRow failed = section(page(CommandsQuery.NONE), "Sonos").secRows().get(0);

        assertThat(failed.rowTime()).isEqualTo("2026-12-12T10:00:03Z");
        assertThat(failed.rowClient().cellText()).isEqualTo("deck");
        assertThat(failed.rowResource().cellText()).isEqualTo("rooms/lounge");
        assertThat(failed.rowCommand()).isEqualTo("play");
        assertThat(failed.rowStatus()).isEqualTo("failed");
        assertThat(failed.rowTone()).isEqualTo("bad");
        assertThat(failed.rowProblem()).isEqualTo("device-offline (connect-refused)");
    }

    @Test
    void theClientAndResourceCellsLinkToTheirFiltersAndKeepTheOthers() {
        CommandRow row = section(page(query("sonos", "failed", "", "", "")), "Sonos").secRows().get(0);

        assertThat(row.rowClient())
            .isEqualTo(new Cell("deck", true, "commands?service=sonos&status=failed&client=deck"));
        assertThat(row.rowResource()).isEqualTo(new Cell("rooms/lounge", true,
            "commands?service=sonos&status=failed&resource=rooms%2Flounge"));
    }

    @Test
    void theDetailLinkNamesTheRowsOwnServiceAndKeepsTheFilters() {
        CommandsPage page = page(query("", "failed", "deck", "", ""));

        assertThat(section(page, "Sonos").secRows().get(0).rowDetail())
            .isEqualTo(new Cell("details", true, "commands?service=sonos&status=failed&client=deck&id=" + A1));
        assertThat(section(page, "Hue").secRows()).extracting(CommandRow::rowCommand).containsExactly("all-off");
    }

    @Test
    void aValueThatIsNotAValidFilterIsPlainTextAndNeverALink() {
        String body = "{\"commands\":[{\"commandId\":\"not-an-id\",\"command\":\"on\",\"status\":\"succeeded\","
            + "\"clientId\":\"Bad Client\",\"resource\":\"rooms/a/b\"},{\"command\":\"off\","
            + "\"status\":\"succeeded\"}]}";

        List<CommandRow> rows = section(CommandsPage.of(withOutcomes(CommandsQuery.NONE, body, body), 15), "Hue")
            .secRows();

        assertThat(rows.get(0).rowClient()).isEqualTo(new Cell("Bad Client", false, ""));
        assertThat(rows.get(0).rowResource()).isEqualTo(new Cell("rooms/a/b", false, ""));
        assertThat(rows.get(0).rowDetail()).isEqualTo(new Cell("-", false, ""));
        assertThat(rows.get(1).rowClient()).isEqualTo(new Cell("-", false, ""));
        assertThat(rows.get(1).rowResource()).isEqualTo(new Cell("-", false, ""));
    }

    @Test
    void anOutcomeWithNothingButAnIdShowsDashesAndNoProblem() {
        String body = "{\"commands\":[{\"commandId\":\"" + A1 + "\"}]}";

        CommandRow row = section(CommandsPage.of(withOutcomes(CommandsQuery.NONE, body, body), 15), "Sonos")
            .secRows().get(0);

        assertThat(row.rowTime()).isEqualTo("-");
        assertThat(row.rowCommand()).isEqualTo("-");
        assertThat(row.rowStatus()).isEqualTo("-");
        assertThat(row.rowProblem()).isEmpty();
    }

    @Test
    void aCancelledCommandIsShownAsTextInAQuietColourAndItsCancelMembersAreIgnored() {
        String body = "{\"commands\":[{\"command\":\"ramp\",\"status\":\"cancelled\",\"cancelReason\":"
            + "\"overridden\",\"byCommandId\":\"00000000-0000-4000-8000-000000000002\"}]}";

        CommandRow row = section(CommandsPage.of(withOutcomes(CommandsQuery.NONE, body, body), 15), "Hue")
            .secRows().get(0);

        assertThat(row.rowStatus()).isEqualTo("cancelled");
        assertThat(row.rowTone()).isEqualTo("off");
    }

    @Test
    void anUnknownStatusIsShownAsGivenInAQuietColour() {
        String body = "{\"commands\":[{\"command\":\"on\",\"status\":\"vaporised\"}]}";

        CommandRow row = section(CommandsPage.of(withOutcomes(CommandsQuery.NONE, body, body), 15), "Hue")
            .secRows().get(0);

        assertThat(row.rowStatus()).isEqualTo("vaporised");
        assertThat(row.rowTone()).isEqualTo("off");
    }

    @Test
    void theProblemColumnShowsTheTypeAndTheReasonWhicheverArePresent() {
        String body = "{\"commands\":[{\"problem\":{\"type\":\"urn:home-control:problem:conflict\"}},"
            + "{\"problem\":{\"reason\":\"no-snapshot\"}},{\"problem\":{\"type\":\"other:type\",\"reason\":\"r\"}},"
            + "{\"problem\":{}},{\"command\":\"x\"}]}";

        List<CommandRow> rows = section(CommandsPage.of(withOutcomes(CommandsQuery.NONE, body, body), 15), "Hue")
            .secRows();

        assertThat(rows).extracting(CommandRow::rowProblem).containsExactly("conflict", "(no-snapshot)",
            "other:type (r)", "", "");
    }

    @Test
    void everyStatusHasItsColour() {
        assertThat(StatusTone.of("succeeded")).isEqualTo(Tone.GOOD);
        assertThat(StatusTone.of("failed")).isEqualTo(Tone.BAD);
        assertThat(StatusTone.of("dropped_stale")).isEqualTo(Tone.WARN);
        assertThat(StatusTone.of("abandoned")).isEqualTo(Tone.WARN);
        assertThat(StatusTone.of("queued")).isEqualTo(Tone.WARN);
        assertThat(StatusTone.of("running")).isEqualTo(Tone.WARN);
        assertThat(StatusTone.of("merged")).isEqualTo(Tone.OFF);
        assertThat(StatusTone.of("superseded")).isEqualTo(Tone.OFF);
        assertThat(StatusTone.of("cancelled")).isEqualTo(Tone.OFF);
        assertThat(StatusTone.of("other")).isEqualTo(Tone.OFF);
    }

    @Test
    void theFilterLinksKeepTheOtherFiltersAndMarkTheCurrentChoice() {
        CommandsPage page = page(query("hue", "failed", "deck", "rooms/lounge", ""));

        assertThat(page.serviceLinks()).containsExactly(
            new FilterLink("All services", "commands?status=failed&client=deck&resource=rooms%2Flounge", false),
            new FilterLink("Hue", "commands?service=hue&status=failed&client=deck&resource=rooms%2Flounge", true),
            new FilterLink("Sonos", "commands?service=sonos&status=failed&client=deck&resource=rooms%2Flounge",
                false));
        assertThat(page.statusLinks()).extracting(FilterLink::filterText).containsExactly("All statuses", "succeeded",
            "failed", "merged", "superseded", "dropped_stale", "abandoned", "cancelled");
        assertThat(page.statusLinks()).filteredOn(FilterLink::filterCurrent).extracting(FilterLink::filterText)
            .containsExactly("failed");
        assertThat(page.statusLinks().get(0).filterHref())
            .isEqualTo("commands?service=hue&client=deck&resource=rooms%2Flounge");
        assertThat(page.statusLinks().get(3).filterHref())
            .isEqualTo("commands?service=hue&status=merged&client=deck&resource=rooms%2Flounge");
    }

    @Test
    void withNoFilterTheAllChoicesAreCurrent() {
        CommandsPage page = page(CommandsQuery.NONE);

        assertThat(page.serviceLinks()).filteredOn(FilterLink::filterCurrent).extracting(FilterLink::filterText)
            .containsExactly("All services");
        assertThat(page.statusLinks()).filteredOn(FilterLink::filterCurrent).extracting(FilterLink::filterText)
            .containsExactly("All statuses");
        assertThat(page.activeFilters()).isEmpty();
    }

    @Test
    void theClientAndResourceFiltersInForceCanBeRemovedOneAtATime() {
        CommandsPage page = page(query("sonos", "failed", "deck", "rooms/lounge", ""));

        assertThat(page.activeFilters()).containsExactly(
            new ActiveFilter("client: deck", "commands?service=sonos&status=failed&resource=rooms%2Flounge"),
            new ActiveFilter("resource: rooms/lounge", "commands?service=sonos&status=failed&client=deck"));
    }

    @Test
    void aPendingResourceIsListedWithALinkToItsCommand() {
        CommandsPage page = page(CommandsQuery.NONE);

        assertThat(section(page, "Sonos").secPending()).containsExactly(new PendingRow("rooms/lounge",
            new Cell(C1, true, "commands?service=sonos&id=" + C1)));
        assertThat(section(page, "Hue").secPending()).containsExactly(new PendingRow("zones/bed_zone",
            new Cell(C2, true, "commands?service=hue&id=" + C2)));
        assertThat(section(page, "Sonos").secHasPending()).isTrue();
    }

    @Test
    void aPendingCommandAlreadyInTheOutcomesIsDropped() {
        String outcomes = "{\"commands\":[{\"commandId\":\"" + C1
            + "\",\"command\":\"play\",\"status\":\"succeeded\"}]}";

        CommandsPage page = CommandsPage.of(withOutcomes(CommandsQuery.NONE, outcomes, outcomes), 15);

        assertThat(section(page, "Sonos").secPending()).isEmpty();
        assertThat(section(page, "Sonos").secHasPending()).isFalse();
        assertThat(section(page, "Hue").secPending()).extracting(PendingRow::pendResource)
            .containsExactly("zones/bed_zone");
    }

    @Test
    void aPendingCommandNotInTheOutcomesStaysEvenWhenAnotherOneIs() {
        String outcomes = "{\"commands\":[{\"commandId\":\"" + A1 + "\"},{\"command\":\"no id\"}]}";

        CommandsPage page = CommandsPage.of(withOutcomes(CommandsQuery.NONE, outcomes, outcomes), 15);

        assertThat(section(page, "Sonos").secPending()).hasSize(1);
    }

    @Test
    void theHomeResourcesOfBothServicesCanBePending() {
        String sonosState = "{\"resources\":{\"household/home\":{\"reported\":{},\"pendingCommandId\":\"" + A3
            + "\"}}}";
        String hueState = "{\"resources\":{\"bridge/home\":{\"reported\":{},\"pendingCommandId\":\"" + B1
            + "\"},\"rooms/lounge\":{\"reported\":{},\"pendingCommandId\":\"not-an-id\"}}}";
        CommandsReads reads = Reads.commands(CommandsQuery.NONE,
            Reads.sonosCommands("{\"commands\":[]}", sonosState), Reads.hueCommands("{\"commands\":[]}", hueState),
            Reads.missing("not read"));

        CommandsPage page = CommandsPage.of(reads, 15);

        assertThat(section(page, "Sonos").secPending()).extracting(PendingRow::pendResource)
            .containsExactly("household/home");
        assertThat(section(page, "Hue").secPending()).extracting(PendingRow::pendResource)
            .containsExactly("rooms/lounge", "bridge/home");
        assertThat(section(page, "Hue").secPending().get(0).pendCommand()).isEqualTo(new Cell("not-an-id", false, ""));
    }

    @Test
    void aStatusOrClientFilterListsNoPendingResourceBecauseItsClientAndStatusAreNotKnown() {
        assertThat(section(page(query("", "failed", "", "", "")), "Sonos").secPending()).isEmpty();
        assertThat(section(page(query("", "", "deck", "", "")), "Sonos").secPending()).isEmpty();
        assertThat(section(page(query("", "", "deck", "", "")), "Hue").secPending()).isEmpty();
    }

    @Test
    void aResourceFilterListsOnlyThatResourcesPendingCommand() {
        CommandsPage lounge = page(query("", "", "", "rooms/lounge", ""));
        CommandsPage other = page(query("", "", "", "rooms/bed1", ""));

        assertThat(section(lounge, "Sonos").secPending()).extracting(PendingRow::pendResource)
            .containsExactly("rooms/lounge");
        assertThat(section(lounge, "Hue").secPending()).isEmpty();
        assertThat(section(other, "Sonos").secPending()).isEmpty();
    }

    @Test
    void aPendingListWithNoStateReadIsEmpty() {
        CommandsReads reads = Reads.commands(CommandsQuery.NONE,
            new ServiceCommands<>(Reads.outcomes(Bodies.SONOS_COMMANDS), Reads.missing("timeout"),
                Reads.missing("timeout"), Reads.missing("timeout")),
            new ServiceCommands<>(Reads.outcomes(Bodies.HUE_COMMANDS), Reads.missing("timeout"),
                Reads.missing("timeout"), Reads.missing("timeout")), Reads.missing("not read"));

        CommandsPage page = CommandsPage.of(reads, 15);

        assertThat(section(page, "Sonos").secPending()).isEmpty();
        assertThat(section(page, "Hue").secPending()).isEmpty();
    }


    @Test
    void theFrameMarksCommandsAsTheCurrentPageAndHasTheDots() {
        Frame frame = CommandsPage.of(Reads.commandsAllWell(CommandsQuery.NONE), 15).frame();
        Frame off = CommandsPage.of(Reads.commandsAllWell(CommandsQuery.NONE), 0).frame();

        assertThat(frame.frameTitle()).isEqualTo("Commands");
        assertThat(frame.frameNav()).containsExactly(new Frame.Nav("Devices", "", false),
            new Frame.Nav("Favourites and scenes", "catalogue", false),
            new Frame.Nav("Music", "music", false),
            new Frame.Nav("Commands", "commands", true), new Frame.Nav("Discovery", "discovery", false));
        assertThat(frame.frameRefreshes()).isTrue();
        assertThat(frame.frameRefreshSeconds()).isEqualTo(15);
        assertThat(off.frameRefreshes()).isFalse();
        assertThat(frame.frameDots()).extracting(Dot::dotName).containsExactly("Sonos", "Hue", "Deck");
        assertThat(frame.frameDots()).extracting(Dot::dotLabel).containsExactly("Online", "Offline", "Up");
    }

    @Test
    void aServiceWhoseStateCouldNotBeReadIsUnreachableInTheSidebar() {
        CommandsReads reads = Reads.commands(CommandsQuery.NONE,
            new ServiceCommands<>(Reads.outcomes(Bodies.SONOS_COMMANDS), Reads.missing("timeout"),
                Reads.missing("timeout"), Reads.missing("timeout")),
            Reads.hueCommands(Bodies.HUE_COMMANDS, Bodies.HUE_STATE_WITH_STATUS), Reads.missing("not read"));

        assertThat(CommandsPage.of(reads, 15).frame().frameDots().get(0)).isEqualTo(
            new Dot("Sonos", "bad", "Unreachable"));
    }

    @Test
    void theModelNamesEachPartForTheTemplate() {
        CommandsPage page = page(CommandsQuery.NONE);

        Map<String, Object> model = page.model();

        assertThat(model.keySet()).containsExactly("frame", "banners", "serviceLinks", "statusLinks", "activeFilters",
            "details", "sections", "cards");
        assertThat(model.get("frame")).isSameAs(page.frame());
        assertThat(model.get("sections")).isEqualTo(page.sections());
        assertThat(model.get("cards")).isEqualTo(page.cards());
    }

    @Test
    void theCardsAreTheHealthCards() {
        assertThat(page(CommandsQuery.NONE).cards()).extracting(HealthCard::cardName)
            .containsExactly("Hue", "Sonos", "Deck");
    }

    @Test
    void theBadRequestPageHasOnlyAFrame() {
        BadRequestPage page = BadRequestPage.of();

        assertThat(page.frame().frameTitle()).isEqualTo("Bad request");
        assertThat(page.frame().frameRefreshes()).isFalse();
        assertThat(page.frame().frameDots()).isEmpty();
        assertThat(page.frame().frameNav()).noneMatch(Frame.Nav::navCurrent);
        assertThat(page.model()).containsOnlyKeys("frame");
    }

    @Test
    void anOutcomeReadThatIsAGotOfNothingIsAnEmptySection() {
        CommandsReads reads = Reads.commands(CommandsQuery.NONE,
            Reads.sonosCommands("{\"commands\":[]}", Bodies.SONOS_STATE),
            Reads.hueCommands("{\"commands\":[]}", Bodies.HUE_STATE), Reads.missing("not read"));

        CommandsPage page = CommandsPage.of(reads, 15);

        assertThat(page.banners()).isEmpty();
        assertThat(section(page, "Hue").secRows()).isEmpty();
        assertThat(section(page, "Hue").secNote()).isEqualTo("Showing 0 recent outcomes, newest recorded first.");
    }
}
