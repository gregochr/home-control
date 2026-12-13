package org.gregochr.home.admin.view;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.gregochr.home.admin.read.CommandsQuery;
import org.gregochr.home.admin.read.CommandsReads;
import org.gregochr.home.admin.read.Health;
import org.gregochr.home.admin.read.HueState;
import org.gregochr.home.admin.read.HueStatus;
import org.gregochr.home.admin.read.Read;
import org.gregochr.home.admin.read.ServiceCommands;
import org.gregochr.home.admin.read.SonosState;
import org.gregochr.home.admin.read.SonosStatus;
import org.gregochr.home.admin.read.StateReader;
import org.gregochr.home.admin.read.StatusReader;
import org.gregochr.home.admin.testing.Bodies;
import org.gregochr.home.admin.testing.Reads;
import org.junit.jupiter.api.Test;

/** The health cards show exactly the fields the plan lists, and what failed to be read. */
class HealthCardsTest {

    private static List<HealthCard> cards(CommandsReads reads) {
        return HealthCards.of(reads);
    }

    private static HealthCard card(List<HealthCard> cards, String name) {
        return cards.stream().filter(each -> each.cardName().equals(name)).findFirst().orElseThrow();
    }

    private static List<String> values(HealthCard card) {
        return card.cardFacts().stream().map(fact -> fact.factLabel() + "=" + fact.factValue()).toList();
    }

    private static CommandsReads reads(ServiceCommands<SonosState, SonosStatus> sonos,
            ServiceCommands<HueState, HueStatus> hue, boolean deckConfigured, Read<Health> deck) {
        return new CommandsReads(CommandsQuery.NONE, sonos, hue, deckConfigured, deck, Reads.missing("not read"));
    }

    private static ServiceCommands<SonosState, SonosStatus> sonos(String state, Read<Health> health) {
        return new ServiceCommands<>(Reads.missing("not read"), StateReader.sonos(Bodies.tree(state)),
            StatusReader.sonos(Bodies.tree(state)), health);
    }

    private static ServiceCommands<HueState, HueStatus> hue(String state, Read<Health> health) {
        return new ServiceCommands<>(Reads.missing("not read"), StateReader.hue(Bodies.tree(state)),
            StatusReader.hue(Bodies.tree(state)), health);
    }

    @Test
    void sonosShowsItsHealthItsReadsAndEveryFieldOfHouseholdHome() {
        HealthCard sonos = card(cards(Reads.commandsAllWell(CommandsQuery.NONE)), "Sonos");

        assertThat(sonos.cardStatus()).isEqualTo("Up");
        assertThat(sonos.cardTone()).isEqualTo("good");
        assertThat(values(sonos)).containsExactly("Health=UP", "Health read=ok", "State read=ok", "Online=Yes",
            "Players found=3", "Discovery=ssdp", "Events silent=Yes", "API disabled=No", "Unresolved=2");
        assertThat(sonos.cardFacts()).extracting(Fact::factTone).containsExactly("", "", "", "good", "", "", "warn",
            "", "warn");
    }

    @Test
    void hueShowsItsHealthItsReadsAndEveryFieldOfBridgeHome() {
        HealthCard hue = card(cards(Reads.commandsAllWell(CommandsQuery.NONE)), "Hue");

        assertThat(values(hue)).containsExactly("Health=UP", "Health read=ok", "State read=ok", "Online=No",
            "TLS failed=Yes", "Key rejected=No", "Unresolved=0");
        assertThat(hue.cardFacts()).extracting(Fact::factTone).containsExactly("", "", "", "bad", "warn", "", "");
    }

    @Test
    void theDeckCardHasItsHealthAlone() {
        HealthCard deck = card(cards(Reads.commandsAllWell(CommandsQuery.NONE)), "Deck");

        assertThat(deck.cardStatus()).isEqualTo("Up");
        assertThat(values(deck)).containsExactly("Health=UP", "Health read=ok");
    }

    @Test
    void aDeckThatIsNotConfiguredHasNoCard() {
        CommandsReads well = Reads.commandsAllWell(CommandsQuery.NONE);

        List<HealthCard> cards = cards(reads(well.sonos(), well.hue(), false, Reads.missing("not configured")));

        assertThat(cards).extracting(HealthCard::cardName).containsExactly("Hue", "Sonos");
    }

    @Test
    void aServiceThatIsDownSaysDownInRed() {
        CommandsReads well = Reads.commandsAllWell(CommandsQuery.NONE);
        CommandsReads down = reads(sonos(Bodies.SONOS_STATE_WITH_STATUS, new Read.Got<>(new Health("DOWN"))),
            well.hue(), true, new Read.Got<>(new Health("")));

        List<HealthCard> cards = cards(down);

        assertThat(card(cards, "Sonos").cardStatus()).isEqualTo("Down");
        assertThat(card(cards, "Sonos").cardTone()).isEqualTo("bad");
        assertThat(values(card(cards, "Sonos")).get(0)).isEqualTo("Health=DOWN");
        assertThat(card(cards, "Deck").cardStatus()).isEqualTo("Down");
        assertThat(values(card(cards, "Deck")).get(0)).isEqualTo("Health=unknown");
    }

