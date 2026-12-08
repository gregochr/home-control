package org.gregochr.home.streamcompat;

import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * A tiny device service built on the real starter, so the adapter's stream loop can be tried against the framing the
 * platform actually writes. It lives outside {@code org.gregochr.home.deck} so the adapter's own component scan never
 * finds it.
 */
@SpringBootApplication
public class CompatApplication {
}
