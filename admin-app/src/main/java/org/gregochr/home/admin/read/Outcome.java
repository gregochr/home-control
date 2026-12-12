package org.gregochr.home.admin.read;

/**
 * One command's outcome as {@code GET /v1/commands} and {@code GET /v1/commands/{id}} give it. Every member the
 * service left out, or sent as another type, is null. The times are the services' own text, never parsed.
 *
 * @param commandId the command's id
 * @param command the command's name, such as {@code on}
 * @param status the status as given, even one this app does not know
 * @param resource the resource path, such as {@code rooms/lounge}; only the listing has it
 * @param clientId the caller's {@code X-Client-Id} label
 * @param enqueuedAt when it was accepted
 * @param startedAt when it started
 * @param finishedAt when it ended
 * @param intoCommandId the command that carries the effect of a merged or superseded one
 * @param problem the problem of a failed command, or null
 */
public record Outcome(String commandId, String command, String status, String resource, String clientId,
        String enqueuedAt, String startedAt, String finishedAt, String intoCommandId, OutcomeProblem problem) {
}
