package org.gregochr.home.sonos.state.model;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.sonos.room.RoomState;
import org.gregochr.home.sonos.room.SonosKinds;

/** At the settled end every member a room stands by is what the speaker really has. */
final class Reality {

    private Reality() {
    }

    static void compare(Run run) {
        for (World.Speaker speaker : run.world.speakers) {
            Object published = run.service.reports.latest().get(SonosKinds.room(ResourceKey.of(
                World.roomKey(speaker.number))));
            if (published instanceof RoomState state) {
                compare(run, speaker, state);
                title(run, speaker, state);
            }
        }
    }

    private static void compare(Run run, World.Speaker speaker, RoomState state) {
        Map<String, Object> said = said(state);
        List<String> unknown = state.unknown() == null ? List.of() : state.unknown().names();
        real(run.world, speaker).forEach((member, value) -> {
            if (!unknown.contains(member) && !Objects.equals(value, said.get(member))) {
                run.fail("WRONG-AS-KNOWN " + member, World.roomKey(speaker.number) + "." + member + " is "
                    + said.get(member) + " and the speaker has " + value);
            }
        });
    }

    /**
     * A title said as known, none included, is the true one of what the coordinator is loaded with, or one of the
     * exceptions ADR-0045 names, which are counted.
     */
    private static void title(Run run, World.Speaker speaker, RoomState state) {
        World.Speaker leader = run.world.speaker(speaker.leader);
        boolean stream = leader.media == World.Media.HTTP_STREAM || leader.media == World.Media.RADIO_FAV;
        if (!stream || state.unknown() != null && state.unknown().names().contains("streamTitle")) {
            return;
        }
        if (Objects.equals(leader.loadedTitle, state.streamTitle())) {
            run.ambiguous.merge("truth: title said and true" + (leader.loadedTitle == null ? ", none" : ""),
                1L, Long::sum);
            return;
        }
        // "one loaded by an earlier run, on a player whose first word comes after this run has sent it elsewhere"
        if (state.streamTitle() == null && leader.loadedRun < run.world.serviceRun
                && run.oracle.media.sentAndNotFound(run.world.uri(leader))) {
            run.ambiguous.merge("truth: ADR exception, an earlier run's, sent before its first word", 1L, Long::sum);
            return;
        }
        // "a title is stood by only for the coordinator's own play of an address sent under that one title": one that
        // somebody else starts there again later is not told apart from it
        if (leader.loadedTitle == null
                && run.oracle.media.ownPlay(leader.number, run.world.uri(leader), state.streamTitle())) {
            run.ambiguous.merge("truth: ADR exception, the coordinator's own play's address started again by another",
                1L, Long::sum);
            return;
        }
        run.fail("WRONG-AS-KNOWN streamTitle", World.roomKey(speaker.number) + ".streamTitle is said "
            + state.streamTitle() + " and what is loaded is " + leader.loadedTitle);
    }

    private static Map<String, Object> real(World world, World.Speaker speaker) {
        World.Speaker leader = world.speaker(speaker.leader);
        Map<String, Object> real = new LinkedHashMap<>();
        real.put("coordinator", World.roomKey(leader.number));
        real.put("members", world.speakers.stream().filter(x -> x.leader == leader.number)
            .map(x -> World.roomKey(x.number)).collect(java.util.stream.Collectors.toSet()));
        real.put("volume", speaker.volume);
        real.put("muted", speaker.muted);
        real.put("fixedVolume", false);
        real.put("playback", leader.playing ? "PLAYING" : "PAUSED");
        real.put("source", source(leader.media));
        real.put("favourite", favourite(world, leader.media));
        return real;
    }

    private static String source(World.Media media) {
        return switch (media) {
            case RADIO_FAV -> "radio";
            case HTTP_STREAM -> "stream";
            case QUEUE_FAV, QUEUE_OWN -> "queue";
            case EMPTY -> "none";
        };
    }

    private static String favourite(World world, World.Media media) {
        return switch (media) {
            case RADIO_FAV -> "radio_one";
            case QUEUE_FAV -> world.secondFavourite ? "playlist_two" : null;
            default -> null;
        };
    }

    private static Map<String, Object> said(RoomState state) {
        Map<String, Object> said = new LinkedHashMap<>();
        said.put("coordinator", state.coordinator());
        said.put("members", state.members() == null ? null : java.util.Set.copyOf(state.members()));
        said.put("volume", state.volume());
        said.put("muted", state.muted());
        said.put("fixedVolume", state.fixedVolume());
        said.put("playback", state.playback());
        said.put("source", state.source());
        said.put("favourite", state.favourite());
        return said;
    }
}
