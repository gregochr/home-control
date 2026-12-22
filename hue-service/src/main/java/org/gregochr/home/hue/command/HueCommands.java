package org.gregochr.home.hue.command;

import org.gregochr.home.hue.catalogue.Catalogue;
import org.gregochr.home.hue.catalogue.CatalogueService;
import org.gregochr.home.hue.catalogue.HueKinds;
import org.gregochr.home.hue.catalogue.HueProblems;
import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.ResourceKind;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.CommandSpec;
import org.gregochr.home.platform.core.command.RampCommands;
import org.gregochr.home.platform.core.command.RampWindow;

import tools.jackson.databind.JsonNode;

/**
 * What every command endpoint does (STEP-3, "Commands and controllers"), so the controllers only pass the request
 * through:
 * <ol>
 *   <li>if the bridge is offline, or no catalogue exists yet, 503 {@code device-offline} <em>before</em> any lookup,
 *       so a client never takes an unreachable bridge for a bad name;
 *   <li>otherwise resolve the key through the current catalogue: unknown, unresolved or gone is 404, and a scene
 *       resolves to its group's resource;
 *   <li>check the body: 400 {@code invalid-request};
 *   <li>enqueue, which is 202 with the command's ID (the queues may still refuse with 429 or 503).
 * </ol>
 */
public final class HueCommands {

    private final CatalogueService catalogue;
    private final CommandQueues queues;
    private final RampWindow window;

    private final int brightnessStep;

    /**
     * Creates the dispatcher.
     *
     * @param catalogue the current catalogue and whether the bridge is online
     * @param queues the service's command queues
     * @param window what a ramp may ask of time
     * @param brightnessStep the step of a brightness command that names none, in percentage points
     */
    public HueCommands(CatalogueService catalogue, CommandQueues queues, RampWindow window, int brightnessStep) {
        this.brightnessStep = brightnessStep;
        this.catalogue = catalogue;
        this.queues = queues;
        this.window = window;
    }

    /**
     * Turns a room or zone on.
     *
     * @param kind {@code rooms} or {@code zones}
     * @param key the group's key
     * @param body the optional body {@code {transitionMs}}
     * @param clientId the caller's label
     * @return the command's ID
     */
    public CommandId on(String kind, String key, JsonNode body, String clientId) {
        ResourceId group = group(kind, key);
        return enqueue(group, new OnSpec(Validation.transition(body)), clientId);
    }

    /**
     * Turns a room or zone off.
     *
     * @param kind {@code rooms} or {@code zones}
     * @param key the group's key
     * @param body the optional body {@code {transitionMs}}
     * @param clientId the caller's label
     * @return the command's ID
     */
    public CommandId off(String kind, String key, JsonNode body, String clientId) {
        ResourceId group = group(kind, key);
        return enqueue(group, new OffSpec(Validation.transition(body)), clientId);
    }

    /**
     * Toggles a room or zone.
     *
     * @param kind {@code rooms} or {@code zones}
     * @param key the group's key
     * @param body the optional body {@code {transitionMs}}
     * @param clientId the caller's label
     * @return the command's ID
     */
    public CommandId toggle(String kind, String key, JsonNode body, String clientId) {
        ResourceId group = group(kind, key);
        return enqueue(group, new ToggleSpec(Validation.transition(body)), clientId);
    }

    /**
     * Steps a room's or zone's brightness up or down (STEP-10).
     *
     * @param kind {@code rooms} or {@code zones}
     * @param key the group's key
     * @param direction up or down
     * @param body the optional body {@code {step, transitionMs}}
     * @param clientId the caller's label
     * @return the command's ID
     */
    public CommandId brightness(String kind, String key, BrightnessStepSpec.Direction direction, JsonNode body,
            String clientId) {
        ResourceId group = group(kind, key);
        Validation.StepRequest request = Validation.brightnessStep(body);
        int amount = request.step() == null ? brightnessStep : request.step();
        return enqueue(group, new BrightnessStepSpec(direction, amount, request.transitionMs()), clientId);
    }

    /**
     * Sets any of on, brightness and mirek, with an optional fade, in one bridge call. A body with
     * {@code on:false} is an off command: it covers everything queued before it and never combines.
     *
     * @param kind {@code rooms} or {@code zones}
     * @param key the group's key
     * @param body the body
     * @param clientId the caller's label
     * @return the command's ID
     */
    public CommandId light(String kind, String key, JsonNode body, String clientId) {
        ResourceId group = group(kind, key);
        Validation.LightRequest request = Validation.light(body);
        CommandSpec spec = Boolean.FALSE.equals(request.on())
            ? new OffSpec(request.transitionMs())
            : new LightSpec(request.on(), request.brightness(), request.mirek(), request.transitionMs());
        return enqueue(group, spec, clientId);
    }

