package org.gregochr.home.sonos.command;

import java.util.Collection;
import java.util.Comparator;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.QueuedCommand;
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

    private final SonosTransport transport;
    private final AtomicLong sequence = new AtomicLong();
    private final Map<PlayerId, Long> last = new ConcurrentHashMap<>();
    private final Map<PlayerId, Long> lastPlay = new ConcurrentHashMap<>();

    private final Map<PlayerId, Wish> wishes = new ConcurrentHashMap<>();

    /** An accepted command that wished for music. */
    private record Wish(long sequence, CommandId id) {
    }

    /**
     * Creates the counts.
     *
     * @param transport the speakers, for the cached topology
     */
    public CommandCounts(SonosTransport transport) {
        this.transport = transport;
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
