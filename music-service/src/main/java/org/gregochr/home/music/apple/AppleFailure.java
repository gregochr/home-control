package org.gregochr.home.music.apple;

/** Apple did not give a usable answer. The reason is a fixed label: an address or a body could name what was asked. */
final class AppleFailure extends Exception {

    private static final long serialVersionUID = 1L;

    AppleFailure(String reason) {
        super(reason);
    }
}
