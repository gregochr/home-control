package org.gregochr.home.hue.bridge;

import java.util.function.BooleanSupplier;

/**
 * How the bridge client reports its status (STEP-3, "Status seam"). Step 3b implements it. The calls come from
 * the event-stream thread, the scheduler's threads and whichever thread records a command's result, so an
 * implementation must be thread-safe and quick.
 */
public interface BridgeStatusListener {

    /**
     * The bridge went online or offline. Online means the event stream has caught up and no hard failure has
     * happened since.
     *
     * @param online the new state
     */
    void online(boolean online);

    /**
     * The first attempt to connect has ended, however it ended. Told once.
     */
    default void attempted() {
    }

    /**
     * A first attempt has shown whether the bridge's identity verifies: the handshake worked or failed. Told once,
     * after any {@link #tlsFailed} it gave rise to.
     */
    default void tlsAnswered() {
    }

    /**
     * The bridge has said whether it takes the app key. Told once, after any {@link #keyRejected} it gave rise to.
     */
    default void keyAnswered() {
    }

    /**
     * The bridge's TLS identity failed or recovered: the certificate did not verify, the pin did not match, or
     * the bridge's ID was not the configured one.
     *
     * @param failed the new state
     */
    void tlsFailed(boolean failed);

    /**
     * The bridge refused the app key (HTTP 401 or 403) on some call, or accepted it again. It is reported only when
     * it changes.
     *
     * @param rejected the new state
     */
    void keyRejected(boolean rejected);

    /**
     * The cache is no longer fed: the event stream that would have told of a change is gone or is being given up.
     * What the cache holds is the last heard, until {@link #caughtUp}.
     */
    default void streamLost() {
    }

    /**
     * A full read made on the present stream connection has filled the cache, and the stream feeds it. The view and
     * the fact that it is heard come in one call: told apart, a report made between them would say what was held
     * over the gap as heard.
     *
     * @param view what was read
     */
    default void caughtUp(CacheView view) {
        cacheChanged(view);
    }

    /**
     * Given once, before anything is told: how to ask whether a loss of the stream has been counted that this
     * listener has not been told of yet, so that nothing it reports meanwhile is stood by (ADR-0045).
     *
     * @param untold true from the moment a loss is counted until {@link #streamLost()} has returned; it takes no lock
     *     and never blocks
     */
    default void lossesCountedBy(BooleanSupplier untold) {
    }

    /**
     * The cache changed: a full read, a batch of events or a reconciliation.
     *
     * @param view the new view
     */
    void cacheChanged(CacheView view);
}
