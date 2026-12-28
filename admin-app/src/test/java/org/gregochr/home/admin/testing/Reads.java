package org.gregochr.home.admin.testing;

import java.util.List;

import org.gregochr.home.admin.read.Catalogue;
import org.gregochr.home.admin.read.CatalogueReader;
import org.gregochr.home.admin.read.CommandsQuery;
import org.gregochr.home.admin.read.CommandsReads;
import org.gregochr.home.admin.read.DevicesReads;
import org.gregochr.home.admin.read.Health;
import org.gregochr.home.admin.read.HueState;
import org.gregochr.home.admin.read.HueStatus;
import org.gregochr.home.admin.read.MusicData;
import org.gregochr.home.admin.read.MusicHealth;
import org.gregochr.home.admin.read.MusicPageReads;
import org.gregochr.home.admin.read.MusicQuery;
import org.gregochr.home.admin.read.MusicReader;
import org.gregochr.home.admin.read.MusicResult;
import org.gregochr.home.admin.read.MusicStatusReads;
import org.gregochr.home.admin.read.Outcome;
import org.gregochr.home.admin.read.OutcomeReader;
import org.gregochr.home.admin.read.Read;
import org.gregochr.home.admin.read.ServiceCommands;
import org.gregochr.home.admin.read.SonosState;
import org.gregochr.home.admin.read.SonosStatus;
import org.gregochr.home.admin.read.StateReader;
import org.gregochr.home.admin.read.StatusReader;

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
            catalogue(hueCatalogue, false), true, new Read.Got<>(new Health("UP")), MusicHealth.NONE);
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
     * Everything the Commands page reads, well, with the deck up and no detail asked for.
     *
     * @param query what the page was asked for
     * @return the reads
     */
    public static CommandsReads commandsAllWell(CommandsQuery query) {
        return commands(query, sonosCommands(Bodies.SONOS_COMMANDS, Bodies.SONOS_STATE_WITH_STATUS),
            hueCommands(Bodies.HUE_COMMANDS, Bodies.HUE_STATE_WITH_STATUS),
            missing(CommandsReads.NOT_READ));
    }

    /**
     * Assembles the Commands page's reads, with the deck up.
     *
     * @param query what the page was asked for
     * @param sonos sonos-service's parts
     * @param hue hue-service's parts
     * @param detail the detail read
     * @return the reads
     */
    public static CommandsReads commands(CommandsQuery query, ServiceCommands<SonosState, SonosStatus> sonos,
            ServiceCommands<HueState, HueStatus> hue, Read<Outcome> detail) {
        return new CommandsReads(query, sonos, hue, true, new Read.Got<>(new Health("UP")), detail,
            MusicStatusReads.NONE);
    }

    /**
     * Sonos's parts of the Commands page, read from bodies, with its health up.
     *
     * @param outcomes the body of {@code GET /v1/commands}
     * @param state the body of {@code GET /v1/state}
     * @return the parts
     */
    public static ServiceCommands<SonosState, SonosStatus> sonosCommands(String outcomes, String state) {
        return new ServiceCommands<>(outcomes(outcomes), StateReader.sonos(Bodies.tree(state)),
            StatusReader.sonos(Bodies.tree(state)), new Read.Got<>(new Health("UP")));
    }

    /**
     * Hue's parts of the Commands page, read from bodies, with its health up.
     *
     * @param outcomes the body of {@code GET /v1/commands}
     * @param state the body of {@code GET /v1/state}
     * @return the parts
     */
    public static ServiceCommands<HueState, HueStatus> hueCommands(String outcomes, String state) {
        return new ServiceCommands<>(outcomes(outcomes), StateReader.hue(Bodies.tree(state)),
            StatusReader.hue(Bodies.tree(state)), new Read.Got<>(new Health("UP")));
    }

    /**
     * Reads a listing body.
     *
     * @param body the body
     * @return the read
     */
    public static Read<List<Outcome>> outcomes(String body) {
        return OutcomeReader.list(Bodies.tree(body));
    }

    /**
     * Reads a single outcome body.
     *
     * @param body the body
     * @return the read
     */
    public static Read<Outcome> outcome(String body) {
        return OutcomeReader.one(Bodies.tree(body));
    }

    /**
     * Everything the Music page reads, well: a list of two entries that stands {@code ok}, searching possible, and no
     * search made.
     *
     * @param query what the box was asked for
     * @return the reads
     */
    public static MusicPageReads musicAllWell(MusicQuery query) {
        return music(query, Bodies.MUSIC_STATE, Bodies.MUSIC_CATALOGUE, missing(CommandsReads.NOT_READ));
    }

    /**
     * Assembles the Music page's reads from music-service's bodies, with everything else well.
     *
     * @param query what the box was asked for
     * @param state the body of {@code GET /v1/state}
     * @param catalogue the body of {@code GET /v1/catalogue}
     * @param search the search's read
     * @return the reads
     */
    public static MusicPageReads music(MusicQuery query, String state, String catalogue,
            Read<List<MusicResult>> search) {
        return new MusicPageReads(query, sonosState(Bodies.SONOS_STATE), hueState(Bodies.HUE_STATE), true,
            new Read.Got<>(new Health("UP")), new MusicHealth(true, new Read.Got<>(new Health("UP"))),
            new MusicData(MusicReader.library(Bodies.tree(state)), MusicReader.catalogue(Bodies.tree(catalogue)),
                search, new Read.Got<>(List.of())));
    }

    /**
     * Reads a search's body.
     *
     * @param body the body
     * @return the read
     */
    public static Read<List<MusicResult>> search(String body) {
        return MusicReader.search(Bodies.tree(body));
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
