package org.gregochr.home.deck.deck;

import java.util.Comparator;
import java.util.List;
import java.util.function.Function;

/**
 * The list behind {@code GET /v1/variables} (STEP-5 5b): every variable name the configuration produces, whether or
 * not a value is known, each with its push status, sorted by name. It never holds a value, so a response made from
 * it can be shown to anyone who can reach the adapter.
 */
public final class VariableList {

    private VariableList() {
    }

    /**
     * One variable and where its push stands.
     *
     * @param name the Companion custom variable's name
     * @param status {@code ok}, {@code pending}, {@code missing}, {@code parked} or {@code unpushed}
     */
    public record Entry(String name, String status) {
    }

    /**
     * Lists every variable of a layout with its status.
     *
     * @param layout the checked layout
     * @param status says each variable's push status by name
     * @return the entries, sorted by name
     */
    public static List<Entry> of(DeckLayout layout, Function<String, String> status) {
        return VariableNames.all(layout).stream().sorted(Comparator.naturalOrder())
            .map(name -> new Entry(name, status.apply(name))).toList();
    }
}
