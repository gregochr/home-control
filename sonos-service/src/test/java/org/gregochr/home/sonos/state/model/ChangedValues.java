package org.gregochr.home.sonos.state.model;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.DeviceReports;
import org.gregochr.home.platform.core.state.ReportsOnline;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.room.HomeState;
import org.gregochr.home.sonos.room.RoomState;
import org.gregochr.home.sonos.testing.RecordingReports;

/**
 * Holds every report as it is made, whatever the health it shows: a value that differs from the last one reported, and
 * is said as known, must not come while a source it hangs on is lost and has not been read since. That is what a
 * history would record wrongly.
 */
final class ChangedValues implements DeviceReports {

    private final Run run;
    private final RecordingReports reports;
    private final Map<String, ReportsOnline> last = new HashMap<>();

    ChangedValues(Run run, RecordingReports reports) {
        this.run = run;
        this.reports = reports;
    }

    @Override
    public void register(ResourceId resource) {
        reports.register(resource);
    }

    @Override
    public void occurrence(ResourceId resource, Object data) {
        reports.occurrence(resource, data);
    }

    @Override
    public void report(ResourceId resource, ReportsOnline reported) {
        ReportsOnline before = last.put(resource.path(), reported);
        reports.report(resource, reported);
        if (before instanceof RoomState was && reported instanceof RoomState now) {
            room(resource.path().substring(resource.path().indexOf('/') + 1), was, now);
        } else if (before instanceof HomeState was && reported instanceof HomeState now) {
            home(was, now);
        }
    }

    private void room(String key, RoomState was, RoomState now) {
        int p = number(key);
        int c = now.coordinator() == null ? p : number(now.coordinator());
        if (p == 0 || c == 0) {
            return;
        }
        List<String> unknown = now.unknown() == null ? List.of() : now.unknown().names();
        List<String> wrong = new ArrayList<>();
        Held rendering = held(Oracle.Svc.RC, p, EventService.RENDERING_CONTROL);
        Held playing = held(Oracle.Svc.AV, c, EventService.AV_TRANSPORT);
        Held grouping = household(Oracle.Svc.ZGT, EventService.ZONE_GROUP_TOPOLOGY);
        Held list = household(Oracle.Svc.CD, EventService.CONTENT_DIRECTORY);
        differs(wrong, unknown, "volume", was.volume(), now.volume(), rendering);
        differs(wrong, unknown, "muted", was.muted(), now.muted(), rendering);
        differs(wrong, unknown, "fixedVolume", was.fixedVolume(), now.fixedVolume(), rendering);
        differs(wrong, unknown, "coordinator", was.coordinator(), now.coordinator(), grouping);
        differs(wrong, unknown, "members", was.members(), now.members(), grouping);
        differs(wrong, unknown, "playback", was.playback(), now.playback(), playing);
        differs(wrong, unknown, "source", was.source(), now.source(), playing);
        differs(wrong, unknown, "track", was.track(), now.track(), playing);
        differs(wrong, unknown, "item", was.item(), now.item(), playing);
        differs(wrong, unknown, "streamTitle", was.streamTitle(), now.streamTitle(), playing);
        differs(wrong, unknown, "art", was.art(), now.art(), playing);
        differs(wrong, unknown, "favourite", was.favourite(), now.favourite(), playing);
        if (now.favourite() != null) {
            // the list is what names it: nothing loaded needs none
            differs(wrong, unknown, "favourite", was.favourite(), now.favourite(), list);
        }
        said("rooms/" + key, wrong, was, now);
    }

    private void home(HomeState was, HomeState now) {
        List<String> unknown = now.unknown() == null ? List.of() : now.unknown().names();
        List<String> wrong = new ArrayList<>();
        Held grouping = household(Oracle.Svc.ZGT, EventService.ZONE_GROUP_TOPOLOGY);
        differs(wrong, unknown, "playersFound", was.playersFound(), now.playersFound(), grouping);
        differs(wrong, unknown, "unresolved", was.unresolved(), now.unresolved(), grouping);
        differs(wrong, unknown, "unresolved", was.unresolved(), now.unresolved(),
            household(Oracle.Svc.CD, EventService.CONTENT_DIRECTORY));
        said("household/home", wrong, was, now);
    }

    private static void differs(List<String> wrong, List<String> unknown, String member, Object was, Object now,
            Held held) {
        // lost in the world's terms with no read asked since, and the link has counted it: a loss the service has had
        // no word of yet (a topology it is still to be told) does not count against what it read before
        if (!Objects.equals(was, now) && !unknown.contains(member) && !held.source.readSince() && held.counted) {
            wrong.add(member + " (" + held.source.name + " lost: " + held.source.lossWhy + ")");
        }
    }

    private Held held(Oracle.Svc svc, int player, EventService service) {
        return new Held(run.oracle.source(svc, player),
            run.service.seams.counted(Wiring.id(player), service));
    }

    /** The household's two sources are the anchor's; with no anchor the link holds them of nobody. */
    private Held household(Oracle.Svc svc, EventService service) {
        boolean counted = run.service.seams.anchor()
            .map(anchor -> run.service.seams.counted(anchor, service)).orElse(true);
        return new Held(run.oracle.source(svc, 0), counted);
    }

    private record Held(Oracle.Source source, boolean counted) {
    }

    private void said(String resource, List<String> wrong, Object was, Object now) {
        if (!wrong.isEmpty()) {
            run.fail("CHANGED-WHILE-LOST " + wrong.getFirst().replaceAll(" \\(.*", ""),
                resource + " changed and stands by " + wrong + " was " + was + " now " + now);
        }
    }

    private static int number(String room) {
        for (int p = 1; p <= World.PLAYERS; p++) {
            if (World.roomKey(p).equals(room)) {
                return p;
            }
        }
        return 0;
    }
}
