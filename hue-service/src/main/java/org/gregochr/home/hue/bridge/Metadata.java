package org.gregochr.home.hue.bridge;

/**
 * A resource's {@code metadata} object; v1 reads only the name.
 *
 * @param name the name the owner gave it
 */
public record Metadata(String name) {
}
