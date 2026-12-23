package org.gregochr.home.sonos.config;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.command.QueueConfig;
import org.gregochr.home.platform.core.command.RampPacer;
import org.gregochr.home.platform.core.command.RampView;
import org.gregochr.home.platform.core.command.RampWatch;
import org.gregochr.home.platform.core.command.WatchResult;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.platform.web.HomePlatformWebAutoConfiguration;
import org.gregochr.home.sonos.command.ReloadWindows;
import org.gregochr.home.sonos.command.SonosRampPacing;
import org.gregochr.home.sonos.command.SonosRampSettings;
import org.gregochr.home.sonos.command.SonosRampWatch;
import org.gregochr.home.sonos.room.RoomStates;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Wires volume ramps: their limits, the pacer that decides when a point is due, and the watch on room reports. */
@Configuration(proxyBeanMethods = false)
public class SonosRampBeans {

    /**
     * The limits of volume ramps: how many rooms may ramp at once, and how long a nudge's mark lives, which is the
     * queues' own liveness limit.
     *
     * @param properties the {@code sonos} section
     * @param queueConfig the queues' timings
     * @return the settings
     */
    @Bean
    SonosRampSettings sonosRampSettings(SonosProperties properties, QueueConfig queueConfig) {
        return new SonosRampSettings(properties.ramps().maxActive(), Ticker.nanos(queueConfig.livenessLimit()));
    }

    /**
     * When a volume ramp's points are due. Defining this switches the platform's ramp runner on; the runner applies
     * the points, and this decides when.
     *
     * @return the pacer
     */
    @Bean
    RampPacer rampPacer() {
        SonosRampPacing pacing = new SonosRampPacing();
        return new RampPacer() {
            @Override
            public Optional<Long> nextCall(RampView ramp, long nowTick) {
                return pacing.nextCall(ramp, nowTick);
            }

            @Override
            public List<RampView> choose(Collection<RampView> due, long nowTick) {
                return pacing.choose(due, nowTick);
            }

            @Override
            public void declined(RampView ramp) {
                pacing.declined(ramp);
            }
        };
    }

    /**
     * What a room's report means for a running ramp: any stop cancels it, and a volume changed from outside rebases
     * it.
     *
     * @param states the assembler
     * @param ticker the platform's monotonic source
     * @param ramps the ramp limits
     * @return the watch
     */
    @Bean
    RampWatch rampWatch(RoomStates states, @Qualifier(HomePlatformWebAutoConfiguration.TICKER) LongSupplier ticker,
            SonosRampSettings ramps, ReloadWindows reloads) {
        SonosRampWatch watch = new SonosRampWatch(states, ticker, ramps.markLifeNanos(), ramps.stops(), reloads);
        return new RampWatch() {
            @Override
            public WatchResult onReport(Object previous, Object reported, RampView ramp) {
                return watch.onReport(previous, reported, ramp);
            }

            @Override
            public void onPausing(Object previous, Object reported, RampView ramp) {
                watch.onPausing(reported, ramp);
            }
        };
    }
}
