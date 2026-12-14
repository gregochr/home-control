package org.gregochr.home.sonos.testing;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import com.sun.management.HotSpotDiagnosticMXBean;
import org.gregochr.home.platform.core.testing.Eventually;

/**
 * Waits for the discovery rounds of the JVM to end. A round runs on its own virtual thread and outlives the close of
 * the link that started it (by design: it ends at its own window), so a test that starts a link and closes it at
 * once leaves a round that logs into whichever test is running next. The rounds are found by their thread names in a
 * thread dump, which lists virtual threads, so no seam is needed in the code under test.
 */
public final class DiscoveryRounds {

    private static final List<String> NAMES = List.of("\"sonos-ssdp-round\"", "\"sonos-mdns-round\"");

    private DiscoveryRounds() {
    }

    /** Returns once no discovery round is running; fails with the default patience if one still is. */
    public static void awaitNone() {
        Eventually.await("the discovery rounds to end", () -> !running());
    }

    /**
     * Whether a discovery round thread exists now.
     *
     * @return true if one does
     */
    public static boolean running() {
        try {
            Path dump = Files.createTempFile("rounds", ".json");
            Files.delete(dump);
            try {
                ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean.class)
                    .dumpThreads(dump.toString(), HotSpotDiagnosticMXBean.ThreadDumpFormat.JSON);
                String text = Files.readString(dump, StandardCharsets.UTF_8);
                return NAMES.stream().anyMatch(name -> text.contains("\"name\": " + name)
                    || text.contains("\"name\":" + name));
            } finally {
                Files.deleteIfExists(dump);
            }
        } catch (IOException e) {
            throw new IllegalStateException("The thread dump could not be taken: " + e.getMessage(), e);
        }
    }
}
