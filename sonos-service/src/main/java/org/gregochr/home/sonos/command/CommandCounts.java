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
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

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
public final class CommandCounts {

    /** How long after the last command accepted for a room of its group a room is left where it is. */
    static final Duration SETTLE = Duration.ofSeconds(10);
    /** The newest commands of a room that are still asked about; older ones are long since run. */
    private static final int ASKED = 32;

    private final SonosTransport transport;
    private final AtomicLong sequence = new AtomicLong();
    private final Map<PlayerId, Long> last = new ConcurrentHashMap<>();
    private final Map<PlayerId, Long> lastPlay = new ConcurrentHashMap<>();
    /** The number of the last command that said what each room is to play. */
    private final Map<PlayerId, Long> lastTold = new ConcurrentHashMap<>();
    /** The last command that said so, to be asked whether it has run. */
    private final Map<PlayerId, CommandId> toldBy = new ConcurrentHashMap<>();

    private final Map<PlayerId, Wish> wishes = new ConcurrentHashMap<>();
    private final Map<PlayerId, Press> presses = new ConcurrentHashMap<>();
    private final LongSupplier ticker;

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

    /**
     * Numbers a command that says what the rooms are to play: transport, a stream or an item. It is noted for the
     * rooms it names and for every player of the pressed room's group as it is now, so that a claim need ask only of
     * the player that holds it.
     */
    void told(PlayerId pressed, Collection<PlayerId> players) {
        long number = sequence.incrementAndGet();
        players.forEach(player -> last.merge(player, number, Math::max));
        noteTold(pressed, players, number);
    }

    /** Numbers a favourite's play, which is remembered as the rooms' last. */
    void acceptedPlay(PlayerId pressed, Collection<PlayerId> players) {
        long number = sequence.incrementAndGet();
        players.forEach(player -> {
            last.merge(player, number, Math::max);
            lastPlay.merge(player, number, Math::max);
        });
        noteTold(pressed, players, number);
    }

    private void noteTold(PlayerId pressed, Collection<PlayerId> players, long number) {
        toldOf(pressed, players).forEach(player -> lastTold.merge(player, number, Math::max));
    }

    private Stream<PlayerId> toldOf(PlayerId pressed, Collection<PlayerId> players) {
        return Stream.concat(players.stream(), members(pressed).orElse(Set.of()).stream());
    }

    /** Remembers which command last told the rooms what to play. */
    void toldBy(PlayerId pressed, Collection<PlayerId> players, CommandId command) {
        toldOf(pressed, players).forEach(player -> toldBy.put(player, command));
    }

    /**
     * As {@link #unchanged}, but no claim at all while a command that says what a room of the group is to play has not
     * run: what the speaker is seen to do is then from before it, and a claim made now would outlast it.
     */
    Claim unchanged(PlayerId player, Predicate<CommandId> unfinished) {
        boolean telling = members(player).orElse(Set.of()).stream().map(toldBy::get).filter(Objects::nonNull)
            .anyMatch(unfinished);
        return telling ? () -> false : unchanged(player);
    }

    /** What accepting a command that says what to play, besides ending claims, does: a ramp that ends in a pause. */
    Consumer<QueuedCommand> telling(PlayerId pressed, Collection<PlayerId> players) {
        return command -> {
            told(pressed, players);
            toldBy(pressed, players, command.id());
            pressed(players, command.id());
        };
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

    /** Whether no room of the player's group has been commanded since the service started. */
    boolean uncommanded(PlayerId player) {
        return unchangedSince(player, 0L).getAsBoolean();
    }

    /**
     * Stamps the group a player is in now.
     *
     * @param player any player of the group
     * @return true for as long as the group has the same players and none of them is commanded again; false at once
     *     if the player is in no known group
     */
    Claim unchanged(PlayerId player) {
        return unchangedSince(player, sequence.get());
    }

    /**
     * As {@link #unchanged}, counting from the last favourite play accepted for a room of the group, so that a command
     * accepted while that play was still running is seen.
     */
    Claim unchangedSincePlay(PlayerId player) {
        long played = members(player).orElse(Set.of()).stream().mapToLong(room -> lastPlay.getOrDefault(room, 0L))
            .max().orElse(0L);
        return unchangedSince(player, played == 0 ? sequence.get() : played);
    }

    private Claim unchangedSince(PlayerId player, long since) {
        return members(player)
            .<Claim>map(group -> new Stamp(player, group, since, since))
            .orElse(() -> false);
    }

    /**
     * The group of {@code player} as it was: {@code members} commanded no later than {@code since}, and the player
     * itself told nothing to play after {@code toldSince}.
     */
    private final class Stamp implements Claim {

        private final PlayerId player;
        private final Set<PlayerId> members;
        private final long since;
        private final long toldSince;

        private Stamp(PlayerId player, Set<PlayerId> members, long since, long toldSince) {
            this.player = player;
            this.members = members;
            this.since = since;
            this.toldSince = toldSince;
        }

        @Override
        public boolean getAsBoolean() {
            return members(player).filter(members::equals).isPresent()
                && members.stream().allMatch(room -> last.getOrDefault(room, 0L) <= since)
                && unsaid();
        }

        @Override
        public boolean unsaid() {
            return lastTold.getOrDefault(player, 0L) <= toldSince;
        }

        @Override
        public Set<PlayerId> group() {
            return members;
        }

        @Override
        public Claim heldBy(PlayerId holder) {
            long now = sequence.get();
            return members(holder).<Claim>map(group -> new Stamp(holder, group, now, toldSince)).orElse(() -> false);
        }
    }

    private Optional<Set<PlayerId>> members(PlayerId player) {
        return transport.topology().flatMap(topology -> topology.groupOf(player)).map(Group::members)
            .map(Set::copyOf);
    }
}
