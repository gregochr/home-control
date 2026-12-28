package org.gregochr.home.sonos.model;

import java.util.function.Supplier;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.HouseholdStatus;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.testing.FakeIds;

/** The calls that change nothing the model judges: they only take their time. */
abstract class QuietTransport implements SonosTransport {

    /** A call that takes its time and fails if the speaker is out of reach. */
    abstract <T> CallResult<T> call(PlayerId player, Step step, Supplier<CallResult<T>> work);

    @Override
    public CallResult<Integer> volume(PlayerId player, Deadline deadline) {
        return call(player, Step.GET_VOLUME, () -> new CallResult.Ok<>(20));
    }

    @Override
    public CallResult<Void> setVolume(PlayerId player, int volume, Deadline deadline) {
        return call(player, Step.SET_VOLUME, () -> new CallResult.Ok<>(null));
    }

    @Override
    public CallResult<Boolean> mute(PlayerId player, Deadline deadline) {
        return call(player, Step.GET_MUTE, () -> new CallResult.Ok<>(false));
    }

    @Override
    public CallResult<Void> setMute(PlayerId player, boolean muted, Deadline deadline) {
        return call(player, Step.SET_MUTE, () -> new CallResult.Ok<>(null));
    }

    @Override
    public CallResult<String> model(PlayerId player, Deadline deadline) {
        return call(player, Step.DEVICE_DESCRIPTION, () -> new CallResult.Ok<>("Model"));
    }

    @Override
    public void refresh(PlayerId player, EventService service) {
        // Nothing to refresh: the household tells of every change itself.
    }

    @Override
    public HouseholdStatus household() {
        return FakeIds.household();
    }
}
