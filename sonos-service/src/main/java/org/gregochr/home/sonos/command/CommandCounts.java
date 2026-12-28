package org.gregochr.home.sonos.command;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Comparator;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.QueuedCommand;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.SonosTransport;

/**
 * When each room was last given a transport, play, ramp or grouping command (docs/STEP-11.md 3.1): every accepted
 * command takes the next number. A reload takes a stamp of its group when it is decided on, and sends nothing if a
 * room of the group has been commanded since, or the group is not made of the same rooms. Reading takes no lock.
 *
 * <p>It also remembers, per room, the newest accepted command that wished for music (a play, a play-or-pause, a
 * favourite, a stream or an item), so that a pause which has waited can tell that it is the older wish.
 */
public final class CommandCounts implements CoordinatorHold.Noting {

    /** How long after the last command accepted for a room of its group a room is left where it is. */
    static final Duration SETTLE = Duration.ofSeconds(10);
    /** The newest commands of a room that are still asked about; older ones are long since run. */
    private static final int ASKED = 32;
    /** More than a room's queue can hold unrun. */
    private static final int TRANSPORTS = 64;

    private final SonosTransport transport;
    private final AtomicLong sequence = new AtomicLong();
    private final Map<PlayerId, Long> last = new ConcurrentHashMap<>();
    private final Map<PlayerId, Long> lastPlay = new ConcurrentHashMap<>();

    private final Map<PlayerId, Wish> wishes = new ConcurrentHashMap<>();
    private final Map<PlayerId, Press> presses = new ConcurrentHashMap<>();
    private final LongSupplier ticker;
    /** A pause that has been accepted, and when. */
    private record Pause(PlayerId player, Mark pressed) {
    }

    /** The pauses not yet seen to have run. */
    private final Map<CommandId, Pause> pauses = new ConcurrentHashMap<>();
    /** When silence, and when music, was last asked of each player. */
    private final Map<PlayerId, Mark> silenced = new ConcurrentHashMap<>();
    private final Map<PlayerId, Mark> sounded = new ConcurrentHashMap<>();
    /** The plays, pauses and stops accepted for each player, to be asked whether they have run. */
    private final Map<PlayerId, ConcurrentLinkedDeque<CommandId>> toRun = new ConcurrentHashMap<>();

    /** What was last asked of a room: until when it is left alone, and the commands that may not have run yet. */
    private record Press(Deadline until, List<CommandId> commands) {
    }

    /** An accepted command that wished for music. */
    private record Wish(long sequence, CommandId id) {
    }

    /**
     * Creates the counts.
     *
     * @param transport the speakers, for the cached topology
     * @param ticker the monotonic source
     */
    public CommandCounts(SonosTransport transport, LongSupplier ticker) {
        this.transport = transport;
        this.ticker = ticker;
    }

    /**
     * Creates the counts on the system's monotonic source.
     *
     * @param transport the speakers, for the cached topology
     */
    public CommandCounts(SonosTransport transport) {
        this(transport, Ticker.system());
    }

    /**
     * Notes that a command of any kind, volume and mute included, was accepted for the rooms. It only delays a move to
     * the relay: whether one already decided on is still sent is what {@link #unchanged} says.
     *
     * @param players the rooms it names
     * @param command the command, or null if nothing was queued
     */
    void pressed(Collection<PlayerId> players, CommandId command) {
        Deadline until = Deadline.after(ticker, SETTLE);
        players.forEach(player -> presses.compute(player, (room, before) -> {
            List<CommandId> commands = new ArrayList<>(before == null ? List.of() : before.commands());
            if (command != null) {
                commands.add(command);
            }
            return new Press(until, List.copyOf(commands.subList(Math.max(0, commands.size() - ASKED),
                commands.size())));
        }));
    }

    /** What accepting a command that may end a claim on its rooms does: it is counted, and is a press. */
    Consumer<QueuedCommand> counting(Collection<PlayerId> players) {
        return command -> {
            accepted(players);
            pressed(players, command.id());
        };
    }

    /** What accepting a volume or mute command does: it ends no claim, but is a press all the same. */
    Consumer<QueuedCommand> pressing(Collection<PlayerId> players) {
        return command -> pressed(players, command.id());
    }

    /**
     * Whether nothing has been asked of any of the rooms for {@link #SETTLE}, and nothing asked of them still waits or
     * runs.
     */
    boolean settled(Collection<PlayerId> players, Predicate<CommandId> unfinished) {
        return players.stream().map(presses::get).filter(Objects::nonNull)
            .allMatch(press -> press.until().hasPassed() && press.commands().stream().noneMatch(unfinished));
    }

    /** Numbers a command for the rooms it names. */
    void accepted(Collection<PlayerId> players) {
        long number = sequence.incrementAndGet();
        players.forEach(player -> last.merge(player, number, Math::max));
    }

    /** Numbers a favourite's play, which is remembered as the rooms' last. */
    void acceptedPlay(Collection<PlayerId> players) {
        long number = sequence.incrementAndGet();
        players.forEach(player -> {
            last.merge(player, number, Math::max);
            lastPlay.merge(player, number, Math::max);
        });
    }

    /** The next moment in the one order. */
    Mark mark() {
        return new Mark(sequence.incrementAndGet(), ticker.getAsLong());
    }

