package org.gregochr.home.sonos.testing;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Favourite;

/** What takes the result of a favourites read, for a test that only looks at the lists. */
public final class Readings {

    private Readings() {
    }

    public static Supplier<Consumer<CallResult<List<Favourite>>>> into(Consumer<List<Favourite>> lists) {
        return () -> result -> {
            if (result instanceof CallResult.Ok<List<Favourite>> ok) {
                lists.accept(ok.value());
            }
        };
    }
}
