package org.gregochr.home.music.library;

import java.util.List;

/**
 * What a reading of the file gave: the entries that are right, and what is wrong. The file as a whole is right only
 * with no problem.
 *
 * @param entries the entries that are right, in the order of the file
 * @param problems what is wrong, at most {@value #MAX_PROBLEMS}
 */
record ParsedList(List<Entry> entries, List<ListProblem> problems) {

    static final int MAX_PROBLEMS = 50;

    ParsedList {
        entries = List.copyOf(entries);
        problems = List.copyOf(problems.size() > MAX_PROBLEMS ? problems.subList(0, MAX_PROBLEMS) : problems);
    }

    static ParsedList failed(ListProblem problem) {
        return new ParsedList(List.of(), List.of(problem));
    }

    boolean right() {
        return problems.isEmpty();
    }
}
