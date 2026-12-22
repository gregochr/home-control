package org.gregochr.home.hue.command;

import java.util.Optional;

import org.gregochr.home.hue.bridge.BridgeClient;
import org.gregochr.home.hue.bridge.BridgeResult;
import org.gregochr.home.hue.catalogue.Catalogue;
import org.gregochr.home.hue.catalogue.CatalogueService;
import org.gregochr.home.hue.catalogue.HueProblems;
import org.gregochr.home.hue.catalogue.Lighting;
import org.gregochr.home.platform.core.command.ExecutionContext;
import org.gregochr.home.platform.core.command.Outcome;

import tools.jackson.databind.JsonNode;

/**
 * The commands of a room or zone that are one bridge call: a {@code grouped_light} PUT (on, off, toggle, light and
 * a brightness step) or a scene recall. After a success it clears the settling values of every group that overlaps
 * the one changed, because their state changes too (PLAN 6.2).
 */
final class GroupCalls {

    private final BridgeClient client;
    private final BridgeOutcomes outcomes;
    private final CatalogueService catalogue;

    GroupCalls(BridgeClient client, BridgeOutcomes outcomes, CatalogueService catalogue) {
        this.client = client;
        this.outcomes = outcomes;
        this.catalogue = catalogue;
    }

    /**
     * What a command ends with when it calls nothing: only a brightness step can (STEP-10). The executor asks before
     * it cancels any other group's ramp and before the limiter. The dimmable check reads the report, never
     * {@code desired}, which has no brightness after a recall or a step.
     */
    Optional<Outcome.Executed> withoutCall(HueSpec spec, Catalogue.Group group, ExecutionContext context) {
        if (!(spec instanceof BrightnessStepSpec step)) {
            return Optional.empty();
        }
        if (catalogue.noDimmableLights(group)) {
            return Optional.of(new Outcome.Failed(HueProblems.noDimmableLights()));
        }
        boolean off = Boolean.FALSE.equals(Lighting.from(context.before()).on());
        return off && step.direction() == BrightnessStepSpec.Direction.DOWN
            ? Optional.of(new Outcome.Succeeded(true, null))
            : Optional.empty();
    }

    /** Makes the command's one call. */
    Outcome.Executed run(HueSpec spec, Catalogue.Group group, Catalogue current, ExecutionContext context)
            throws InterruptedException {
        if (spec instanceof RecallSpec recall) {
            return recall(recall, group, current, context);
        }
        if (group.groupedLightId() == null) {
            return gone();
        }
        JsonNode body = spec instanceof BrightnessStepSpec step ? PutBodies.step(step, context.before())
            : PutBodies.groupedLight(spec, context.target());
        long since = outcomes.mark();
        return finish(client.putGroupedLight(group.groupedLightId(), body, context.runDeadline()), since, current,
            context);
    }

    private Outcome.Executed recall(RecallSpec spec, Catalogue.Group group, Catalogue current,
            ExecutionContext context) throws InterruptedException {
        Optional<Catalogue.SceneEntry> scene = current.scene(spec.scene());
        if (scene.isEmpty() || !scene.get().group().equals(group.resource())) {
            return gone();
        }
        long since = outcomes.mark();
        return finish(client.recallScene(scene.get().hueId(), PutBodies.recall(spec), context.runDeadline()), since,
            current, context);
    }

    private Outcome.Executed finish(BridgeResult<JsonNode> result, long since, Catalogue current,
            ExecutionContext context) {
        Outcome.Executed outcome = outcomes.settle(result, since);
        if (outcome instanceof Outcome.Succeeded) {
            current.overlap().of(context.resource()).forEach(context.ledger()::clearSettling);
        }
        return outcome;
    }

    /** The outcome of a command whose group or scene has left the bridge since it was accepted. */
    static Outcome.Executed gone() {
        return new Outcome.Failed(HueProblems.unknown("The group or scene is no longer on the bridge"));
    }
}
