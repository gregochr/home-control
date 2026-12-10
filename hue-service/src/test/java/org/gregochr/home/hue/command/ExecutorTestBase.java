package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;


import org.gregochr.home.hue.bridge.FakeBridge;
import org.gregochr.home.hue.catalogue.Lighting;
import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;

/** A rig for the executor tests: the fake bridge, an online catalogue and the executor, run on the test's thread. */
abstract class ExecutorTestBase {

    protected static final Lighting ON = Lighting.ofOn(true);
    protected static final Lighting OFF = Lighting.ofOn(false);

    protected HueRig rig;

    @BeforeEach
    void start() throws Exception {
        rig = HueRig.running(TestPatience.SOCKET);
    }

    @AfterEach
    void stop() {
        if (rig != null) {
            rig.close();
        }
    }

    protected Outcome run(ResourceId resource, HueSpec spec, Object target) throws Exception {
        return DirectRuns.run(rig, resource, spec, null, target);
    }

    protected FakeBridge.Recorded onlyRequest() {
        assertThat(rig.kit.fake().requests()).hasSize(1);
        return rig.kit.fake().requests().get(0);
    }

    protected void putAnswers(FakeBridge.Reply... replies) {
        rig.kit.fake().enqueue(replies);
    }

    protected static Problem problem(Outcome outcome) {
        assertThat(outcome).isInstanceOf(Outcome.Failed.class);
        return ((Outcome.Failed) outcome).problem();
    }
}
