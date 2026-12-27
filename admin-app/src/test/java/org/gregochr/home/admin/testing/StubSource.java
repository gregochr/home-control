package org.gregochr.home.admin.testing;

import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import org.gregochr.home.admin.client.ServiceSource;
import org.gregochr.home.admin.read.CommandsQuery;
import org.gregochr.home.admin.read.CommandsReads;
import org.gregochr.home.admin.read.DevicesReads;
import org.gregochr.home.admin.read.MusicPageReads;
import org.gregochr.home.admin.read.MusicQuery;

/** A source of page data the test sets, so a page test never touches a network. */
public final class StubSource implements ServiceSource {

    private final AtomicReference<DevicesReads> reads = new AtomicReference<>(Reads.allWell());
    private final AtomicReference<Function<CommandsQuery, CommandsReads>> commands = new AtomicReference<>(
        Reads::commandsAllWell);
    private final AtomicReference<CommandsQuery> lastQuery = new AtomicReference<>();
    private final AtomicReference<Function<MusicQuery, MusicPageReads>> music = new AtomicReference<>(
        Reads::musicAllWell);
    private final AtomicReference<MusicQuery> lastMusicQuery = new AtomicReference<>();

    /**
     * Sets what the next pages read.
     *
     * @param next the reads
     */
    public void set(DevicesReads next) {
        reads.set(next);
    }

    /**
     * Sets what the next Commands pages read, from the query each was asked for.
     *
     * @param next builds the reads of a query
     */
    public void setCommands(Function<CommandsQuery, CommandsReads> next) {
        commands.set(next);
    }

    /**
     * Gives the query the last Commands page was read for.
     *
     * @return the query, or null if none was
     */
    public CommandsQuery lastQuery() {
        return lastQuery.get();
    }

    /** Puts back the placeholder reads, all well. */
    public void reset() {
        reads.set(Reads.allWell());
        commands.set(Reads::commandsAllWell);
        lastQuery.set(null);
        music.set(Reads::musicAllWell);
        lastMusicQuery.set(null);
    }

    /**
     * Sets what the next Music pages read, from the query each was asked for.
     *
     * @param next builds the reads of a query
     */
    public void setMusic(Function<MusicQuery, MusicPageReads> next) {
        music.set(next);
    }

    /**
     * Gives the query the last Music page was read for.
     *
     * @return the query, or null if none was
     */
    public MusicQuery lastMusicQuery() {
        return lastMusicQuery.get();
    }

    @Override
    public MusicPageReads music(MusicQuery query) {
        lastMusicQuery.set(query);
        return music.get().apply(query);
    }

    @Override
    public DevicesReads devices() {
        return reads.get();
    }

    @Override
    public CommandsReads commands(CommandsQuery query) {
        lastQuery.set(query);
        return commands.get().apply(query);
    }
}
