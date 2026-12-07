package org.gregochr.home.sonos.upnp;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * One element of a parsed document. Names are local names: the prefix is dropped, so {@code dc:title} is
 * {@code title} and {@code upnp:class} is {@code class}. A hostile document that repeats a name under another
 * prefix gains nothing, because the first element with a name wins and every value is only a display hint.
 *
 * @param name the local name
 * @param attributes the attributes by local name
 * @param text the element's own text; empty for an element that holds only child elements
 * @param children the child elements, in document order
 */
public record XmlNode(String name, Map<String, String> attributes, String text, List<XmlNode> children) {

    /**
     * Copies the collections.
     *
     * @throws NullPointerException if a part is null
     */
    public XmlNode {
        attributes = Map.copyOf(attributes);
        children = List.copyOf(children);
    }

    @Override
    public String toString() {
        return "XmlNode[" + name + "]";
    }

    /**
     * Finds the first child with a name.
     *
     * @param childName the local name
     * @return the child, or empty
     */
    public Optional<XmlNode> child(String childName) {
        return children.stream().filter(child -> child.name.equals(childName)).findFirst();
    }

    /**
     * Finds every child with a name.
     *
     * @param childName the local name
     * @return the children, in document order
     */
    public List<XmlNode> children(String childName) {
        return children.stream().filter(child -> child.name.equals(childName)).toList();
    }

    /**
     * Follows a path of first children.
     *
     * @param path the local names, outermost first
     * @return the element at the end of the path, or empty if any step is missing
     */
    public Optional<XmlNode> descend(String... path) {
        Optional<XmlNode> current = Optional.of(this);
        for (String step : path) {
            current = current.flatMap(node -> node.child(step));
        }
        return current;
    }

    /**
     * Reads an attribute.
     *
     * @param attributeName the local name
     * @return its value, or empty
     */
    public Optional<String> attribute(String attributeName) {
        return Optional.ofNullable(attributes.get(attributeName));
    }

    /**
     * Reads the text of the first child with a name.
     *
     * @param childName the local name
     * @return the text, or empty if there is no such child
     */
    public Optional<String> childText(String childName) {
        return child(childName).map(XmlNode::text);
    }
}
