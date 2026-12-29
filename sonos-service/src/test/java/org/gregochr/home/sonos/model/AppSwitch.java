package org.gregochr.home.sonos.model;

import org.gregochr.home.sonos.testing.FakeIds;

import java.util.List;

import org.gregochr.home.sonos.device.SourceKind;
import org.gregochr.home.sonos.device.TransportState;

/**
 * A person chooses another source for a room in the Sonos app: another station, an album in the queue, line-in, the
 * TV, or our own station at its direct address. Whether the speaker then plays at once is assumed, and drawn both ways,
 * as is its report arriving on time, late or never.
 */
final class AppSwitch {

    private static final String QUEUE = "x-rincon-queue:" + FakeIds.PLAYER_1 + "#0";
    private static final String LINE_IN = "x-rincon-stream:" + FakeIds.PLAYER_1;
    private static final String TV = "x-sonos-htastream:" + FakeIds.PLAYER_1 + ":spdif";

    private final Household household;
    private final World world;

    AppSwitch(Household household) {
        this.household = household;
        this.world = household.world;
    }

    static SourceKind sourceOf(String uri) {
        return switch (uri) {
            case QUEUE -> SourceKind.QUEUE;
            case LINE_IN -> SourceKind.LINEIN;
            case TV -> SourceKind.TV;
            default -> SourceKind.RADIO;
        };
    }

    void to(int number, int value) {
        Speaker speaker = household.groups.head(number);
        if (speaker.vanished) {
            return;
        }
        String chosen = chosen(speaker, value % 5);
        int generation = ++speaker.generation;
        speaker.disconnect();
        speaker.uri = chosen;
        speaker.track = Household.trackOf(chosen);
        speaker.usStartedAt = Long.MIN_VALUE;
        speaker.loading = false;
        speaker.hollow = false;
        speaker.leftOver = false;
        speaker.switchedAt = world.now();
        speaker.switchedAway = true;
        boolean plays = world.draws("app switch", speaker.number).nextInt(5) != 0;
        speaker.state = plays ? TransportState.TRANSITIONING : TransportState.STOPPED;
        world.log("speaker " + speaker.number + " is switched in the app to " + Household.kind(chosen)
            + (plays ? "" : " and left stopped"));
        List<Integer> group = household.groups.of(speaker.number);
        world.truth.switched(group, plays, world.now());
        if (!plays && chosen.equals(speaker.ourUri)) {
            // The address we loaded, chosen again and left: unseen, it is our own load still.
            world.truth.either(group, "our-own-station-chosen-and-left");
        }
        report(speaker);
        if (plays) {
            world.in(300, () -> {
                if (speaker.generation == generation && !speaker.vanished) {
                    speaker.state = TransportState.PLAYING;
                    speaker.sounding = -1;
                    report(speaker);
                }
            });
        }
    }

    private static String chosen(Speaker speaker, int which) {
        return switch (which) {
            case 0 -> speaker.uri.equals(Household.OTHER_URI) ? Household.FAVOURITE_URI : Household.OTHER_URI;
            case 1 -> QUEUE;
            case 2 -> LINE_IN;
            case 3 -> TV;
            default -> speaker.ourStation.isEmpty() ? Household.FAVOURITE_URI : speaker.ourStation;
        };
    }

    private void report(Speaker speaker) {
        int roll = world.draws("app switch", speaker.number).nextInt(8);
        if (roll == 0) {
            return;
        }
        if (roll == 1) {
            speaker.lastDelivery = Math.max(speaker.lastDelivery,
                world.now() + (5_000 + world.draws("app switch", speaker.number).nextInt(25_000)) * 1_000_000L);
        }
        household.report(speaker);
    }
}
