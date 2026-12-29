package org.gregochr.home.sonos.model;

import org.gregochr.home.sonos.device.TransportState;

/** A load that is timed out here and still taken by the speaker, later. */
final class LateLoads {

    private final Household household;
    private final World world;
    /** How late each room's next address is to arrive, or 0. */
    private final long[] after;

    LateLoads(Household household) {
        this.household = household;
        this.world = household.world;
        this.after = new long[world.speakers.size()];
    }

    /** The room's next address is timed out here and taken by the speaker so much later. */
    void next(int number, long millis) {
        after[number - 1] = millis;
    }

    /** Whether the address going to the speaker now is one of those; if so it is on its way. */
    boolean takes(Speaker to, String uri) {
        long late = after[to.number - 1];
        if (late == 0 || !to.reachable || to.vanished) {
            return false;
        }
        after[to.number - 1] = 0;
        to.replacedByUs = true;
        to.replaced = to.uri;
        to.ourUri = uri;
        world.log("set " + Household.kind(uri) + " to " + to.number + " times out, and will land");
        world.in(late, () -> lands(to, uri));
        return true;
    }

    /** The address arrives: the speaker takes it and stands stopped, with no Play. */
    private void lands(Speaker speaker, String uri) {
        if (speaker.vanished || !speaker.reachable) {
            return;
        }
        world.log("the timed-out load lands on " + speaker.number + ": " + Household.kind(uri));
        world.reach("late landing" + (speaker.ourUri.equals(uri) ? "" : " of an older load"));
        boolean moving = speaker.moving();
        household.stop(speaker, TransportState.STOPPED);
        world.truth.alive(household.groups.of(speaker.number), world.now());
        world.truth.either(household.groups.of(speaker.number), "late-landing");
        speaker.uri = uri;
        speaker.track = Household.trackOf(uri);
        speaker.setAt = world.now();
        speaker.playAnsweredAt = Long.MIN_VALUE;
        speaker.replacedByUs = false;
        if (moving) {
            household.report(speaker);
        }
        household.report(speaker);
    }
}