    @Test
    void aHealthReadThatFailedIsUnreachableWithItsReason() {
        CommandsReads failed = reads(sonos(Bodies.SONOS_STATE_WITH_STATUS, Reads.missing("timeout")),
            hue(Bodies.HUE_STATE_WITH_STATUS, Reads.missing("status 500")), true, Reads.missing("unreachable"));

        List<HealthCard> cards = cards(failed);

        assertThat(card(cards, "Sonos").cardStatus()).isEqualTo("Unreachable");
        assertThat(card(cards, "Sonos").cardTone()).isEqualTo("bad");
        assertThat(values(card(cards, "Sonos")).subList(0, 2)).containsExactly("Health=-", "Health read=timeout");
        assertThat(values(card(cards, "Hue")).subList(0, 2)).containsExactly("Health=-", "Health read=status 500");
        assertThat(values(card(cards, "Deck"))).containsExactly("Health=-", "Health read=unreachable");
    }

    @Test
    void aStateThatCouldNotBeReadSaysSoAndShowsNoStatusFields() {
        CommandsReads well = Reads.commandsAllWell(CommandsQuery.NONE);
        CommandsReads reads = reads(
            new ServiceCommands<>(Reads.missing("x"), Reads.missing("timeout"), Reads.missing("timeout"),
                new Read.Got<>(new Health("UP"))),
            new ServiceCommands<>(Reads.missing("x"), Reads.missing("bad-json"), Reads.missing("bad-json"),
                new Read.Got<>(new Health("UP"))), true, well.deck());

        List<HealthCard> cards = cards(reads);

        assertThat(values(card(cards, "Sonos"))).containsExactly("Health=UP", "Health read=ok",
            "State read=timeout");
        assertThat(values(card(cards, "Hue"))).containsExactly("Health=UP", "Health read=ok", "State read=bad-json");
    }

    @Test
    void aStatusResourceThatSaidNothingIsUnknownInEachField() {
        CommandsReads reads = reads(sonos("{\"resources\":{}}", new Read.Got<>(new Health("UP"))),
            hue("{\"resources\":{}}", new Read.Got<>(new Health("UP"))), true, new Read.Got<>(new Health("UP")));

        List<HealthCard> cards = cards(reads);

        assertThat(values(card(cards, "Sonos")).subList(3, 9)).containsExactly("Online=Unknown",
            "Players found=Unknown", "Discovery=Unknown", "Events silent=Unknown", "API disabled=Unknown",
            "Unresolved=Unknown");
        assertThat(values(card(cards, "Hue")).subList(3, 7)).containsExactly("Online=Unknown", "TLS failed=Unknown",
            "Key rejected=Unknown", "Unresolved=Unknown");
        assertThat(card(cards, "Hue").cardFacts()).extracting(Fact::factTone).containsExactly("", "", "", "warn",
            "warn", "warn", "warn");
    }

    @Test
    void discoveryByMdnsIsShownAsGiven() {
        String state = "{\"resources\":{\"household/home\":{\"reported\":{\"online\":true,\"apiDisabled\":false,"
            + "\"eventsSilent\":false,\"playersFound\":7,\"discovery\":\"mdns\",\"unresolved\":[]}}}}";

        HealthCard sonos = card(cards(reads(sonos(state, new Read.Got<>(new Health("UP"))),
            Reads.commandsAllWell(CommandsQuery.NONE).hue(), true, new Read.Got<>(new Health("UP")))), "Sonos");

        assertThat(values(sonos)).contains("Discovery=mdns");
    }

    @Test
    void aTroubleFlagIsQuietWhenNoAndAWarningWhenYes() {
        String state = "{\"resources\":{\"household/home\":{\"reported\":{\"online\":true,\"apiDisabled\":true,"
            + "\"eventsSilent\":false,\"playersFound\":0,\"discovery\":\"none\",\"unresolved\":[]}}}}";

        HealthCard sonos = card(cards(reads(sonos(state, new Read.Got<>(new Health("UP"))),
            Reads.commandsAllWell(CommandsQuery.NONE).hue(), true, new Read.Got<>(new Health("UP")))), "Sonos");

        assertThat(values(sonos).subList(3, 9)).containsExactly("Online=Yes", "Players found=0", "Discovery=none",
            "Events silent=No", "API disabled=Yes", "Unresolved=0");
        assertThat(sonos.cardFacts().get(6).factTone()).isEmpty();
        assertThat(sonos.cardFacts().get(7).factTone()).isEqualTo("warn");
        assertThat(sonos.cardFacts().get(8).factTone()).isEmpty();
    }
}
