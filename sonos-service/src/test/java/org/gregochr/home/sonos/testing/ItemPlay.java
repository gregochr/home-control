package org.gregochr.home.sonos.testing;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.ItemTarget;

/** One item's play, as {@link FakeSonos} was asked for it. */
public record ItemPlay(ItemTarget target, Deadline addDeadline, Deadline callDeadline) {
}
