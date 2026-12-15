package org.gregochr.home.platform.core.state;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ResourceStateTest {

    @Test
    void emptyHasNothing() {
        assertThat(ResourceState.EMPTY.reported()).isNull();
        assertThat(ResourceState.EMPTY.desired()).isNull();
        assertThat(ResourceState.EMPTY.pendingCommandId()).isNull();
    }

    @Test
    void anEmptyDesiredMapBecomesNull() {
        assertThat(new ResourceState("x", Map.of(), null, null).desired()).isNull();
        assertThat(new ResourceState("x", Map.of(), null, null)).isEqualTo(new ResourceState("x", null, null, null));
    }

    @Test
    void desiredIsCopiedInOrderAndReadOnly() {
        Map<String, Object> source = new LinkedHashMap<>();
        source.put("power", true);
        source.put("brightness", 40);
        ResourceState state = new ResourceState(null, source, null, null);
        source.put("later", 1);
        assertThat(state.desired()).containsExactly(Map.entry("power", true), Map.entry("brightness", 40));
        assertThatThrownBy(() -> state.desired().put("x", 1)).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void withersChangeOnlyTheirOwnPart() {
        ResourceState base = new ResourceState("r", Map.of("power", true), "c1", null);
        assertThat(base.withReported("r2")).isEqualTo(new ResourceState("r2", Map.of("power", true), "c1", null));
        assertThat(base.withDesired(Map.of("power", false)))
            .isEqualTo(new ResourceState("r", Map.of("power", false), "c1", null));
        assertThat(base.withDesired(null)).isEqualTo(new ResourceState("r", null, "c1", null));
        Map<String, Object> power = Map.of("power", true);
        assertThat(base.withPendingCommandId("c2")).isEqualTo(new ResourceState("r", power, "c2", null));
        assertThat(base.withPendingCommandId(null)).isEqualTo(new ResourceState("r", power, null, null));
    }

    @Test
    void statesWithDifferentPartsAreNotEqual() {
        ResourceState base = new ResourceState("r", Map.of("power", true), "c1", null);
        assertThat(base).isEqualTo(new ResourceState("r", new HashMap<>(Map.of("power", true)), "c1", null));
        assertThat(base).isNotEqualTo(new ResourceState("r2", Map.of("power", true), "c1", null));
        assertThat(base).isNotEqualTo(new ResourceState("r", Map.of("power", false), "c1", null));
        assertThat(base).isNotEqualTo(new ResourceState("r", Map.of("power", true), "c2", null));
    }

    @Test
    void snapshotDataIsSortedByPathAndReadOnly() {
        Map<String, ResourceState> source = new HashMap<>();
        source.put("rooms/lounge", ResourceState.EMPTY);
        source.put("rooms/kitchen", ResourceState.EMPTY);
        source.put("zones/cinema", ResourceState.EMPTY);
        SnapshotData data = new SnapshotData(source);
        source.put("rooms/later", ResourceState.EMPTY);
        assertThat(data.resources().keySet()).containsExactly("rooms/kitchen", "rooms/lounge", "zones/cinema");
        assertThatThrownBy(() -> data.resources().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void eventIdIsEpochDashSeq() {
        Event event = TestData.stateEvent(42, "lounge");
        assertThat(event.id()).isEqualTo("0a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d-42");
    }

    @Test
    void aSnapshotHasNoResourceAndEveryOtherEventHasOne() {
        SnapshotData data = new SnapshotData(Map.of());
        assertThat(TestData.event(EventType.SNAPSHOT, 1, null, data).resource()).isNull();
        assertThatIllegalArgumentException()
            .isThrownBy(() -> TestData.event(EventType.SNAPSHOT, 1, "rooms/lounge", data))
            .withMessage("Only a snapshot has no resource, and a snapshot never has one");
        for (EventType type : List.of(EventType.STATE, EventType.OCCURRENCE, EventType.COMMAND)) {
            assertThatIllegalArgumentException().isThrownBy(() -> TestData.event(type, 1, null, data))
                .withMessage("Only a snapshot has no resource, and a snapshot never has one");
        }
    }

    @Test
    void eventsNeedTheirOtherParts() {
        String epoch = TestData.EPOCH.toString();
        ResourceKey hue = TestData.HUE;
        Instant now = TestData.NOW;
        assertThatNullPointerException().isThrownBy(() -> new Event(null, hue, "a/b", 1, epoch, now, "d"))
            .withMessage("type");
        assertThatNullPointerException()
            .isThrownBy(() -> new Event(EventType.STATE, null, "a/b", 1, epoch, now, "d")).withMessage("service");
        assertThatNullPointerException()
            .isThrownBy(() -> new Event(EventType.STATE, hue, "a/b", 1, null, now, "d")).withMessage("epoch");
        assertThatNullPointerException()
            .isThrownBy(() -> new Event(EventType.STATE, hue, "a/b", 1, epoch, null, "d")).withMessage("ts");
        assertThatNullPointerException()
            .isThrownBy(() -> new Event(EventType.STATE, hue, "a/b", 1, epoch, now, null)).withMessage("data");
    }

    @Test
    void commandEventDataNeedsItsRequiredParts() {
        CommandEventStatus ok = CommandEventStatus.SUCCEEDED;
        assertThatNullPointerException().isThrownBy(() -> new CommandEventData(null, "on", ok, null, null, null))
            .withMessage("commandId");
        assertThatNullPointerException().isThrownBy(() -> new CommandEventData("c", null, ok, null, null, null))
            .withMessage("command");
        assertThatNullPointerException().isThrownBy(() -> new CommandEventData("c", "on", null, null, null, null))
            .withMessage("status");
    }

    @Test
    void wireNamesAreFixed() {
        assertThat(List.of(EventType.values())).extracting(EventType::wire)
            .containsExactly("snapshot", "state", "occurrence", "command");
        assertThat(List.of(CommandEventStatus.values())).extracting(CommandEventStatus::wire)
            .containsExactly("succeeded", "failed", "dropped_stale", "abandoned", "superseded", "merged", "cancelled");
        assertThat(List.of(CancelReason.values())).extracting(CancelReason::wire).containsExactly("replaced",
            "deleted", "overridden", "all-off", "external-change", "paused", "device-offline", "resource-gone");
        assertThat(List.of(RampState.Phase.values())).extracting(RampState.Phase::wire)
            .containsExactly("scheduled", "running", "ending");
    }

    @Test
    void cancelReasonAndByCommandIdBelongToTheCancelledStatusAlone() {
        CommandEventData cancelled = CommandEventData.cancelled("c", "ramp", CancelReason.PAUSED, "c2");
        assertThat(cancelled.status()).isEqualTo(CommandEventStatus.CANCELLED);
        assertThat(cancelled.cancelReason()).isEqualTo(CancelReason.PAUSED);
        assertThat(cancelled.byCommandId()).isEqualTo("c2");
        assertThat(cancelled.withCaller("deck", null, null, null).cancelReason()).isEqualTo(CancelReason.PAUSED);
        assertThat(cancelled.withCaller("deck", null, null, null).byCommandId()).isEqualTo("c2");
        assertThat(CommandEventData.cancelled("c", "ramp", CancelReason.DELETED, null).byCommandId()).isNull();
        assertThatNullPointerException()
            .isThrownBy(() -> CommandEventData.cancelled("c", "ramp", null, null)).withMessage("reason");
        assertThatIllegalArgumentException().isThrownBy(() -> new CommandEventData("c", "ramp",
            CommandEventStatus.CANCELLED, null, null, null, null, null, null, null, null, null));
        assertThatIllegalArgumentException().isThrownBy(() -> new CommandEventData("c", "ramp",
            CommandEventStatus.SUCCEEDED, null, null, null, null, null, null, null, CancelReason.PAUSED, null));
        assertThatIllegalArgumentException().isThrownBy(() -> new CommandEventData("c", "ramp",
            CommandEventStatus.SUCCEEDED, null, null, null, null, null, null, null, null, "c2"));
    }

    @Test
    void aCancelledCommandHasNoSurvivorNoNoopAndNoProblem() {
        Problem problem = new Problem(ProblemType.RATE_LIMITED, "Rate limited", null, Map.of());
        assertThatIllegalArgumentException().isThrownBy(() -> new CommandEventData("c", "ramp",
            CommandEventStatus.CANCELLED, "c3", null, null, null, null, null, null, CancelReason.PAUSED, null));
        assertThatIllegalArgumentException().isThrownBy(() -> new CommandEventData("c", "ramp",
            CommandEventStatus.CANCELLED, null, true, null, null, null, null, null, CancelReason.PAUSED, null));
        assertThatIllegalArgumentException().isThrownBy(() -> new CommandEventData("c", "ramp",
            CommandEventStatus.CANCELLED, null, null, problem, null, null, null, null, CancelReason.PAUSED, null));
        assertThat(new CommandEventData("c", "ramp", CommandEventStatus.CANCELLED, null, null, null, "deck", null,
            null, null, CancelReason.PAUSED, null).clientId()).isEqualTo("deck");
    }

    private static RampState ramp(Integer mirekFrom, Integer mirekTo, long durationMs, int failures) {
        return new RampState("c1", "k", "linear", BigDecimal.ONE, BigDecimal.TEN, mirekFrom, mirekTo, durationMs,
            Instant.parse("2026-12-14T22:00:00Z"), Instant.parse("2026-12-14T22:01:00Z"), false,
            RampState.Phase.RUNNING, failures, null);
    }

    private static RampState rampOf(String key, BigDecimal from, BigDecimal to, Integer mirekFrom, Integer mirekTo,
            Instant startAt, Instant endAt) {
        return new RampState("c1", key, "linear", from, to, mirekFrom, mirekTo, 60_000L, startAt, endAt, false,
            RampState.Phase.RUNNING, 0, null);
    }

    private static RampState rampOf(String key, BigDecimal from, BigDecimal to) {
        return rampOf(key, from, to, null, null, Instant.parse("2026-12-14T22:00:00Z"),
            Instant.parse("2026-12-14T22:01:00Z"));
    }

    @Test
    void aRampIsAFourthMemberThatEveryChangeKeeps() {
        RampState ramp = ramp(null, null, 60_000L, 0);
        ResourceState base = new ResourceState("r", Map.of("power", true), "c1", ramp);
        assertThat(ResourceState.EMPTY.ramp()).isNull();
        assertThat(new ResourceState("r", null, null, null).ramp()).isNull();
        assertThat(base.withReported("r2").ramp()).isSameAs(ramp);
        assertThat(base.withDesired(null).ramp()).isSameAs(ramp);
        assertThat(base.withPendingCommandId(null).ramp()).isSameAs(ramp);
        assertThat(base.withRamp(null)).isEqualTo(new ResourceState("r", Map.of("power", true), "c1", null));
        assertThat(new ResourceState("r", null, null, null).withRamp(ramp).ramp()).isSameAs(ramp);
        assertThat(base).isNotEqualTo(base.withRamp(null));
    }

    @Test
    void aRampNeedsItsRequiredPartsAndSaneNumbers() {
        assertThat(ramp(222, 500, 0L, 0).mirekFrom()).isEqualTo(222);
        assertThat(ramp(null, null, 1L, 3).failures()).isEqualTo(3);
        assertThatIllegalArgumentException().isThrownBy(() -> ramp(null, null, -1L, 0));
        assertThatIllegalArgumentException().isThrownBy(() -> ramp(null, null, 1L, -1));
        assertThatIllegalArgumentException().isThrownBy(() -> ramp(222, null, 1L, 0));
        assertThatIllegalArgumentException().isThrownBy(() -> ramp(null, 500, 1L, 0));
        Instant at = Instant.parse("2026-12-14T22:00:00Z");
        RampState.Phase phase = RampState.Phase.RUNNING;
        assertThatNullPointerException().isThrownBy(() -> new RampState(null, "k", "linear", BigDecimal.ONE,
            BigDecimal.TEN, null, null, 1, at, at, false, phase, 0, null)).withMessage("commandId");
        assertThatNullPointerException().isThrownBy(() -> new RampState("c", null, "linear", BigDecimal.ONE,
            BigDecimal.TEN, null, null, 1, at, at, false, phase, 0, null)).withMessage("rampKey");
        assertThatNullPointerException().isThrownBy(() -> new RampState("c", "k", null, BigDecimal.ONE,
            BigDecimal.TEN, null, null, 1, at, at, false, phase, 0, null)).withMessage("curve");
        assertThatNullPointerException().isThrownBy(() -> new RampState("c", "k", "linear", null,
            BigDecimal.TEN, null, null, 1, at, at, false, phase, 0, null)).withMessage("from");
        assertThatNullPointerException().isThrownBy(() -> new RampState("c", "k", "linear", BigDecimal.ONE,
            null, null, null, 1, at, at, false, phase, 0, null)).withMessage("to");
        assertThatNullPointerException().isThrownBy(() -> new RampState("c", "k", "linear", BigDecimal.ONE,
            BigDecimal.TEN, null, null, 1, null, at, false, phase, 0, null)).withMessage("startAt");
        assertThatNullPointerException().isThrownBy(() -> new RampState("c", "k", "linear", BigDecimal.ONE,
            BigDecimal.TEN, null, null, 1, at, null, false, phase, 0, null)).withMessage("endAt");
        assertThatNullPointerException().isThrownBy(() -> new RampState("c", "k", "linear", BigDecimal.ONE,
            BigDecimal.TEN, null, null, 1, at, at, false, null, 0, null)).withMessage("state");
        assertThatNullPointerException().isThrownBy(() -> new RampState.LastProblem(null, "ramp/end"))
            .withMessage("type");
        assertThat(new RampState.LastProblem("urn:home-control:problem:device-error", null).failedStep()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"a", "dusk-1", "Dusk_1.v2",
        "0123456789012345678901234567890123456789012345678901234567890123"})
    void aRampKeyOfLettersDigitsDotsUnderscoresAndHyphensIsAccepted(String key) {
        assertThat(rampOf(key, BigDecimal.ONE, BigDecimal.TEN).rampKey()).isEqualTo(key);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "a b", "a/b", "a:b", "\u00e9", "line\nbreak",
        "01234567890123456789012345678901234567890123456789012345678901234"})
    void aRampKeyOutsideThePatternIsRefused(String key) {
        assertThatIllegalArgumentException().isThrownBy(() -> rampOf(key, BigDecimal.ONE, BigDecimal.TEN))
            .withMessageContaining("rampKey");
    }

    @Test
    void aValueWithANegativeScaleIsWrittenPlainAndOtherScalesAreKept() {
        RampState stripped = rampOf("k", new BigDecimal("6E+1"), new BigDecimal("0E+2"));
        assertThat(stripped.from()).isEqualTo(new BigDecimal("60"));
        assertThat(stripped.from().scale()).isZero();
        assertThat(stripped.to().scale()).isZero();
        assertThat(stripped.from().toString()).isEqualTo("60");
        RampState hue = rampOf("k", new BigDecimal("60.00"), new BigDecimal("0.00"));
        assertThat(hue.from().scale()).isEqualTo(2);
        assertThat(hue.to().scale()).isEqualTo(2);
        assertThat(rampOf("k", new BigDecimal(40), BigDecimal.ZERO).from().scale()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "sine", "Cubic", "CUBIC", "cubic "})
    void anUnknownCurveIsRefused(String curve) {
        assertThatIllegalArgumentException().isThrownBy(() -> new RampState("c1", "k", curve, BigDecimal.ONE,
            BigDecimal.TEN, null, null, 1L, Instant.parse("2026-12-14T22:00:00Z"),
            Instant.parse("2026-12-14T22:01:00Z"), false, RampState.Phase.RUNNING, 0, null))
            .withMessageContaining("curve");
    }

    @ParameterizedTest
    @ValueSource(strings = {"cubic", "linear", "logarithmic", "wake"})
    void everyKnownCurveIsAccepted(String curve) {
        assertThat(new RampState("c1", "k", curve, BigDecimal.ONE, BigDecimal.TEN, null, null, 1L,
            Instant.parse("2026-12-14T22:00:00Z"), Instant.parse("2026-12-14T22:01:00Z"), false,
            RampState.Phase.RUNNING, 0, null).curve()).isEqualTo(curve);
    }

    @Test
    void fromAndToMustBeFromZeroToOneHundred() {
        assertThat(rampOf("k", BigDecimal.ZERO, new BigDecimal(100)).to()).isEqualByComparingTo("100");
        assertThat(rampOf("k", new BigDecimal(100), new BigDecimal("0.00")).from()).isEqualByComparingTo("100");
        assertThatIllegalArgumentException().isThrownBy(() -> rampOf("k", new BigDecimal("-0.01"), BigDecimal.TEN))
            .withMessageContaining("from");
        assertThatIllegalArgumentException().isThrownBy(() -> rampOf("k", new BigDecimal("100.01"), BigDecimal.TEN))
            .withMessageContaining("from");
        assertThatIllegalArgumentException().isThrownBy(() -> rampOf("k", BigDecimal.TEN, new BigDecimal("-1")))
            .withMessageContaining("to");
        assertThatIllegalArgumentException().isThrownBy(() -> rampOf("k", BigDecimal.TEN, new BigDecimal("100.01")))
            .withMessageContaining("to");
        assertThatIllegalArgumentException().isThrownBy(() -> rampOf("k", new BigDecimal("1E+3"), BigDecimal.TEN))
            .withMessageContaining("from");
    }

    @Test
    void aColourTemperatureMustBeFrom153To500() {
        Instant start = Instant.parse("2026-12-14T22:00:00Z");
        assertThat(rampOf("k", BigDecimal.ONE, BigDecimal.TEN, 153, 500, start, start).mirekFrom()).isEqualTo(153);
        assertThat(rampOf("k", BigDecimal.ONE, BigDecimal.TEN, 500, 153, start, start).mirekTo()).isEqualTo(153);
        assertThatIllegalArgumentException()
            .isThrownBy(() -> rampOf("k", BigDecimal.ONE, BigDecimal.TEN, 152, 500, start, start))
            .withMessageContaining("mirekFrom");
        assertThatIllegalArgumentException()
            .isThrownBy(() -> rampOf("k", BigDecimal.ONE, BigDecimal.TEN, 501, 500, start, start))
            .withMessageContaining("mirekFrom");
        assertThatIllegalArgumentException()
            .isThrownBy(() -> rampOf("k", BigDecimal.ONE, BigDecimal.TEN, 222, 152, start, start))
            .withMessageContaining("mirekTo");
        assertThatIllegalArgumentException()
            .isThrownBy(() -> rampOf("k", BigDecimal.ONE, BigDecimal.TEN, 222, 501, start, start))
            .withMessageContaining("mirekTo");
    }
}
