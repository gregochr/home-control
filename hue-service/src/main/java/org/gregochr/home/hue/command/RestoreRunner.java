package org.gregochr.home.hue.command;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import org.gregochr.home.hue.bridge.BridgeClient;
import org.gregochr.home.hue.bridge.BridgeResult;
import org.gregochr.home.hue.catalogue.Catalogue;
import org.gregochr.home.hue.catalogue.CatalogueService;
import org.gregochr.home.hue.catalogue.HueIds;
import org.gregochr.home.hue.catalogue.HueProblems;
import org.gregochr.home.hue.catalogue.LightSnapshot;
import org.gregochr.home.hue.catalogue.Snapshot;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.ExecutionContext;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.QueuedCommand;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import tools.jackson.databind.JsonNode;

/**
 * Runs {@code restore} (PLAN 6.6, STEP-3 3c). It fades a group's lights back to its snapshot so that they all end at
 * the same moment, the command's enqueue time plus the length it asked for, measured on the monotonic ticker from
 * the command's {@code enqueuedTick} (so a step of the wall clock cannot move it):
 * <ol>
 *   <li>with no snapshot it fails {@code conflict} with {@code reason: no-snapshot};
 *   <li>otherwise, for each light of the snapshot that is still in the group, lights that can't fade first (they
 *       switch at the start), then by light key, it takes one light-class slot at the limiter, one call at a time so
 *       other groups' commands interleave, and sends one {@code PUT light/{id}} whose duration is the time left to
 *       the end time when it is sent, clamped to the bridge's maximum;
 *   <li>a light whose call fails (a 429 is retried for 5 s from that light's first attempt, inside the client) is
 *       recorded and the rest are still sent; the outcome is the first failure, with {@code failedStep}
 *       {@code light/<key>}, and settling on the group is cleared;
 *   <li>on success it clears the settling values of the overlapping groups.
 * </ol>
 */
final class RestoreRunner {

    private static final Logger LOG = LoggerFactory.getLogger(RestoreRunner.class);

    private final BridgeClient client;
    private final BridgeOutcomes outcomes;
    private final CatalogueService catalogue;
    private final Supplier<CommandQueues> queues;

    RestoreRunner(BridgeClient client, BridgeOutcomes outcomes, CatalogueService catalogue,
            Supplier<CommandQueues> queues) {
        this.client = client;
        this.outcomes = outcomes;
        this.catalogue = catalogue;
        this.queues = queues;
    }

    Outcome.Executed run(QueuedCommand command, RestoreSpec spec, ExecutionContext context, Catalogue current,
            Catalogue.Group group) throws InterruptedException {
        Optional<Snapshot> snapshot = catalogue.snapshot(group);
        if (snapshot.isEmpty()) {
            return new Outcome.Failed(HueProblems.noSnapshot());
        }
        Deadline fadeEnd = Deadline.at(context.ticker(),
            command.enqueuedTick() + Ticker.nanos(Duration.ofMillis(spec.lengthMs())));
        Outcome.Failed first = null;
        for (Step step : steps(snapshot.get(), group, current)) {
            long since = outcomes.mark();
            BridgeResult<JsonNode> result = client.putLight(step.hueId(),
                () -> RestoreBodies.of(step.light(), durationMs(fadeEnd)), context.runDeadline());
            Outcome.Executed outcome = outcomes.settle(result, since);
            if (first == null && outcome instanceof Outcome.Failed failed) {
                first = withStep(failed, step.key());
            }
        }
        CommandQueues commandQueues = queues.get();
        if (first != null) {
            commandQueues.clearSettling(group.resource());
            return first;
        }
        current.overlap().of(group.resource()).forEach(commandQueues::clearSettling);
        return new Outcome.Succeeded(false, null);
    }

    /** The time left to the end time, as the bridge takes it: never negative, never more than its maximum. */
    private static int durationMs(Deadline fadeEnd) {
        return Math.clamp(fadeEnd.remaining().toMillis(), 0, Validation.MAX_TRANSITION_MS);
    }

    private static Outcome.Failed withStep(Outcome.Failed failed, String lightKey) {
        Problem problem = failed.problem();
        Map<String, String> extensions = new LinkedHashMap<>(problem.extensions());
        extensions.put("failedStep", "light/" + lightKey);
        return new Outcome.Failed(new Problem(problem.type(), problem.title(), problem.detail(), extensions));
    }

    /** The snapshot's lights that are still in the group, in the order they are sent. */
    private static List<Step> steps(Snapshot snapshot, Catalogue.Group group, Catalogue current) {
        Map<String, String> keys = new LinkedHashMap<>();
        current.lights().forEach(light -> keys.put(light.hueId(), light.key().value()));
        List<Step> steps = new ArrayList<>();
        snapshot.lights().forEach((hueId, light) -> {
            if (group.lightIds().contains(hueId)) {
                steps.add(new Step(hueId, keys.getOrDefault(hueId, HueIds.of(hueId)), light));
            } else {
                LOG.debug("A light left {} since its snapshot and is skipped, light id {}", group.resource().path(),
                    HueIds.of(hueId));
            }
        });
        steps.sort(Comparator.comparing((Step step) -> step.light().dimmable()).thenComparing(Step::key));
        return steps;
    }

    /** One light to put back: the bridge's id, the key it answers to (or its opaque id) and what to restore. */
    private record Step(String hueId, String key, LightSnapshot light) {
    }
}
