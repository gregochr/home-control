package org.gregochr.home.platform.web.fixture;

import org.gregochr.home.platform.core.state.ReportsOnline;

/**
 * A lamp's reported state, for tests that report through the platform's device reports.
 *
 * @param online whether commands to the lamp can work
 * @param power {@code on} or {@code off}
 */
public record LampReport(boolean online, String power) implements ReportsOnline {
}
