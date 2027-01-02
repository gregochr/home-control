package org.gregochr.home.music.config;

import static org.gregochr.home.platform.web.openapi.FieldSpec.bool;
import static org.gregochr.home.platform.web.openapi.FieldSpec.integer;
import static org.gregochr.home.platform.web.openapi.FieldSpec.object;
import static org.gregochr.home.platform.web.openapi.FieldSpec.objects;
import static org.gregochr.home.platform.web.openapi.FieldSpec.string;
import static org.gregochr.home.platform.web.openapi.FieldSpec.unknownMembers;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.gregochr.home.music.library.ListStatus;
import org.gregochr.home.music.library.ProblemReason;
import org.gregochr.home.platform.core.media.MusicItem;
import org.gregochr.home.platform.web.openapi.ApiSummaries;
import org.gregochr.home.platform.web.openapi.ObjectSpec;
import org.gregochr.home.platform.web.openapi.StateSpec;

/** The summaries and the state of music-service, for the OpenAPI document. They say what {@code docs/API.md} says. */
final class MusicApiSchemas {

    private MusicApiSchemas() {
    }

    static ApiSummaries summaries() {
        return new ApiSummaries(Map.of(
            "GET /v1/catalogue", "The entries of the owner's list, and the providers with what each can search",
            "GET /v1/entries/{key}", "One entry's state",
            "GET /v1/search", "Searches Apple Music for albums or tracks, or answers a share link with its item; "
                + "needs X-Client-Id"), Map.of(),
            // The status resource's state first; a state that has gone matches the entry's.
            List.of(StateSpec.reportedOnly(library()), StateSpec.reportedOnly(entry())));
    }

    private static ObjectSpec entry() {
        ObjectSpec item = ObjectSpec.of("MusicItem",
            string("provider").required().oneOf(labels(MusicItem.Provider.values())).describe("The music service"),
            string("type").required().oneOf(labels(MusicItem.Type.values())),
            string("id").required().describe("The service's id"));
        return ObjectSpec.of("EntryState",
            string("id").required().describe("A hash of the key"),
            bool("online").required().describe("True for an entry of the list (a record, not a device); false only for "
                + "one that has gone"),
            string("name").describe("What the entry is called"),
            object("item", item).describe("What it plays, to be copied into a play"),
            bool("shuffle").nullable().describe("Whether to shuffle; null when the list does not say"),
            string("artist").nullable().describe("The artist of an album or track; null for none, and while named "
                + "in unknown"),
            string("art").nullable().describe("The picture; always null, as no art is served"),
            bool("gone").describe("Only when true: the entry has been taken out of the list"),
            unknownMembers())
            .describe("One entry's reported state; an entry that has gone is exactly id, online false and gone true");
    }

    private static ObjectSpec library() {
        ObjectSpec problem = ObjectSpec.of("ListProblem",
            integer("line").nullable().range(1, Integer.MAX_VALUE).describe("The line, null for the whole file"),
            string("key").nullable().describe("The entry's key, null where it is not one entry's or not valid"),
            string("reason").required().oneOf(Arrays.stream(ProblemReason.values()).map(ProblemReason::label)
                .toArray(String[]::new)));
        return ObjectSpec.of("LibraryState",
            string("id").required().describe("A hash of the resource's name"),
            bool("online").required().describe("Always true: the service has no device"),
            string("list").required().oneOf(Arrays.stream(ListStatus.values()).map(ListStatus::label)
                .toArray(String[]::new)).describe("How the list stands; an entry is removed only while it is ok"),
            objects("problems", problem).required().describe("What is wrong with the file, as a list"),
            integer("entries").required().range(0, 200).describe("How many entries are served"))
            .describe("The list's status");
    }

    private static String[] labels(MusicItem.Provider[] providers) {
        return Arrays.stream(providers).map(MusicItem.Provider::label).toArray(String[]::new);
    }

    private static String[] labels(MusicItem.Type[] types) {
        return Arrays.stream(types).map(MusicItem.Type::label).toArray(String[]::new);
    }
}
