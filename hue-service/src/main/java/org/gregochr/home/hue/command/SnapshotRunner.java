package org.gregochr.home.hue.command;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.gregochr.home.hue.bridge.BridgeClient;
import org.gregochr.home.hue.bridge.BridgeResult;
import org.gregochr.home.hue.bridge.Lights;
import org.gregochr.home.hue.catalogue.Catalogue;
import org.gregochr.home.hue.catalogue.CatalogueService;
import org.gregochr.home.hue.catalogue.HueIds;
import org.gregochr.home.hue.catalogue.Snapshot;
import org.gregochr.home.platform.core.command.ExecutionContext;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import tools.jackson.databind.JsonNode;

/**
 * Runs {@code snapshot} (PLAN 6.6): one {@code GET /resource/light}, a group-class call at the limiter, then it keeps
 * what each light of the group is doing. It writes nothing to the bridge. A light of the group that the read lacks,
 * could not be parsed or does not say whether it is on fails the command, {@code device-error} with
 * {@code failedStep: light/<key>}, and the group keeps its earlier snapshot: a partial snapshot would make a later
 * restore succeed while leaving lights as they are. When the read does not list a light of the group at all (as
 * opposed to listing it unreadably), the cache holds a light the bridge no longer has, so a reconciliation starts
 * to heal a lost delete event.
 */
final class SnapshotRunner {

    private static final Logger LOG = LoggerFactory.getLogger(SnapshotRunner.class);

    private final BridgeClient client;
    private final BridgeOutcomes outcomes;
    private final CatalogueService catalogue;

    SnapshotRunner(BridgeClient client, BridgeOutcomes outcomes, CatalogueService catalogue) {
        this.client = client;
        this.outcomes = outcomes;
        this.catalogue = catalogue;
    }

    Outcome.Executed run(ExecutionContext context, Catalogue current, Catalogue.Group group)
            throws InterruptedException {
        long since = outcomes.mark();
        BridgeResult<JsonNode> result = client.getType("light", context.runDeadline());
        Outcome.Executed settled = outcomes.settle(result, since);
        if (!(result instanceof BridgeResult.Ok<JsonNode>(JsonNode body))) {
            return settled;
        }
        Snapshot.Capture capture = Snapshot.capture(context.clock().instant(), group.lightIds(), Lights.read(body));
        if (!capture.complete()) {
            if (!listed(body).containsAll(group.lightIds())) {
                outcomes.cacheIsStale();
            }
            return unreadable(current, capture.unreadable());
        }
        catalogue.snapshotTaken(group, capture.snapshot());
        return settled;
    }

    /** The ids of every entry of the read, whether or not it could be parsed. */
    private static Set<String> listed(JsonNode body) {
        Set<String> ids = new HashSet<>();
        body.path("data").forEach(entry -> ids.add(entry.path("id").asString("")));
        return ids;
    }

    /** A snapshot that lacks a light is no use for a restore, so it is not kept and the earlier one stays. */
    private static Outcome.Failed unreadable(Catalogue current, List<String> hueIds) {
        Map<String, String> keys = new HashMap<>();
        current.lights().forEach(light -> keys.put(light.hueId(), light.key().value()));
        String first = hueIds.stream().map(id -> keys.getOrDefault(id, HueIds.of(id))).sorted().findFirst()
            .orElseThrow();
        LOG.warn("A snapshot was not kept: {} light(s) of the group could not be read", hueIds.size());
        return new Outcome.Failed(new Problem(ProblemType.DEVICE_ERROR, "Device error",
            "The bridge's answer did not describe every light of the group, so no snapshot was kept",
            Map.of("failedStep", "light/" + first)));
    }
}
