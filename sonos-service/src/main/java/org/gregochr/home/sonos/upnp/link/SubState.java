package org.gregochr.home.sonos.upnp.link;

/**
 * The state of one subscription (STEP-4, "Subscriptions"). Every SID and token is secret-ish: no state prints them.
 */
sealed interface SubState {

    /** Nothing is held. */
    record Absent() implements SubState {
    }

    /**
     * A SUBSCRIBE is in flight.
     *
     * @param token the callback token it carries
     */
    record Subscribing(String token) implements SubState {

        @Override
        public String toString() {
            return "Subscribing";
        }
    }

    /**
     * The subscription is live.
     *
     * @param sid the speaker's subscription id
     * @param token the callback token
     * @param lease when the speaker's lease ends if it is not renewed
     */
    record Active(String sid, String token, Lease lease) implements SubState {

        @Override
        public String toString() {
            return "Active[lease=" + lease + "]";
        }
    }

    /**
     * A renewal is in flight, or waiting to be retried.
     *
     * @param sid the subscription id being renewed
     * @param token the callback token
     * @param lease when the lease ends if the renewal fails
     * @param retried whether the first attempt timed out and this is the one retry
     */
    record Renewing(String sid, String token, Lease lease, boolean retried) implements SubState {

        @Override
        public String toString() {
            return "Renewing[retried=" + retried + "]";
        }
    }
}
