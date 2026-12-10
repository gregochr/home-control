package org.gregochr.home.platform.core.command;

import org.gregochr.home.platform.core.state.ReportsOnline;

/** A reported state for tests: a lamp's lighting, which {@link MapProjection} reads as the {@code lighting} family. */
record Lamp(String lighting) implements ReportsOnline {

    @Override
    public boolean online() {
        return true;
    }
}
