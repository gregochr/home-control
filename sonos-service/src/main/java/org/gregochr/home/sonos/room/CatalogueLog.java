package org.gregochr.home.sonos.room;

import java.util.HashSet;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** What the assembler says in the log about each catalogue it builds. Called under the assembler's lock. */
final class CatalogueLog {

    private static final Logger LOG = LoggerFactory.getLogger(RoomStates.class);

    private final Set<String> warned = new HashSet<>();

    /** The keys that changed since the catalogue published before, which is null for the first. */
    void renames(Catalogue published, Catalogue next) {
        if (published != null) {
            CatalogueDiff.renames(published, next).forEach(rename -> LOG.info(
                "key changed kind={} from={} to={}", rename.kind(), rename.from(), rename.to()));
        }
    }

    /** Warns once of each entry that has no usable key. */
    void unresolved(Catalogue next) {
        for (Catalogue.Unresolved entry : next.unresolved()) {
            if (warned.add(entry.label() + " " + entry.reason())) {
                LOG.warn("No usable key kind={} id={} reason={}", entry.kind(), entry.id(), entry.reason());
            }
        }
    }
}
