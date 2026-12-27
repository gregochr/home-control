package org.gregochr.home.music.library;

import java.util.List;

import org.gregochr.home.platform.core.state.ReportsOnline;

/**
 * The reported state of {@code library/home}, the service-status resource.
 *
 * @param id a hash of the resource's name
 * @param online always true: the service has no device
 * @param list how the list stands: {@code ok}, {@code stale} or {@code incomplete}
 * @param problems what is wrong with the file, empty when it is right
 * @param entries how many entries are served
 */
public record LibraryState(String id, boolean online, String list, List<ListProblem> problems, int entries)
        implements ReportsOnline {

    /** Copies the problems. */
    public LibraryState {
        problems = List.copyOf(problems);
    }
}
