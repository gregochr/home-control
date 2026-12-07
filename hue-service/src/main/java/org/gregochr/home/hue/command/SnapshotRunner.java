package org.gregochr.home.hue.command;

import org.gregochr.home.hue.bridge.BridgeClient;
import org.gregochr.home.hue.bridge.BridgeResult;
import org.gregochr.home.hue.bridge.Lights;
import org.gregochr.home.hue.catalogue.Catalogue;
import org.gregochr.home.hue.catalogue.CatalogueService;
import org.gregochr.home.hue.catalogue.Snapshot;
import org.gregochr.home.platform.core.command.ExecutionContext;
import org.gregochr.home.platform.core.command.Outcome;

import tools.jackson.databind.JsonNode;

/**
 * Runs {@code snapshot} (PLAN 6.6): one {@code GET /resource/light}, a group-class call at the limiter, then it keeps
 * what each light of the group is doing. It writes nothing to the bridge.
 */
final class SnapshotRunner {

    private final BridgeClient client;
    private final BridgeOutcomes outcomes;
    private final CatalogueService catalogue;

    SnapshotRunner(BridgeClient client, BridgeOutcomes outcomes, CatalogueService catalogue) {
        this.client = client;
        this.outcomes = outcomes;
        this.catalogue = catalogue;
    }

    Outcome.Executed run(ExecutionContext context, Catalogue.Group group) throws InterruptedException {
        BridgeResult<JsonNode> result = client.getType("light", context.deadline());
        Outcome.Executed settled = outcomes.settle(result);
        if (result instanceof BridgeResult.Ok<JsonNode>(JsonNode body)) {
            catalogue.snapshotTaken(group, Snapshot.of(context.clock().instant(), group.lightIds(),
                Lights.read(body)));
        }
        return settled;
    }
}
