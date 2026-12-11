package org.gregochr.home.sonos.art;

import org.gregochr.home.platform.core.problem.Problem;

/** Turns what the cache gave into what the endpoint answers. */
final class ArtOutcomes {

    private ArtOutcomes() {
    }

    /**
     * The outcome of an answer.
     *
     * @param answer what the cache or the fetch gave
     * @param id the art id the request was made for, which an image is tagged with
     * @param request what the client accepts
     * @return the outcome; an image of a type the client does not accept is 406
     */
    static ArtOutcome of(ArtAnswer answer, String id, ArtRequest request) {
        return switch (answer) {
            case ArtAnswer.Image kept -> request.accepts().admits(kept.image().type().mime())
                ? new ArtOutcome.Served(kept.image().type(), kept.image().bytes(), id)
                : failed(ArtProblems.notAcceptable());
            case ArtAnswer.NoArt _ -> failed(ArtProblems.noArt());
            case ArtAnswer.SourceGone _ -> failed(ArtProblems.offline("The speaker the art is on has gone"));
            case ArtAnswer.TimedOut _ -> failed(ArtProblems.deviceTimeout());
            case ArtAnswer.Offline offline -> failed(ArtProblems.offline(offline.detail()));
            case ArtAnswer.Busy _ -> failed(ArtProblems.busy());
            case ArtAnswer.DeviceError _ -> failed(ArtProblems.deviceError());
        };
    }

    /**
     * A failed outcome.
     *
     * @param problem what to answer
     * @return the outcome
     */
    static ArtOutcome failed(Problem problem) {
        return new ArtOutcome.Failed(problem);
    }
}
