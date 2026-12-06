package org.gregochr.home.platform.web.endpoint;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;

/**
 * The body of a 202: the command's ID and its real status at that moment.
 *
 * @param commandId the command's ID
 * @param status {@code queued}, {@code running}, or an outcome when enqueue already settled it
 * @param noop true when a toggle pair cancelled out; left out otherwise
 */
@JsonPropertyOrder({"commandId", "status", "noop"})
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AcceptedBody(String commandId, String status, Boolean noop) {
}
