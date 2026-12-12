package org.gregochr.home.admin.testing;

import org.gregochr.home.admin.read.Catalogue;
import org.gregochr.home.admin.read.CatalogueReader;
import org.gregochr.home.admin.read.DevicesReads;
import org.gregochr.home.admin.read.Health;
import org.gregochr.home.admin.read.HueState;
import org.gregochr.home.admin.read.Read;
import org.gregochr.home.admin.read.SonosState;
import org.gregochr.home.admin.read.StateReader;

/** Builds what a page reads, from the placeholder bodies or from the test's own, through the real readers. */
public final class Reads {

    private Reads() {
    }

    /**
     * Everything read and well, with the deck up.
     *
     * @return the reads
     */
    public static DevicesReads allWell() {
        return of(Bodies.SONOS_STATE, Bodies.SONOS_CATALOGUE, Bodies.HUE_STATE, Bodies.HUE_CATALOGUE);
    }

    /**
     * Reads from the given bodies, with the deck up.
     *
     * @param sonosState sonos-service's state
     * @param sonosCatalogue sonos-service's catalogue
     * @param hueState hue-service's state
     * @param hueCatalogue hue-service's catalogue
     * @return the reads
     */
    public static DevicesReads of(String sonosState, String sonosCatalogue, String hueState, String hueCatalogue) {
        return new DevicesReads(sonosState(sonosState), catalogue(sonosCatalogue, true), hueState(hueState),
            catalogue(hueCatalogue, false), true, new Read.Got<>(new Health("UP")));
    }

    /**
     * Reads a Sonos state body.
     *
     * @param body the body
     * @return the read
     */
    public static Read<SonosState> sonosState(String body) {
        return StateReader.sonos(Bodies.tree(body));
    }

    /**
     * Reads a Hue state body.
     *
     * @param body the body
     * @return the read
     */
    public static Read<HueState> hueState(String body) {
        return StateReader.hue(Bodies.tree(body));
    }

    /**
     * Reads a catalogue body.
     *
     * @param body the body
     * @param sonos whether it is sonos-service's
     * @return the read
     */
    public static Read<Catalogue> catalogue(String body, boolean sonos) {
        return sonos ? CatalogueReader.sonos(Bodies.tree(body)) : CatalogueReader.hue(Bodies.tree(body));
    }

    /**
     * Gives a read that failed.
     *
     * @param why the reason
     * @param <T> the type
     * @return the read
     */
    public static <T> Read<T> missing(String why) {
        return new Read.Missing<>(why);
    }
}
