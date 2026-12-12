package org.gregochr.home.sonos.config;

import java.time.Duration;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.web.HomePlatformWebAutoConfiguration;
import org.gregochr.home.sonos.api.ArtHeadersFilter;
import org.gregochr.home.sonos.art.ArtLimits;
import org.gregochr.home.sonos.art.ArtService;
import org.gregochr.home.sonos.device.ArtSource;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.room.RoomStates;
import org.gregochr.home.sonos.upnp.ArtFetcher;
import org.gregochr.home.sonos.upnp.SpeakerEndpointPolicy;
import org.gregochr.home.sonos.upnp.link.AdvertisedSubnet;
import org.gregochr.home.sonos.upnp.link.InterfaceLookup;
import org.gregochr.home.sonos.upnp.link.LinkArtSource;
import org.gregochr.home.sonos.upnp.link.OwnAddresses;
import org.gregochr.home.sonos.upnp.link.SpeakerAddresses;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

/**
 * Wires the artwork proxy: the subnet art may be fetched from, the source that enforces every fetch rule, and the
 * service behind the two art endpoints. It only delegates: every rule lives in a plain class.
 */
@Configuration(proxyBeanMethods = false)
public class ArtBeans {

    private static final Duration ART_CONNECT_TIMEOUT = Duration.ofSeconds(1);
    private static final long ART_MAX_BYTES = 1024L * 1024L;

    /**
     * The subnet of the interface the callback is advertised on, which is the only network art is fetched from.
     *
     * @param addresses the address check, whose own address the link sets
     * @return the subnet, read from the host's interfaces the first time it is asked for
     */
    @Bean
    AdvertisedSubnet advertisedSubnet(SpeakerAddresses addresses) {
        return AdvertisedSubnet.ofInterfaces(addresses::ownAddress, InterfaceLookup.host());
    }

    /**
     * The art source: the only code that fetches art, with every fetch rule in it.
     *
     * @param transport the speakers, whose topology says where a player is
     * @param policy which speaker addresses are accepted
     * @param subnet the subnet art may be fetched from
     * @return the source, which closes its client at shutdown
     */
    @Bean
    LinkArtSource artSource(SonosTransport transport, SpeakerEndpointPolicy policy, AdvertisedSubnet subnet) {
        return new LinkArtSource(transport::topology, policy, subnet, OwnAddresses.of(InterfaceLookup.host()),
            new ArtFetcher(ART_CONNECT_TIMEOUT, ART_MAX_BYTES));
    }

    /**
     * Answers the art endpoints: the cache, the single flight and the slots, over the art source.
     *
     * @param states the assembler
     * @param transport the speakers
     * @param source fetches art from a speaker
     * @param limits every bound
     * @param ticker the monotonic clock
     * @return the service
     */
    @Bean
    ArtService artService(RoomStates states, SonosTransport transport, ArtSource source, ArtLimits limits,
            @Qualifier(HomePlatformWebAutoConfiguration.TICKER) LongSupplier ticker) {
        return new ArtService(states, transport, source, limits, ticker);
    }

    /**
     * Every bound on art: slots, waits, cache sizes and times. A bean so a test can set its own.
     *
     * @return the production bounds
     */
    @Bean
    ArtLimits artLimits() {
        return ArtLimits.production();
    }

    /**
     * Puts the protective headers on every art-path response, ahead of the starter's other filters.
     *
     * @return the registration
     */
    @Bean
    FilterRegistrationBean<ArtHeadersFilter> artHeadersFilter() {
        FilterRegistrationBean<ArtHeadersFilter> registration = new FilterRegistrationBean<>(new ArtHeadersFilter());
        registration.addUrlPatterns("/v1/rooms/*", "/v1/favourites/*");
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }
}
