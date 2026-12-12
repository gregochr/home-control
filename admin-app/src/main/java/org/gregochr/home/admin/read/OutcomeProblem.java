package org.gregochr.home.admin.read;

/**
 * The problem of a failed outcome, as the service gave it. Every member the service left out is null.
 *
 * @param type the problem type, such as {@code urn:home-control:problem:device-offline}
 * @param title the short title
 * @param detail the longer, device-text description
 * @param reason the machine-readable cause inside the type
 * @param failedStep which step of a multi-step command failed
 */
public record OutcomeProblem(String type, String title, String detail, String reason, String failedStep) {
}
