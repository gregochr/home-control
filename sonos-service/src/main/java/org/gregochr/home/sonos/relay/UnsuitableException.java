package org.gregochr.home.sonos.relay;

import java.io.IOException;

/**
 * An answer, or an address, that no retry can make usable: a coded body, a bad metadata interval, an address against
 * the rules, or a redirect from {@code https} to {@code http}. It carries no message, so it can hold nothing of the
 * address.
 */
public final class UnsuitableException extends IOException {

    private static final long serialVersionUID = 1L;
}
