package org.gregochr.home.sonos.art;

import org.gregochr.home.sonos.device.ArtResult;

/**
 * What one art fetch came to, in the terms the endpoints answer in; the cache shares it between the requests of one
 * flight and keeps the kinds that are worth keeping. It never holds a reference, a path or a player.
 */
sealed interface ArtAnswer {

    /** The only {@link NoArt}. */
    ArtAnswer NO_ART = new NoArt();

    /** The only {@link TimedOut}. */
    ArtAnswer TIMED_OUT = new TimedOut();

    /** The only {@link Busy}. */
    ArtAnswer BUSY = new Busy();

    /** The only {@link DeviceError}. */
    ArtAnswer DEVICE_ERROR = new DeviceError();

    /** The only {@link SourceGone}. */
    ArtAnswer SOURCE_GONE = new SourceGone();

    /**
     * An accepted image.
     *
     * @param image the image
     */
    record Image(ArtResult.Image image) implements ArtAnswer {
    }

    /** There is no art, or none that may be served. */
    record NoArt() implements ArtAnswer {
    }

    /** The fetch ran past its deadline. */
    record TimedOut() implements ArtAnswer {
    }

    /**
     * The speaker the art is on is known to be offline.
     *
     * @param detail what is offline, safe to show
     */
    record Offline(String detail) implements ArtAnswer {
    }

    /** The service is already fetching as much as it allows. */
    record Busy() implements ArtAnswer {
    }

    /** The speaker or outside host answered with an error, or could not be reached. */
    record DeviceError() implements ArtAnswer {
    }

    /** The speaker chosen to ask has left the household. It never leaves the service. */
    record SourceGone() implements ArtAnswer {
    }
}