    /** A pause is about to go out to the coordinator: silence is asked of its whole group. */
    void silencing(PlayerId coordinator) {
        note(silenced, coordinator);
    }

    /** A play, a move on or something new to play is about to go out: music is asked of the whole group. */
    void sounding(PlayerId coordinator) {
        note(sounded, coordinator);
    }

    @Override
    public void accept(PlayerId coordinator) {
        silencing(coordinator);
    }

    @Override
    public void music(PlayerId coordinator) {
        sounding(coordinator);
    }

    private void note(Map<PlayerId, Mark> marks, PlayerId coordinator) {
        Mark now = mark();
        group(coordinator).forEach(player -> marks.merge(player, now,
            (held, offered) -> offered.seq() > held.seq() ? offered : held));
    }

    /** A pause was accepted for the player: it has to be seen to go out. */
    void pausing(PlayerId player, CommandId command) {
        pauses.put(command, new Pause(player, mark()));
    }

    /**
     * Ends the watch of each pause that has run. One that ended without going out (dropped, expired, failed before it
     * was sent) was asked for all the same: silence from now, for the pressed room's group as it now is, unless music
     * has been asked of the room since the press.
     */
    void settle(Predicate<CommandId> unfinished) {
        pauses.forEach((command, pause) -> {
            if (!unfinished.test(command) && pauses.remove(command, pause)
                    && silenced(pause.player()).map(Mark::seq).orElse(0L) < pause.pressed().seq()
                    && sounded(pause.player(), pause.pressed().seq()).isEmpty()) {
                silencing(pause.player());
            }
        });
    }

    /** The last time silence was asked of the player's group, if ever. */
    Optional<Mark> silenced(PlayerId player) {
        return Optional.ofNullable(silenced.get(player));
    }

    /** The last time music was asked of the player's group, after the mark numbered {@code after}. */
    Optional<Mark> sounded(PlayerId player, long after) {
        return Optional.ofNullable(sounded.get(player)).filter(asked -> asked.seq() > after);
    }


    /**
     * A play, pause or stop was accepted for the players. It is kept before it can be seen as finished, and every one
     * is kept: an older one may still be to run when a newer one has ended.
     */
    void asked(Collection<PlayerId> players, CommandId command) {
        players.forEach(player -> {
            ConcurrentLinkedDeque<CommandId> commands = toRun.computeIfAbsent(player,
                key -> new ConcurrentLinkedDeque<>());
            commands.add(command);
            if (commands.size() > TRANSPORTS) {
                commands.pollFirst();
            }
        });
    }

    /** Whether a play, pause or stop accepted for any player of the group has still to run. */
    boolean pending(PlayerId coordinator, Predicate<CommandId> unfinished) {
        return group(coordinator).stream().map(toRun::get).filter(Objects::nonNull)
            .anyMatch(commands -> commands.stream().anyMatch(unfinished));
    }

    /** The players of the player's group now, or none if it is in no known group. */
    Set<PlayerId> groupOf(PlayerId player) {
        return members(player).orElse(Set.of());
    }

    private Set<PlayerId> group(PlayerId player) {
        return members(player).orElse(Set.of(player));
    }

    /** Remembers an accepted command that wished for music in the rooms it names. */
    void wished(QueuedCommand command, Collection<PlayerId> players) {
        Wish wish = new Wish(command.sequence(), command.id());
        players.forEach(player -> wishes.merge(player, wish,
            (held, offered) -> offered.sequence() > held.sequence() ? offered : held));
    }

    /** The newest wish for music in any of the rooms that was accepted after the command of this sequence. */
    Optional<CommandId> wishAfter(Collection<PlayerId> players, long sequence) {
        return players.stream().map(wishes::get).filter(Objects::nonNull)
            .filter(wish -> wish.sequence() > sequence)
            .max(Comparator.comparingLong(Wish::sequence)).map(Wish::id);
    }

    /**
     * Stamps the group a player is in now.
     *
     * @param player any player of the group
     * @return true for as long as the group has the same players and none of them is commanded again; false at once
     *     if the player is in no known group
     */
    BooleanSupplier unchanged(PlayerId player) {
        return unchangedSince(player, sequence.get());
    }

    /**
     * As {@link #unchanged}, counting from the last favourite play accepted for a room of the group, so that a command
     * accepted while that play was still running is seen.
     */
    BooleanSupplier unchangedSincePlay(PlayerId player) {
        long played = members(player).orElse(Set.of()).stream().mapToLong(room -> lastPlay.getOrDefault(room, 0L))
            .max().orElse(0L);
        return unchangedSince(player, played == 0 ? sequence.get() : played);
    }

    private BooleanSupplier unchangedSince(PlayerId player, long since) {
        Optional<Set<PlayerId>> members = members(player);
        if (members.isEmpty()) {
            return () -> false;
        }
        return () -> members(player).equals(members)
            && members.get().stream().allMatch(room -> last.getOrDefault(room, 0L) <= since);
    }

    private Optional<Set<PlayerId>> members(PlayerId player) {
        return transport.topology().flatMap(topology -> topology.groupOf(player)).map(Group::members)
            .map(Set::copyOf);
    }
}
