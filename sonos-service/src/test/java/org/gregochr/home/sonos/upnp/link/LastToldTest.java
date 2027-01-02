package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.SourceKind;
import org.gregochr.home.sonos.device.TrackState;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.FakeIds;
import org.junit.jupiter.api.Test;

class LastToldTest {

    private final LastTold told = new LastTold();

    private static PlayerReport report(TransportState transport, Integer volume) {
        return report(transport, volume, null);
    }

    private static PlayerReport report(TransportState transport, Integer volume, Boolean muted) {
        return new PlayerReport(transport, null, null, null, null, null, TrackState.ABSENT, volume, muted, null);
    }

    @Test
    void nothingIsKnownAboutAPlayerNeverTold() {
        assertThat(told.transport(FakeIds.player(1))).isNull();
        assertThat(told.volume(FakeIds.player(1))).isNull();
        assertThat(told.muted(FakeIds.player(1))).isNull();
    }

    @Test
    void aMutedReportIsRememberedAndAnUnmutedOneReplacesIt() {
        told.update(FakeIds.player(1), report(null, null, true));
        assertThat(told.muted(FakeIds.player(1))).isTrue();
        told.update(FakeIds.player(1), report(null, null, false));
        assertThat(told.muted(FakeIds.player(1))).isFalse();
    }

    @Test
    void aReportWithoutAMuteKeepsTheMuteAndItsOtherFields() {
        told.update(FakeIds.player(1), report(TransportState.PLAYING, 10, true));
        told.update(FakeIds.player(1), report(TransportState.PAUSED, 20));
        assertThat(told.muted(FakeIds.player(1))).isTrue();
        assertThat(told.transport(FakeIds.player(1))).isEqualTo(TransportState.PAUSED);
        assertThat(told.volume(FakeIds.player(1))).isEqualTo(20);
        told.update(FakeIds.player(1), report(null, null, false));
        assertThat(told.transport(FakeIds.player(1))).isEqualTo(TransportState.PAUSED);
        assertThat(told.volume(FakeIds.player(1))).isEqualTo(20);
    }

    @Test
    void aLaterReportOverridesOnlyWhatItCarries() {
        told.update(FakeIds.player(1), report(TransportState.PLAYING, 10));
        told.update(FakeIds.player(1), report(null, 20));
        assertThat(told.transport(FakeIds.player(1))).isEqualTo(TransportState.PLAYING);
        assertThat(told.volume(FakeIds.player(1))).isEqualTo(20);
        told.update(FakeIds.player(1), report(TransportState.PAUSED, null));
        assertThat(told.transport(FakeIds.player(1))).isEqualTo(TransportState.PAUSED);
        assertThat(told.volume(FakeIds.player(1))).isEqualTo(20);
    }

    @Test
    void aReportWithoutBothTheSourceAndTheAddressDoesNotReplaceWhatWasLoaded() {
        PlayerId member = FakeIds.player(2);
        String following = "x-rincon:" + FakeIds.player(1).uuid();
        told.update(member, loaded(SourceKind.MEMBER, following));
        assertThat(told.contradicts(member, member)).isTrue();

        told.update(member, loaded(null, ""));
        told.update(member, loaded(SourceKind.NONE, null));

        assertThat(told.contradicts(member, member)).isTrue();
    }

    private static PlayerReport loaded(SourceKind source, String uri) {
        return new PlayerReport(null, uri, source, null, null, null, TrackState.ABSENT, null, null, null);
    }
}
