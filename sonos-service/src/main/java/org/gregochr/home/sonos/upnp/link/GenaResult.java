package org.gregochr.home.sonos.upnp.link;

import org.gregochr.home.sonos.device.Reason;

/** What a SUBSCRIBE, a renewal or an UNSUBSCRIBE came to. */
sealed interface GenaResult {

    /** The kinds of result, so a state machine can switch on them without naming every record. */
    enum Kind {
        /** A SUBSCRIBE or renewal was accepted. */
        GRANTED,
        /** 401 or 403. */
        DISABLED,
        /** The connection could not be made. */
        UNREACHABLE,
        /** No answer within the limit. */
        TIMED_OUT,
        /** 412. */
        PRECONDITION_FAILED,
        /** Anything else, including an accepted UNSUBSCRIBE (which a SUBSCRIBE never gets). */
        OTHER
    }

    /**
     * Which kind of result this is.
     *
     * @return the kind
     */
    default Kind kind() {
        return switch (this) {
            case Granted _ -> Kind.GRANTED;
            case Disabled _ -> Kind.DISABLED;
            case Unreachable _ -> Kind.UNREACHABLE;
            case TimedOut _ -> Kind.TIMED_OUT;
            case PreconditionFailed _ -> Kind.PRECONDITION_FAILED;
            case Released _, Failed _ -> Kind.OTHER;
        };
    }

    /**
     * The speaker accepted a SUBSCRIBE or a renewal.
     *
     * @param sid the subscription id it returned
     * @param timeoutSeconds how long the lease runs, from 60 to 86400 (1800 if the speaker's answer was unusable)
     */
    record Granted(String sid, int timeoutSeconds) implements GenaResult {

        @Override
        public String toString() {
            return "Granted[timeoutSeconds=" + timeoutSeconds + "]";
        }
    }

    /** The speaker accepted an UNSUBSCRIBE. */
    record Released() implements GenaResult {
    }

    /** 412: the speaker does not know the SID (it rebooted, or a later SUBSCRIBE replaced it). */
    record PreconditionFailed() implements GenaResult {
    }

    /** 401 or 403: the API is off or needs a login. */
    record Disabled() implements GenaResult {
    }

    /**
     * The connection could not be made.
     *
     * @param reason why
     */
    record Unreachable(Reason reason) implements GenaResult {
    }

    /** The call ran its own full deadline, or the one it was given, without an answer. */
    record TimedOut() implements GenaResult {
    }

    /** Anything else: another status, a body over the cap, a reset, or an answer with no usable SID. */
    record Failed() implements GenaResult {
    }
}
