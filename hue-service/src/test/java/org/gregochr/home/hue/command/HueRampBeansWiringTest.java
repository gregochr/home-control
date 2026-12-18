package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

import org.gregochr.home.hue.bridge.BridgeLimiter;
import org.gregochr.home.hue.catalogue.GroupState;
import org.gregochr.home.hue.config.HueRampBeans;
import org.gregochr.home.platform.core.command.RampView;
import org.gregochr.home.platform.core.command.RampWatch;
import org.gregochr.home.platform.core.command.WatchResult;
import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.platform.core.time.Waiter;
import org.gregochr.home.platform.web.HomePlatformWebAutoConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** The ramp watch bean is given the service's ticker, not some other {@code LongSupplier}. */
class HueRampBeansWiringTest {

    private static final long START = RampViews.START_TICK;
    private static final long SECOND = RampViews.SECOND;

    private final AtomicLong serviceTicker = new AtomicLong(START + 400 * SECOND);
    private final LongSupplier decoy = () -> 0L;

    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner().withUserConfiguration(HueRampBeans.class)
            .withBean(HomePlatformWebAutoConfiguration.TICKER, LongSupplier.class, () -> serviceTicker::get)
            .withBean("decoyTicker", LongSupplier.class, () -> decoy)
            .withBean(BridgeLimiter.class, () -> BridgeLimiter.standard(serviceTicker::get, mock(Waiter.class)));
    }

    @Test
    void theWatchReadsTheServiceTickerAsTheReportArrives() {
        RampView ramp = RampViews.linear().landed(RampViews.units(11), START + 60 * SECOND, 60 * SECOND)
            .landed(RampViews.units(21), START + 120 * SECOND, 60 * SECOND)
            .landed(RampViews.units(31), START + 180 * SECOND, 60 * SECOND).observed().build();

        runner().run(context -> {
            RampWatch watch = context.getBean(RampWatch.class);
            GroupState lagging = new GroupState("id", true, true, 17.0, null, null, null);

            assertThat(watch.onReport(null, lagging, ramp)).as("400 s in, only the last aim is in reach")
                .isEqualTo(new WatchResult.Cancel(CancelReason.EXTERNAL_CHANGE));
            serviceTicker.set(START + 125 * SECOND);
            assertThat(watch.onReport(null, lagging, ramp)).as("the bean follows the ticker it was given")
                .isEqualTo(WatchResult.NONE);
        });
    }
}
