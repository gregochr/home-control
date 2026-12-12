package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.sonos.testing.Ip;
import org.gregochr.home.sonos.testing.LogCapture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The production subnet seam, with a scripted reader: when it reads, what it keeps, and when it warns. */
class InterfaceSubnetTest {

    private final AtomicReference<Optional<InetAddress>> advertised = new AtomicReference<>(Optional.empty());
    private final List<InetAddress> reads = new ArrayList<>();
    private int length = 24;
    private boolean known = true;
    private final ManualTicker ticker = new ManualTicker();

    private InterfaceSubnet subnet() {
        return new InterfaceSubnet(advertised::get, address -> {
            reads.add(address);
            return known ? Optional.of(new AdvertisedSubnet.Prefix((Inet4Address) address, length)) : Optional.empty();
        }, ticker);
    }

    @Test
    void noAdvertiseAddressIsNoPrefixAndNothingIsRead() {
        assertThat(subnet().prefix()).isEmpty();
        assertThat(reads).isEmpty();
    }

    @Test
    void thePrefixIsReadOncePerAddressAndReadAgainWhenTheAddressChangesOrComesBack() {
        InterfaceSubnet subnet = subnet();
        advertised.set(Optional.of(Ip.doc(7)));

        assertThat(subnet.prefix()).hasValueSatisfying(prefix -> assertThat(prefix.length()).isEqualTo(24));
        assertThat(subnet.prefix()).isPresent();
        assertThat(reads).containsExactly(Ip.doc(7));

        advertised.set(Optional.of(Ip.doc(8)));
        assertThat(subnet.prefix()).isPresent();
        assertThat(reads).containsExactly(Ip.doc(7), Ip.doc(8));

        advertised.set(Optional.of(Ip.doc(7)));
        assertThat(subnet.prefix()).isPresent();
        assertThat(reads).hasSize(3);
    }

    @Test
    void anAddressNoInterfaceHasIsNoPrefixAndIsNotLookedForAgainForTenSecondsExactly() {
        known = false;
        InterfaceSubnet subnet = subnet();
        advertised.set(Optional.of(Ip.doc(7)));

        assertThat(subnet.prefix()).isEmpty();
        assertThat(subnet.prefix()).isEmpty();
        assertThat(reads).hasSize(1);

        ticker.advance(InterfaceSubnet.RETRY.minusNanos(1));
        assertThat(subnet.prefix()).isEmpty();
        assertThat(reads).hasSize(1);

        ticker.advance(Duration.ofNanos(1));
        known = true;
        assertThat(subnet.prefix()).isPresent();
        assertThat(reads).hasSize(2);
    }

    @Test
    void aMissIsRememberedPerAddressSoAnotherAddressIsLookedForAtOnce() {
        known = false;
        InterfaceSubnet subnet = subnet();
        advertised.set(Optional.of(Ip.doc(7)));
        assertThat(subnet.prefix()).isEmpty();

        advertised.set(Optional.of(Ip.doc(8)));
        known = true;

        assertThat(subnet.prefix()).isPresent();
        assertThat(reads).containsExactly(Ip.doc(7), Ip.doc(8));
    }

    @Test
    void anAddressThatGoesAwayIsNoPrefixUntilItIsBack() {
        InterfaceSubnet subnet = subnet();
        advertised.set(Optional.of(Ip.doc(7)));
        assertThat(subnet.prefix()).isPresent();

        advertised.set(Optional.empty());
        assertThat(subnet.prefix()).isEmpty();

        advertised.set(Optional.of(Ip.doc(7)));
        assertThat(subnet.prefix()).isPresent();
    }

    @ParameterizedTest
    @CsvSource({"0,true", "8,true", "15,true", "16,false", "17,false", "24,false", "32,false"})
    void onlyAPrefixShorterThanSixteenWarnsAndItWarnsOncePerAddress(int prefixLength, boolean warns) {
        length = prefixLength;
        try (LogCapture logs = new LogCapture()) {
            InterfaceSubnet subnet = subnet();
            advertised.set(Optional.of(Ip.doc(7)));

            assertThat(subnet.prefix()).isPresent();
            assertThat(subnet.prefix()).isPresent();

            List<String> warnings = logs.events().stream().filter(event -> "WARN".equals(event.getLevel().toString()))
                .map(event -> event.getFormattedMessage()).toList();
            if (warns) {
                assertThat(warnings).hasSize(1);
                assertThat(warnings.get(0)).contains("/" + prefixLength);
            } else {
                assertThat(warnings).isEmpty();
            }
        }
    }
}
