package org.gregochr.home.admin.testing;

import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import org.gregochr.home.admin.client.ServiceSource;
import org.gregochr.home.admin.read.CommandsQuery;
import org.gregochr.home.admin.read.CommandsReads;
import org.gregochr.home.admin.read.DevicesReads;

/** A source of page data the test sets, so a page test never touches a network. */
public final class StubSource implements ServiceSource {

    private final AtomicReference<DevicesReads> reads = new AtomicReference<>(Reads.allWell());
    private final AtomicReference<Function<CommandsQuery, CommandsReads>> commands = new AtomicReference<>(
        Reads::commandsAllWell);
    private final AtomicReference<CommandsQuery> lastQuery = new AtomicReference<>();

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
