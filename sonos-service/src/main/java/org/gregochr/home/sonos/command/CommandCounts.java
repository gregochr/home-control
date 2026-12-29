package org.gregochr.home.sonos.command;

import org.gregochr.home.sonos.device.Topology;
import java.net.InetAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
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
import java.util.function.Supplier;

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
public final class CommandCounts implements CoordinatorHold.Sending {

    /** How long after the last command accepted for a room of its group a room is left where it is. */
    static final Duration SETTLE = Duration.ofSeconds(10);
    /** The newest commands of a room that are still asked about; older ones are long since run. */
    private static final int ASKED = 32;
    /** More than a room's queue can hold unrun. */
    private static final int TRANSPORTS = 64;
    /** The most presses whose moment is kept for when they are sent. */
    private static final int PRESSED = 256;

    private final SonosTransport transport;
    private final AtomicLong sequence = new AtomicLong();
    private final Map<PlayerId, Long> last = new ConcurrentHashMap<>();
    private final Map<PlayerId, Long> lastPlay = new ConcurrentHashMap<>();

    private final Map<PlayerId, Wish> wishes = new ConcurrentHashMap<>();
    private final Map<PlayerId, Press> presses = new ConcurrentHashMap<>();
    private final LongSupplier ticker;
    /** The record of intents; a test holds it to ask what is true while a silence is being written. */
    final Intents intents = new Intents();
    /** The moment of each press still to be sent, the oldest forgotten first. */
    private final Map<CommandId, Mark> moments = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<CommandId, Mark> eldest) {
            return size() > PRESSED;
        }
    };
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

    /**
     * A transport command or a play has arrived for the rooms: written down before anything can refuse it, for the
     * group of each as it is now.
     *
     * @param players the rooms pressed, the one asked first
     * @param wants what it asks, read in one step with the writing
     * @return the moment of the press
     */
    Mark press(List<PlayerId> players, Supplier<Intents.Wants> wants) {
        Mark now = mark();
        intents.press(() -> {
            Set<PlayerId> all = new LinkedHashSet<>();
            players.forEach(player -> all.addAll(group(player)));
            return new Intents.Intent(wants.get(), now, false, leader(players.getFirst()), all);
        });
        return now;
    }

    /** The command of a press was queued: what it really sends will be written at the press's moment. */
    void queued(CommandId command, Mark pressed) {
        synchronized (moments) {
            moments.put(command, pressed);
        }
    }

    /** The moment each pause under way was written down at, until it is known to have run. */
    private final Map<CommandId, Mark> pausing = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<CommandId, Mark> eldest) {
            return size() > PRESSED;
        }
    };

    @Override
    public void note(Run run, PlayerId coordinator, boolean music) {
        Mark pressed = moment(run.command().id());
        intents.press(intent(coordinator, music ? Intents.Wants.MUSIC : Intents.Wants.SILENCE, pressed));
        intents.sent(group(coordinator), pressed, mark());
        if (!music) {
            synchronized (moments) {
                pausing.put(run.command().id(), pressed);
            }
        }
    }

    @Override
    public void reached(Run run, PlayerId coordinator) {
        Mark pressed;
        synchronized (moments) {
            pressed = pausing.remove(run.command().id());
        }
        if (pressed != null) {
            intents.reached(group(coordinator), pressed);
        }
    }

    /** Whether the last intent for the player is a silence that reached it. */
    boolean ended(PlayerId player) {
        return intents.ended(player);
    }

    private Intents.Intent intent(PlayerId player, Intents.Wants wants, Mark at) {
        return new Intents.Intent(wants, at, false, leader(player), group(player));
    }

    private Mark moment(CommandId command) {
        synchronized (moments) {
            Mark pressed = moments.get(command);
            return pressed != null ? pressed : mark();
        }
    }

    private PlayerId leader(PlayerId player) {
        return transport.topology().flatMap(topology -> topology.groupOf(player)).map(Group::coordinator)
            .orElse(player);
    }

    /** The addresses of every known speaker. */
    Set<InetAddress> speakers() {
        return transport.topology().map(Topology::speakers).orElse(Set.of());
    }

    /** Whether the player leads its group, or no group is known. */
    boolean leads(PlayerId player) {
        return leader(player).equals(player);
    }

    /** A stop seen in the app, at the coordinator. */
    void appStopped(PlayerId coordinator, Mark at) {
        intents.appStop(group(coordinator), coordinator, at);
    }

    /** Whether the player is in none of the groups last read: it has vanished. */
    boolean absent(PlayerId player) {
        return transport.topology().filter(topology -> topology.groupOf(player).isEmpty()).isPresent();
    }

    /** Whether the music last asked of the player has been seen playing. */
    boolean seen(PlayerId player) {
        return intents.of(player).filter(Intents.Held::seen).isPresent();
    }

    /** Whether the last intent for the player is a stop made in the app. */
    boolean stoppedInApp(PlayerId player) {
        return intents.of(player)
            .filter(held -> held.last().app() && held.last().wants() == Intents.Wants.SILENCE).isPresent();
    }

    /** The coordinator is reported playing. */
    void playing(PlayerId coordinator, Intents.Playing report) {
        intents.playing(group(coordinator), coordinator, report);
    }

    /** A room has joined a group: it takes the group's record. */
    void joined(PlayerId member, PlayerId coordinator) {
        intents.joined(member, coordinator);
    }

    /** The app's stop of the player's group is undone. */
    void undoStop(PlayerId player) {
        group(player).forEach(intents::undo);
    }

    /** What is wanted of the player. */
    Optional<Intents.Held> intent(PlayerId player) {
        return intents.of(player);
    }

    /** Whether music was last asked of the player, as the one leading, by a press here. */
    boolean musicAsked(PlayerId player) {
        return intent(player).map(Intents.Held::last)
            .filter(last -> last.wants() == Intents.Wants.MUSIC && !last.app() && player.equals(last.leader()))
            .isPresent();
    }

    /** Whether the last intent for the player is silence. */
    boolean silent(PlayerId player) {
        return intents.of(player).filter(held -> held.last().wants() == Intents.Wants.SILENCE).isPresent();
    }

    /** The last time music was asked of the player, if after the mark numbered {@code after}. */
    Optional<Mark> sounded(PlayerId player, long after) {
        return intents.of(player).map(Intents.Held::play).map(Intents.Intent::at)
            .filter(asked -> asked.seq() > after);
    }

    /** The number of the last silence asked of the player, or zero. */
    long quietedAt(PlayerId player) {
        return intents.of(player).map(Intents.Held::quiet).orElse(0L);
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

    /** A command that asks for something to play: written down as it arrives. */
    Mark pressMusic(List<PlayerId> players) {
        return press(players, () -> Intents.Wants.MUSIC);
    }

    /**
     * A transport command, written down as it arrives, before anything can refuse it. A play-or-pause goes by what was
     * shown.
     */
    Mark press(TransportSpec.Action action, PlayerId player, BooleanSupplier shownPlaying) {
        return press(List.of(player), () -> switch (action) {
            case PAUSE -> Intents.Wants.SILENCE;
            case PLAYPAUSE -> shownPlaying.getAsBoolean() ? Intents.Wants.SILENCE : Intents.Wants.MUSIC;
            case PLAY, NEXT, PREVIOUS -> Intents.Wants.MUSIC;
        });
    }
}
