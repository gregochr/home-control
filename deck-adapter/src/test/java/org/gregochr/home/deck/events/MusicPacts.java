package org.gregochr.home.deck.events;

import java.util.function.Consumer;

import au.com.dius.pact.consumer.dsl.LambdaDslObject;
import au.com.dius.pact.consumer.dsl.PactBuilder;
import au.com.dius.pact.core.model.PactSpecVersion;
import au.com.dius.pact.core.model.V4Pact;

/**
 * What the adapter reads from {@code music-service}'s event stream, as one pact (STEP-12B section 8): a snapshot with
 * a station and a shuffled playlist, an entry changed and one taken out, the list going stale, an occurrence, and the
 * one HTTP answer the adapter acts on, a refused open. {@code music-service} verifies it in {@code
 * MusicDeckPactTest}.
 */
final class MusicPacts {

    static final String PROVIDER = "music-service";

    static final String SNAPSHOT = "a snapshot with a station, a shuffled playlist and a list that is ok";
    static final String CHANGED = "a state event for an entry that has changed";
    static final String GONE = "a state event for an entry taken out of the list";
    static final String STALE = "a state event for a list that is stale";
    static final String OCCURRENCE = "an occurrence for a catalogue change";
    static final String REFUSED = "a request to follow the events from an address that holds eight streams";

    private static final String GOOD = "the list is right and has a station and a shuffled playlist";
    private static final String FULL_ADDRESS = "this address already holds 8 event streams";
    private static final String STATION_ID = "global_svc_[0-9]{1,6}";
    private static final String PLAYLIST_ID = "pl\\.[A-Za-z0-9-]{1,64}";
    private static final String NUMBER_ID = "[0-9]{1,20}";

    private MusicPacts() {
    }

    static V4Pact pact(PactBuilder builder) {
        PactBodies.message(builder, SNAPSHOT, GOOD, PactBodies.snapshot(1, resources -> {
            resources.object("entries/calm", entry -> entry.object("reported", reported -> {
                entryReported(reported, "global-player", "station", STATION_ID, "global_svc_374");
                reported.nullValue("shuffle");
            }));
            resources.object("entries/dinner", entry -> entry.object("reported", reported -> {
                entryReported(reported, "apple-music", "playlist", PLAYLIST_ID,
                    "pl.0123456789abcdef0123456789abcdef");
                reported.booleanValue("shuffle", true);
            }));
            resources.object("library/home", home -> home.object("reported", library("ok")));
        }));
        PactBodies.message(builder, CHANGED, "an entry of the list is changed to an album", PactBodies.state(2,
            "entries/dinner", data -> data.object("reported", reported -> {
                entryReported(reported, "apple-music", "album", NUMBER_ID, "1234567890");
                reported.nullValue("shuffle");
            })));
        PactBodies.message(builder, GONE, "an entry is taken out of the list",
            PactBodies.stateReporting(3, "entries/dinner", "gone", true));
        PactBodies.message(builder, STALE, "the list file has a mistake in one entry",
            PactBodies.state(4, "library/home", data -> data.object("reported", library("stale"))));
        PactBodies.message(builder, OCCURRENCE, "the list is changed", PactBodies.occurrence(5));
        PactBodies.refusal(builder, REFUSED, FULL_ADDRESS);
        return builder.toPact();
    }

    private static void entryReported(LambdaDslObject reported, String provider, String type, String idRegex,
            String idExample) {
        reported.booleanValue("online", true);
        reported.stringType("name", "Dinner");
        reported.object("item", item -> {
            item.stringValue("provider", provider);
            item.stringValue("type", type);
            item.stringMatcher("id", idRegex, idExample);
        });
    }

    private static Consumer<LambdaDslObject> library(String list) {
        return reported -> {
            reported.booleanValue("online", true);
            reported.stringValue("list", list);
        };
    }

    static V4Pact built() {
        return pact(new PactBuilder("deck-adapter", PROVIDER, PactSpecVersion.V4));
    }
}
