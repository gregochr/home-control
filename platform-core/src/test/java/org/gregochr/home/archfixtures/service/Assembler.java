package org.gregochr.home.archfixtures.service;

import org.gregochr.home.platform.core.command.DeviceReports;

/** The one class of the service, outside {@code config}, that reports what the device layer learns. */
public final class Assembler {

    /** The dependency the assembler is allowed. */
    public DeviceReports reports;

    /** A nested class of the assembler: it is not the assembler, so it is not allowed the dependency. */
    public static final class Nested {

        /** The forbidden dependency. */
        public DeviceReports reports;
    }
}
