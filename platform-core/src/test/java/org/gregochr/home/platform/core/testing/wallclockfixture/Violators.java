package org.gregochr.home.platform.core.testing.wallclockfixture;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.time.temporal.Temporal;
import java.time.temporal.TemporalUnit;
import java.util.Comparator;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.function.ToLongBiFunction;

/**
 * Small classes that break one wall-clock rule each, in the two ways code can: a direct call and a method reference.
 * {@code WallClockRulesTest} imports them to prove each rule fails. Nothing here is used by production code.
 */
public final class Violators {

    private Violators() {
    }

    /** A function of three arguments, as {@code Instant::until} needs. */
    @FunctionalInterface
    public interface Until {
        /**
         * Measures from one temporal to another.
         *
         * @param from the start
         * @param to the end
         * @param unit the unit
         * @return the length in that unit
         */
        long apply(Instant from, Temporal to, TemporalUnit unit);
    }

    /** Measures with {@code Duration.between}. */
    public static final class DurationBetween {
        Duration direct(Instant a, Instant b) {
            return Duration.between(a, b);
        }

        BiFunction<Instant, Instant, Duration> reference() {
            return Duration::between;
        }
    }

    /** Measures with {@code ChronoUnit.between}. */
    public static final class UnitBetween {
        long direct(Instant a, Instant b) {
            return ChronoUnit.SECONDS.between(a, b);
        }

        ToLongBiFunction<Temporal, Temporal> reference() {
            return ChronoUnit.SECONDS::between;
        }
    }

    /** Measures with {@code Instant.until}. */
    public static final class InstantUntil {
        long direct(Instant a, Instant b) {
            return a.until(b, ChronoUnit.SECONDS);
        }

        Until reference() {
            return Instant::until;
        }
    }

    /** Orders instants. */
    public static final class InstantOrdering {
        boolean directBefore(Instant a, Instant b) {
            return a.isBefore(b);
        }

        boolean directAfter(Instant a, Instant b) {
            return a.isAfter(b);
        }

        int directCompare(Instant a, Instant b) {
            return a.compareTo(b);
        }

        BiPredicate<Instant, Instant> referenceBefore() {
            return Instant::isBefore;
        }

        BiPredicate<Instant, Instant> referenceAfter() {
            return Instant::isAfter;
        }

        Comparator<Instant> referenceCompare() {
            return Instant::compareTo;
        }
    }

    /** Reads the time with {@code now()}. */
    public static final class Now {
        Instant directInstant() {
            return Instant.now();
        }

        LocalDateTime directLocal() {
            return LocalDateTime.now();
        }

        Supplier<Instant> referenceInstant() {
            return Instant::now;
        }

        Supplier<LocalDateTime> referenceLocal() {
            return LocalDateTime::now;
        }
    }

    /** Reads the system time sources. */
    public static final class SystemTime {
        long directNano() {
            return System.nanoTime();
        }

        long directMillis() {
            return System.currentTimeMillis();
        }

        LongSupplier referenceNano() {
            return System::nanoTime;
        }

        LongSupplier referenceMillis() {
            return System::currentTimeMillis;
        }
    }

    /** Holds a {@code Clock}. */
    public static final class UsesClock {
        private final Clock clock = Clock.systemUTC();

        Instant read() {
            return clock.instant();
        }
    }

    /** Holds an {@code InstantSource} and nothing else of the clock family. */
    public static final class UsesInstantSource {
        Instant read(InstantSource source) {
            return source.instant();
        }
    }

    /** Hands a {@code Clock} out. */
    public static final class ClockHolder {
        private final Clock clock = Clock.systemUTC();

        Clock clock() {
            return clock;
        }
    }

    /** Gets a {@code Clock} from a holder without naming the type in a field or a signature. */
    public static final class ClockHandOff {
        long epoch(ClockHolder holder) {
            return holder.clock().millis();
        }
    }

    /** An outer class with a nested class that uses a clock; only the nested class is an owner. */
    public static final class NestedOwner {
        int none() {
            return 0;
        }

        /** The nested class that reads a clock. */
        public static final class Inner {
            private final Clock clock = Clock.systemUTC();

            Instant read() {
                return clock.instant();
            }
        }
    }

    /** A class that uses no clock at all, so listing it as an owner is stale. */
    public static final class NoClock {
        int none() {
            return 0;
        }
    }

    /** Code that measures the right way: a plain duration and the system ticker's reading. */
    public static final class Clean {
        Duration length() {
            return Duration.ofSeconds(3).plusMillis(1);
        }

        boolean ordered(long a, long b) {
            return a - b < 0;
        }
    }
}
