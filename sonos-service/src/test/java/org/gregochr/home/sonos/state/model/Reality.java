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
            // every speaker is present, listed and answering by now: each has a room, online and not refusing
            if (published instanceof RoomState state) {
                compare(run, speaker, state);
                title(run, speaker, state);
                if ((!state.online() || state.apiDisabled()) && run.oracle.topologyDropped
                        && run.service.seams.tracksNobodyOfItsGrouping()) {
                    // BACKLOG "A speaker named back by a dropped grouping", its second order: no player of the grouping
                    // held is tracked, so none is asked for another. It ends with a grouping told
                    run.ambiguous.merge("BACKLOG the whole household swapped in a dropped change", 1L, Long::sum);
                } else if (!state.online() || state.apiDisabled()) {
                    run.fail("LEFT-OFFLINE", World.roomKey(speaker.number) + " answers, and is left online="
                        + state.online() + " apiDisabled=" + state.apiDisabled() + " " + state);
                }
            } else if (!run.oracle.topologyDropped || run.service.seams.tracks(Wiring.id(speaker.number))) {
                // else BACKLOG "A speaker named back by a dropped grouping": health was never told of it
                run.fail("LEFT-GONE", World.roomKey(speaker.number) + " answers, and is left " + published);
            }
        }
    }

    /**
     * The same at a quiet point, for what cannot be excused: a member the table calls known, whose player is answering
     * and whose every NOTIFY of that source has been delivered, is what the speaker has. The settled end heals
     * everything and tells it again first, which would hide a value left stale until then.
     */
    static void atAQuietPoint(Run run, int p, int c, RoomState state, Map<String, Verdict> expected) {
        World.Speaker speaker = run.world.speaker(p);
        Map<String, Object> said = said(state);
        List<String> unknown = state.unknown() == null ? List.of() : state.unknown().names();
        real(run.world, speaker).forEach((member, value) -> {
            Oracle.Key source = switch (member) {
                case "volume", "muted", "fixedVolume" -> new Oracle.Key(p, Oracle.Svc.RC);
                case "playback", "source" -> new Oracle.Key(c, Oracle.Svc.AV);
                default -> null;
            };
            if (source == null || source.svc() == Oracle.Svc.AV && speaker.leader != c
                    || expected.get(member) != Verdict.KNOWN || unknown.contains(member)
                    || !caughtUp(run, source)) {
                return;
            }
            run.ambiguous.merge("truth: compared at a quiet point", 1L, Long::sum);
            if (!Objects.equals(value, said.get(member))) {
                run.fail("STALE-AS-KNOWN " + member, World.roomKey(p) + "." + member + " is " + said.get(member)
                    + " and the speaker has " + value + ", with every NOTIFY of " + source + " delivered");
            }
        });
    }

    private static boolean caughtUp(Run run, Oracle.Key source) {
        World.Speaker speaker = run.world.speaker(source.player());
        Oracle.Sub sub = run.oracle.subs.get(source);
        return sub != null && !sub.passedOver && speaker.present && speaker.mode == World.Mode.OK
            && !run.oracle.eventsWaiting.test(source)
            // one still on its way is not delivered, though the count after the last SEQ there is has come round
            && speaker.subs.stream().anyMatch(s -> s.sid.equals(sub.sid) && s.seq == sub.nextSeq
                && run.world.wire.stream().noneMatch(notify -> notify.sub() == s));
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
        if (excepted(run, leader, state)) {
            return;
        }
        run.fail("WRONG-AS-KNOWN streamTitle", World.roomKey(speaker.number) + ".streamTitle is said "
            + state.streamTitle() + " and what is loaded is " + leader.loadedTitle);
    }

    /** Whether one of the ADR's exceptions covers the title said, which is then counted. */
    private static boolean excepted(Run run, World.Speaker leader, RoomState state) {
        // "one loaded by an earlier run, on a player whose first word comes after this run has sent it elsewhere"
        if (state.streamTitle() == null && leader.loadedRun < run.world.serviceRun
                && run.oracle.media.sentAndNotFound(run.world.uri(leader))
                && run.oracle.media.sentBeforeTheFirstWord(leader.number, run.world.uri(leader))) {
            run.ambiguous.merge("truth: ADR exception, an earlier run's, sent before its first word", 1L, Long::sum);
            return true;
        }
        // "a title is stood by only for the coordinator's own play of an address sent under that one title": one that
        // somebody else starts there again later is not told apart from it
        if (leader.loadedTitle == null
                && run.oracle.media.ownPlay(leader.number, run.world.uri(leader), state.streamTitle())) {
            run.ambiguous.merge("truth: ADR exception, the coordinator's own play's address started again by another",
                1L, Long::sum);
            return true;
        }
        return false;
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
