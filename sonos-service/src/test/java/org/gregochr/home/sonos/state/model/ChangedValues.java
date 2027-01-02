package org.gregochr.home.sonos.state.model;

import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.DeviceReports;
import org.gregochr.home.platform.core.state.ReportsOnline;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.room.HomeState;
import org.gregochr.home.sonos.room.RoomState;
import org.gregochr.home.sonos.testing.RecordingReports;

/**
 * Every report as it is made: no member is stood by while its source is doubted, from the moment a loss of it is
 * counted until that is made up for and the listeners have taken the loss in (ADR-0045).
 */
final class ChangedValues implements DeviceReports {

    private final Run run;
    private final RecordingReports reports;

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
        // looked at first: whoever hears the report may lose a source, which says nothing of what it was made from
        if (reported instanceof RoomState now) {
            room(resource.path().substring(resource.path().indexOf('/') + 1), now);
        } else if (reported instanceof HomeState now) {
            home(now);
        }
        reports.report(resource, reported);
        run.judge.reported(resource.path(), (Record) reported);
        run.history.add(java.util.Map.entry(resource.path(), reported));
    }

    private void room(String key, RoomState now) {
        int p = number(key);
        int c = now.coordinator() == null ? p : number(now.coordinator());
        if (p == 0 || c == 0) {
            return;
        }
        List<String> unknown = now.unknown() == null ? List.of() : now.unknown().names();
        List<String> wrong = new ArrayList<>();
        Doubt rendering = own(p, EventService.RENDERING_CONTROL);
        Doubt playing = own(c, EventService.AV_TRANSPORT);
        Doubt grouping = household(EventService.ZONE_GROUP_TOPOLOGY);
        stoodBy(wrong, unknown, rendering, "volume", "muted", "fixedVolume");
        stoodBy(wrong, unknown, grouping, "coordinator", "members");
        stoodBy(wrong, unknown, playing, "playback", "source", "track", "item", "streamTitle", "art", "favourite");
        // the list is what names it: nothing loaded needs none
        // "no favourite" needs none where the report has nothing loaded, or a queue was filled from nothing. The
        // report's own source says the first: what arrived may not be applied yet
        boolean blank = "none".equals(now.source())
            || "queue".equals(now.source()) && ("".equals(run.oracle.originHeard.get(c))
                // the report may be made from the words before the ones that have just arrived
                || run.oracle.media.filledFromNothingJustNow(c) || run.oracle.media.unplacedFromNothing.contains(c));
        if (now.favourite() != null || !blank) {
            stoodBy(wrong, unknown, household(EventService.CONTENT_DIRECTORY), "favourite");
        }
        said("rooms/" + key, wrong, now);
    }

    private void home(HomeState now) {
        List<String> unknown = now.unknown() == null ? List.of() : now.unknown().names();
        List<String> wrong = new ArrayList<>();
        // "A search that has ended with no household to follow has found nothing, and knows it" (ADR-0045): that
        // playersFound is the search's, not the grouping's
        Doubt found = household(EventService.ZONE_GROUP_TOPOLOGY);
        if (!"none".equals(now.discovery())) {
            stoodBy(wrong, unknown, found, "playersFound");
        } else if (found.why() != null && !unknown.contains("playersFound")) {
            run.ambiguous.merge("search ended with no household: its playersFound is known", 1L, Long::sum);
        }
        stoodBy(wrong, unknown, household(EventService.ZONE_GROUP_TOPOLOGY), "unresolved");
        stoodBy(wrong, unknown, household(EventService.CONTENT_DIRECTORY), "unresolved");
        said("household/home", wrong, now);
    }

    private static void stoodBy(List<String> wrong, List<String> unknown, Doubt doubt, String... members) {
        if (doubt.why() != null) {
            for (String member : members) {
                if (!unknown.contains(member)) {
                    wrong.add(member + " (" + doubt.why() + ")");
                }
            }
        }
    }

    private Doubt own(int player, EventService service) {
        return doubt(service + " " + player, run.service.seams.counted(Wiring.id(player), service),
            run.service.seams.untold(Wiring.id(player), service));
    }

    /** The household's two sources are counted whoever is asked. */
    private Doubt household(EventService service) {
        return doubt(service.name(), run.service.seams.counted(Wiring.id(1), service),
            run.service.seams.untold(service));
    }

    private static Doubt doubt(String source, boolean counted, boolean untold) {
        return new Doubt(counted || untold
            ? source + (counted ? " counted lost" : " made up for, the loss not yet told") : null);
    }

    private record Doubt(String why) {
    }

    private void said(String resource, List<String> wrong, Object now) {
        if (!wrong.isEmpty()) {
            run.fail("STOOD-BY-LOST " + wrong.getFirst().replaceAll(" \\(.*", ""),
                resource + " stands by " + wrong + " in " + now);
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
