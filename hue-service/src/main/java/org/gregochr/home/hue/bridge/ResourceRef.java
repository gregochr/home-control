package org.gregochr.home.hue.bridge;

/**
 * A reference to another resource: its id and type.
 *
 * @param rid the resource's id
 * @param rtype the resource's type, such as {@code light} or {@code device}
 */
public record ResourceRef(String rid, String rtype) {
}
