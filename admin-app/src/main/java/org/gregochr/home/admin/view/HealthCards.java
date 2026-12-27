package org.gregochr.home.admin.view;

import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.admin.read.CommandsReads;
import org.gregochr.home.admin.read.Health;
import org.gregochr.home.admin.read.HueStatus;
import org.gregochr.home.admin.read.MusicLibrary;
import org.gregochr.home.admin.read.MusicStatusReads;
import org.gregochr.home.admin.read.Read;
import org.gregochr.home.admin.read.SonosStatus;

/**
 * The health cards of the Commands page (STEP-8, 8c): informational, and only what the services' APIs give. Each shows
 * the service's {@code /actuator/health} status and how the reads went, and the fields of its status resource:
 * {@code household/home} for Sonos and {@code bridge/home} for Hue. The deck adapter's card has its health alone,
 * and the music service's how its list stands.
 */
final class HealthCards {

    private static final String UNKNOWN = "Unknown";

    private HealthCards() {
    }

    /**
     * Builds the cards.
     *
     * @param reads what was read
     * @return Hue, Sonos (the order of the sections) and then the deck adapter and the music service when they are
     *     configured
     */
    static List<HealthCard> of(CommandsReads reads) {
        List<HealthCard> cards = new ArrayList<>();
        cards.add(hue(reads));
        cards.add(sonos(reads));
        if (reads.deckConfigured()) {
            cards.add(card("Deck", reads.deck(), healthFacts(reads.deck())));
        }
        if (reads.music().health().configured()) {
            cards.add(music(reads.music()));
        }
        return cards;
    }

    private static HealthCard music(MusicStatusReads reads) {
        Read<Health> health = reads.health().health();
        List<Fact> facts = healthFacts(health);
        facts.add(Fact.of("State read", outcome(reads.library())));
        if (reads.library() instanceof Read.Got<MusicLibrary> got) {
            MusicLibrary library = got.value();
            facts.add(Fact.of("List", MusicWords.statusName(library.list()), MusicWords.statusTone(library.list())));
            facts.add(library.problems().isEmpty() ? Fact.of("Problems", "0")
                : Fact.of("Problems", Integer.toString(library.problems().size()), Tone.WARN));
        }
        return card("Music", health, facts);
    }

    private static HealthCard sonos(CommandsReads reads) {
        List<Fact> facts = healthFacts(reads.sonos().health());
        facts.add(Fact.of("State read", outcome(reads.sonos().state())));
        if (reads.sonos().status() instanceof Read.Got<SonosStatus> got) {
            SonosStatus status = got.value();
            facts.add(online(status.online()));
            facts.add(Fact.of("Players found", status.playersFound() == null ? UNKNOWN
                : Integer.toString(status.playersFound())));
            facts.add(Fact.of("Discovery", status.discovery() == null ? UNKNOWN : status.discovery()));
            facts.add(trouble("Events silent", status.eventsSilent()));
            facts.add(trouble("API disabled", status.apiDisabled()));
            facts.add(unresolved(status.unresolved()));
        }
        return card("Sonos", reads.sonos().health(), facts);
    }

    private static HealthCard hue(CommandsReads reads) {
        List<Fact> facts = healthFacts(reads.hue().health());
        facts.add(Fact.of("State read", outcome(reads.hue().state())));
        if (reads.hue().status() instanceof Read.Got<HueStatus> got) {
            HueStatus status = got.value();
            facts.add(online(status.online()));
            facts.add(trouble("TLS failed", status.tlsFailed()));
            facts.add(trouble("Key rejected", status.keyRejected()));
            facts.add(unresolved(status.unresolved()));
        }
        return card("Hue", reads.hue().health(), facts);
    }

    private static HealthCard card(String name, Read<Health> health, List<Fact> facts) {
        if (health instanceof Read.Got<Health> got) {
            return got.value().up() ? new HealthCard(name, Tone.GOOD.css(), "Up", facts)
                : new HealthCard(name, Tone.BAD.css(), "Down", facts);
        }
        return new HealthCard(name, Tone.BAD.css(), "Unreachable", facts);
    }

    /** The first facts of every card: what the health said and how the read went. */
    private static List<Fact> healthFacts(Read<Health> health) {
        List<Fact> facts = new ArrayList<>();
        String status = "-";
        if (health instanceof Read.Got<Health> got) {
            status = got.value().status().isEmpty() ? "unknown" : got.value().status();
        }
        facts.add(Fact.of("Health", status));
        facts.add(Fact.of("Health read", outcome(health)));
        return facts;
    }

    private static String outcome(Read<?> read) {
        return read instanceof Read.Missing<?> missing ? missing.why() : "ok";
    }

    private static Fact online(Boolean online) {
        if (online == null) {
            return Fact.of("Online", UNKNOWN, Tone.WARN);
        }
        return online ? Fact.of("Online", "Yes", Tone.GOOD) : Fact.of("Online", "No", Tone.BAD);
    }

    /** A flag that is a trouble when true: Yes is a warning, No is quiet. */
    private static Fact trouble(String label, Boolean flag) {
        if (flag == null) {
            return Fact.of(label, UNKNOWN, Tone.WARN);
        }
        return flag ? Fact.of(label, "Yes", Tone.WARN) : Fact.of(label, "No");
    }

    private static Fact unresolved(Integer count) {
        if (count == null) {
            return Fact.of("Unresolved", UNKNOWN, Tone.WARN);
        }
        return count > 0 ? Fact.of("Unresolved", Integer.toString(count), Tone.WARN) : Fact.of("Unresolved", "0");
    }
}
