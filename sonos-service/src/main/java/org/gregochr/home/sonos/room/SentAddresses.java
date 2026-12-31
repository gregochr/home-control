package org.gregochr.home.sonos.room;

import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/**
 * What this run has sent each address as, on any player, and whether one was found loaded at a player's first word
 * (ADR-0045). It is only ever added to, so no order of events, plays and moves between coordinators changes what it
 * answers. Only media keys are held, never an address. Every call is made under the assembler's lock.
 */
final class SentAddresses {

    /** How many addresses are kept: beyond it the oldest that no player is loaded with is forgotten. */
    static final int CAP = 1_000;

    /** Two that differ say all there is to say of an address, so no more are kept. */
    private static final int DIFFERING = 2;

    /** What one address has been sent as; a null title or alias is a send with none. */
    private static final class Address {

        private final Set<String> titles = new HashSet<>();
        private final Set<String> aliases = new HashSet<>();
        private boolean found;
    }

    private final Map<String, Address> addresses = new LinkedHashMap<>();
    private final Supplier<Set<String>> loaded;

    /** {@code loaded} gives the keys of what players are loaded with, which are not forgotten. */
    SentAddresses(Supplier<Set<String>> loaded) {
        this.loaded = loaded;
    }

    /**
     * An address is about to be sent, with a stream's title, a favourite's alias, or neither. One with no key, as a
     * blank address has none, is nothing to record.
     */
    void sent(String key, String title, String alias) {
        if (key == null) {
            return;
        }
        Address address = address(key);
        add(address.titles, title);
        add(address.aliases, alias);
    }

    /** A player's first word was that it is loaded with this. */
    void found(String key) {
        address(key).found = true;
    }

    boolean wasFound(String key) {
        Address address = addresses.get(key);
        return address != null && address.found;
    }

    /** Whether it has ever been sent with a title. */
    boolean titled(String key) {
        Address address = addresses.get(key);
        return address != null && address.titles.stream().anyMatch(Objects::nonNull);
    }

    /** Whether it has only ever been sent with this title, null for none. */
    boolean onlyTitled(String key, String title) {
        Address address = addresses.get(key);
        return address != null && address.titles.size() == 1 && address.titles.contains(title);
    }

    /** Whether it has only ever been sent as this favourite. */
    boolean onlyAlias(String key, String alias) {
        Address address = addresses.get(key);
        return address != null && address.aliases.size() == 1 && address.aliases.contains(alias);
    }

    private static void add(Set<String> values, String value) {
        if (values.size() < DIFFERING) {
            values.add(value);
        }
    }

    private Address address(String key) {
        Address known = addresses.get(key);
        if (known != null) {
            return known;
        }
        if (addresses.size() >= CAP) {
            forgetOne();
        }
        Address added = new Address();
        addresses.put(key, added);
        return added;
    }

    private void forgetOne() {
        Set<String> held = loaded.get();
        Iterator<String> oldest = addresses.keySet().iterator();
        while (oldest.hasNext()) {
            if (!held.contains(oldest.next())) {
                oldest.remove();
                return;
            }
        }
    }
}
