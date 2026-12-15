package org.gregochr.home.sonos.art;

import java.util.Map;

import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.sonos.room.SonosProblems;

/** The problems an art request can end in. None names a reference, a path, an address or a player. */
final class ArtProblems {

    private ArtProblems() {
    }

    static Problem unknownRoom() {
        return SonosProblems.unknown("No such room");
    }

    static Problem unknownFavourite() {
        return SonosProblems.unknown("No such favourite");
    }

    static Problem notAcceptable() {
        return new Problem(ProblemType.NOT_ACCEPTABLE, "Not acceptable", "The art is a JPEG or a PNG", Map.of());
    }

    static Problem noArt() {
        return new Problem(ProblemType.NOT_FOUND, "Not found", "There is no art", Map.of("reason", "no-art"));
    }

    static Problem offline(String detail) {
        return SonosProblems.offline(detail);
    }

    static Problem busy() {
        return new Problem(ProblemType.BUSY, "Busy", "The service is already fetching as much art as it allows",
            Map.of());
    }

    static Problem deviceError() {
        return new Problem(ProblemType.DEVICE_ERROR, "Device error", "The art source could not give its art", Map.of());
    }

    static Problem deviceTimeout() {
        return new Problem(ProblemType.DEVICE_TIMEOUT, "Device timeout", "The art source did not give its art in time",
            Map.of());
    }
}
