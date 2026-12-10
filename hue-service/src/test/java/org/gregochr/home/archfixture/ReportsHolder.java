package org.gregochr.home.archfixture;

import org.gregochr.home.platform.core.command.DeviceReports;

/** A class that breaks the DeviceReports rule, for the tests that show the rule catches it. */
public final class ReportsHolder {

    /** The forbidden dependency. */
    public DeviceReports reports;
}
