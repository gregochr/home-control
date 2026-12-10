package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.testing.FakeIds;
import org.junit.jupiter.api.Test;

class SilenceLogTest {

    private static final LinkKey ONE = new LinkKey(FakeIds.player(1), EventService.AV_TRANSPORT);
    private static final LinkKey TWO = new LinkKey(FakeIds.player(1), EventService.RENDERING_CONTROL);

    private final SilenceLog log = new SilenceLog();

    @Test
    void aKeyIsRefusedOnceUntilItIsGrantedOrForgotten() {
        assertThat(log.refuse(ONE)).isTrue();
        assertThat(log.refuse(ONE)).isFalse();
        assertThat(log.refuse(TWO)).isTrue();
        assertThat(log.grant(ONE)).isTrue();
        assertThat(log.grant(ONE)).isFalse();
        log.forget(TWO);
        assertThat(log.grant(TWO)).isFalse();
        assertThat(log.refuse(ONE)).as("a new episode").isTrue();
    }

    @Test
    void clearingForgetsEveryKey() {
        log.refuse(ONE);
        log.refuse(TWO);
        log.clear();
        assertThat(log.grant(ONE)).isFalse();
        assertThat(log.grant(TWO)).isFalse();
    }
}
