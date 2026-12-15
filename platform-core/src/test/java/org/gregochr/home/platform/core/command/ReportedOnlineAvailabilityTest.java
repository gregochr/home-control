package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.ResourceKind;
import org.gregochr.home.platform.core.state.GoneState;
import org.gregochr.home.platform.core.state.ReportsOnline;
import org.gregochr.home.platform.core.state.ResourceState;
import org.junit.jupiter.api.Test;

class ReportedOnlineAvailabilityTest {

    private static final ResourceId ID = new ResourceId(ResourceKey.of("svc"), ResourceKind.of("things"),
        ResourceKey.of("one"));

    private record Reported(boolean online) implements ReportsOnline {
    }

    private final ReportedOnlineAvailability availability = new ReportedOnlineAvailability();

    private boolean offline(Object reported) {
        return availability.offline(ID, new ResourceState(reported, null, null, null));
    }

    @Test
    void aResourceIsOnlineOnlyWhenItsReportedStateSaysOnline() {
        assertThat(offline(new Reported(true))).isFalse();
        assertThat(offline(new Reported(false))).isTrue();
    }

    @Test
    void aResourceThatHasGoneNotReportedOrReportsNoOnlineIsOffline() {
        assertThat(offline(GoneState.of("id"))).isTrue();
        assertThat(availability.offline(ID, ResourceState.EMPTY)).isTrue();
        assertThat(offline("not a state")).isTrue();
    }
}
