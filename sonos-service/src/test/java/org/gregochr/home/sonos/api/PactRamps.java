package org.gregochr.home.sonos.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.springframework.test.web.servlet.MockMvc;

/** The arrangement a provider state shares: a ramp that has been posted is waited for, then deleted. */
final class PactRamps {

    private PactRamps() {
    }

    /**
     * Waits until the ramp command is installed, then {@code DELETE}s the ramp.
     *
     * @param mvc the service
     * @param queues the service's queues
     * @param commandId the ramp command's id, as the service answered it
     * @param path the path of the ramp, which the delete is sent to
     * @throws Exception if the wait or the request fails
     */
    static void deleteOnceInstalled(MockMvc mvc, CommandQueues queues, String commandId, String path)
        throws Exception {
        CommandId command = CommandId.parse(commandId).orElseThrow();
        assertThat(queues.outcomes().awaitStarted(command, TestPatience.PATIENCE)
            .get(TestPatience.SECONDS, TimeUnit.SECONDS).installed()).isTrue();
        mvc.perform(delete(path)).andExpect(status().isOk());
    }
}
