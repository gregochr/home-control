package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.device.ArtRef;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.SoapAnswers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The art of what is loaded travels with a full AVTransport read, and a hostile document costs the read nothing. */
class FullReadsArtTest {

    private static final String STATION = "<DIDL-Lite xmlns:dc=\"http://purl.org/dc/elements/1.1/\" "
        + "xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\" "
        + "xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\"><item id=\"-1\"><dc:title>Track 1</dc:title>"
        + "<upnp:albumArtURI>/getaa?s=1&amp;u=lounge</upnp:albumArtURI></item></DIDL-Lite>";
    private static final String HOSTILE = "<?xml version=\"1.0\"?><!DOCTYPE x [<!ENTITY a \"b\">]>" + STATION;

    private LinkRig rig;
    private FullReads reads;
    private LinkKey av;

    @BeforeEach
    void start() {
        rig = new LinkRig(1, 2);
        reads = new FullReads(rig.transport, rig.hub, rig.applied, rig.told, rig.sources,
            rig.ticker, TestPatience.SOCKET, LinkRig.atOnce(key -> { }));
        av = new LinkKey(rig.player(1), EventService.AV_TRANSPORT);
    }

    @AfterEach
    void stop() {
        rig.close();
    }

    private void loaded(String didl) {
        rig.speaker(1).answer("GetMediaInfo", SoapAnswers.response("GetMediaInfo", "AVTransport",
            "<CurrentURI>x-rincon-stream:RINCON_00000000000201400</CurrentURI><CurrentURIMetaData>"
                + SoapAnswers.escape(didl) + "</CurrentURIMetaData>"));
    }

    @Test
    void theReportCarriesTheArtOfTheLoadedMetadata() {
        loaded(STATION);

        reads.read(av);

        assertThat(rig.heard.reports).hasSize(1);
        assertThat(rig.heard.reports.get(0).avTransportArt()).isEqualTo(new ArtRef("/getaa?s=1&u=lounge"));
    }

    @Test
    void aReadWithBlankMetadataIsAuthoritativeSoItClearsTheArt() {
        loaded(" ");

        reads.read(av);

        PlayerReport report = rig.heard.reports.get(0);
        assertThat(report.avTransportMetadata()).isEmpty();
        assertThat(report.avTransportArt()).isNull();
    }

    @Test
    void aHostileMetadataDocumentNamesNoArtAndTheReadStillReports() {
        loaded(HOSTILE);

        reads.read(av);

        assertThat(rig.heard.reports).hasSize(1);
        PlayerReport report = rig.heard.reports.get(0);
        assertThat(report.avTransportArt()).isNull();
        assertThat(report.transport()).isEqualTo(TransportState.PLAYING);
    }
}
