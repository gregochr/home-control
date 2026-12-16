package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

import org.gregochr.home.platform.core.media.ImageType;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.device.ArtResult;
import org.gregochr.home.sonos.device.OutsideArtSource.Resolution;
import org.gregochr.home.sonos.device.OutsideHost;
import org.gregochr.home.sonos.device.OutsidePath;
import org.gregochr.home.sonos.device.OutsideTarget;
import org.gregochr.home.sonos.testing.Fetches;
import org.gregochr.home.sonos.testing.Images;
import org.gregochr.home.sonos.testing.Ip;
import org.gregochr.home.sonos.testing.PlainChannel;
import org.gregochr.home.sonos.testing.ScriptedHost;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The outside art port's fetch: it is the fetcher's own, over the address a lookup pinned. */
class HttpsOutsideSourceFetchTest {

    private static final OutsideHost HOST = OutsideHost.parse("art.example.com").orElseThrow();
    private static final OutsideTarget TARGET = new OutsideTarget(HOST, OutsidePath.parse("/a.png").orElseThrow());
    private static final InetAddress PUBLIC_V4 = Ip.v4(8, 8, 8, 8);
    private static final byte[] PNG = Images.png(300, 300);

    private HttpsOutsideSource source;
    private ScriptedHost host;

    @AfterEach
    void stop() throws IOException {
        if (source != null) {
            source.close();
        }
        if (host != null) {
            host.close();
        }
    }

    private HttpsOutsideSource over(PlainChannel channel) {
        source = new HttpsOutsideSource(new OutsideLookups(name -> new InetAddress[] {PUBLIC_V4},
            new LocalAddresses(List::of)), new OutsideArtFetcher(channel, Duration.ofSeconds(1), 1_024 * 1_024));
        return source;
    }

    @Test
    void theFetchIsTheFetchersOwnOverThePinnedAddress() throws IOException {
        host = new ScriptedHost(out -> {
            out.write(("HTTP/1.1 200 OK\r\nContent-Type: image/png\r\nContent-Length: " + PNG.length + "\r\n\r\n")
                .getBytes(StandardCharsets.US_ASCII));
            out.write(PNG);
        });
        PlainChannel channel = PlainChannel.to(host.port());

        ArtResult result = Fetches.result(over(channel).fetch(TARGET, new Resolution.Pinned(PUBLIC_V4),
            Deadline.after(Ticker.system(), TestPatience.SOCKET)));

        assertThat(result).isEqualTo(new ArtResult.Image(ImageType.PNG, PNG));
        assertThat(channel.askedAddress()).isEqualTo(PUBLIC_V4);
    }

    @Test
    void aFetchPastItsDeadlineTimesOutWithoutConnecting() {
        ManualTicker ticker = new ManualTicker();
        Deadline passed = Deadline.after(ticker, Duration.ofSeconds(1));
        ticker.advance(Duration.ofSeconds(2));
        PlainChannel channel = PlainChannel.to(1);

        assertThat(Fetches.result(over(channel).fetch(TARGET, new Resolution.Pinned(PUBLIC_V4), passed)))
            .isEqualTo(new ArtResult.TimedOut());
        assertThat(channel.askedAddress()).isNull();
    }

    @Test
    void thePartsAreRequired() {
        try (OutsideLookups lookups = new OutsideLookups(name -> new InetAddress[0], new LocalAddresses(List::of));
             OutsideArtFetcher fetcher = new OutsideArtFetcher(PlainChannel.to(1), Duration.ofSeconds(1), 1_024)) {
            assertThatThrownBy(() -> new HttpsOutsideSource(null, fetcher)).isInstanceOf(NullPointerException.class);
            assertThatThrownBy(() -> new HttpsOutsideSource(lookups, null)).isInstanceOf(NullPointerException.class);
        }
        assertThatThrownBy(() -> new Resolution.Pinned(null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new Resolution.Failed(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void aLookupsPinnedAddressIsNotShownInItsText() {
        assertThat(new OutsideLookups.Lookup.Pinned(PUBLIC_V4)).hasToString("Pinned[redacted]");
    }

    @Test
    void aPinnedAddressIsNotShownInItsText() {
        assertThat(new Resolution.Pinned(PUBLIC_V4)).hasToString("Pinned[redacted]");
    }
}