    /**
     * Recalls a scene, on the queue of the scene's group.
     *
     * @param sceneKey the scene's key
     * @param body the optional body {@code {transitionMs, brightness, mode}}
     * @param clientId the caller's label
     * @return the command's ID
     */
    public CommandId recall(String sceneKey, JsonNode body, String clientId) {
        Catalogue current = requireCatalogue();
        if (!ResourceKey.isValid(sceneKey)) {
            throw HueProblems.unknownResource();
        }
        Catalogue.SceneEntry scene = current.scene(ResourceKey.of(sceneKey))
            .orElseThrow(HueProblems::unknownResource);
        Validation.RecallRequest request = Validation.recall(body);
        return enqueue(scene.group(), new RecallSpec(scene.key(), request.mode(), request.brightness(),
            request.transitionMs()), clientId);
    }

    /**
     * Turns everything off, queued on {@code bridge/home}.
     *
     * @param body the optional body {@code {transitionMs}}
     * @param clientId the caller's label
     * @return the command's ID
     */
    public CommandId allOff(JsonNode body, String clientId) {
        requireCatalogue();
        return enqueue(HueKinds.HOME, new AllOffSpec(Validation.transition(body)), clientId);
    }

    /**
     * Remembers every light of a room or zone as it is now. The snapshot is taken when the command runs, after the
     * lighting commands queued before it.
     *
     * @param kind {@code rooms} or {@code zones}
     * @param key the group's key
     * @param clientId the caller's label
     * @return the command's ID
     */
    public CommandId snapshot(String kind, String key, String clientId) {
        ResourceId group = group(kind, key);
        return enqueue(group, new SnapshotSpec(), clientId);
    }

    /**
     * Fades a room or zone back to its snapshot. A group with no snapshot is not refused here: one may be queued
     * ahead of this command, so the command fails {@code no-snapshot} when it runs.
     *
     * @param kind {@code rooms} or {@code zones}
     * @param key the group's key
     * @param body {@code {transitionMs}} or {@code {positionMs, durationMs}}
     * @param clientId the caller's label
     * @return the command's ID
     */
    public CommandId restore(String kind, String key, JsonNode body, String clientId) {
        ResourceId group = group(kind, key);
        return enqueue(group, new RestoreSpec(Validation.restore(body)), clientId);
    }

    /**
     * Starts a ramp on a room or zone (STEP-9 2.1): a brightness, a colour temperature or both, moving along a named
     * curve. The command is accepted at once; its starter resolves {@code from} when it runs, and the queue installs
     * the ramp. A re-post of the same key and body while the ramp is queued or running is answered with the first
     * command.
     *
     * @param kind {@code rooms} or {@code zones}
     * @param key the group's key
     * @param body the body
     * @param clientId the caller's label
     * @return the command's ID
     */
    public CommandId ramp(String kind, String key, JsonNode body, String clientId) {
        ResourceId group = group(kind, key);
        return enqueue(group, new RampSpec(Validation.ramp(body, window)), clientId);
    }

    /**
     * Deletes the ramp on a room or zone, or only the one with a key. The bridge being offline, or the queue being
     * full, does not stop it: ending a ramp must always work.
     *
     * @param kind {@code rooms} or {@code zones}
     * @param key the group's key
     * @param rampKey the ramp's key, or null for any
     * @return what the delete did
     */
    public RampCommands.Cancellation deleteRamp(String kind, String key, String rampKey) {
        Catalogue current = catalogue.catalogue().orElseThrow(HueProblems::unknownResource);
        if (!ResourceKind.isValid(kind) || !ResourceKey.isValid(key)) {
            throw HueProblems.unknownResource();
        }
        ResourceId group = HueKinds.group(ResourceKind.of(kind), ResourceKey.of(key));
        current.group(group).orElseThrow(HueProblems::unknownResource);
        return RampCommands.cancel(queues, group, rampKey);
    }

    private ResourceId group(String kind, String key) {
        Catalogue current = requireCatalogue();
        if (!ResourceKind.isValid(kind) || !ResourceKey.isValid(key)) {
            throw HueProblems.unknownResource();
        }
        ResourceId resource = HueKinds.group(ResourceKind.of(kind), ResourceKey.of(key));
        current.group(resource).orElseThrow(HueProblems::unknownResource);
        return resource;
    }

    private Catalogue requireCatalogue() {
        if (!catalogue.ready()) {
            throw HueProblems.bridgeOffline();
        }
        return catalogue.catalogue().orElseThrow(HueProblems::bridgeOffline);
    }

    private CommandId enqueue(ResourceId resource, CommandSpec spec, String clientId) {
        return queues.enqueue(resource, spec, clientId);
    }
}
