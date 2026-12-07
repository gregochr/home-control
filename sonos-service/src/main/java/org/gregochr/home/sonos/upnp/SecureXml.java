package org.gregochr.home.sonos.upnp;

import java.io.StringReader;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import javax.xml.XMLConstants;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

/**
 * The only place a speaker's XML is parsed (STEP-4, "Secure XML"). Everything a speaker sends is untrusted: it can
 * be spoofed on the LAN, and it can nest further documents inside its text.
 *
 * <p>It uses StAX from {@link XMLInputFactory#newDefaultFactory()}, which is the JDK's own implementation and
 * cannot be swapped for another by a jar on the classpath (as {@code newInstance()} can). DTDs and external
 * entities are off, and any DOCTYPE or entity reference rejects the whole document, whether or not it declares
 * entities. StAX never processes XInclude, so an {@code include} element is only an element, and nothing it names
 * is fetched. Text is coalesced, so split character events cannot truncate a value. Depth and element count are
 * bounded, so a hostile document cannot make the parser work hard.
 *
 * <p>The factory is configured and the reader created in the same method, which is where FindSecBugs looks.
 */
public final class SecureXml {

    /** The deepest nesting accepted, root included. */
    public static final int MAX_DEPTH = 32;

    /** The most elements accepted in one document. */
    public static final int MAX_ELEMENTS = 10_000;

    private SecureXml() {
    }

    /**
     * Parses a document into a tree of elements.
     *
     * @param xml the document
     * @return its root element
     * @throws XmlRejectedException if the document has a DOCTYPE, is nested too deeply, has too many elements, or is
     *     not well-formed XML; its message never quotes the document
     */
    public static XmlNode parse(String xml) throws XmlRejectedException {
        Objects.requireNonNull(xml, "xml");
        XMLInputFactory factory = XMLInputFactory.newDefaultFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        factory.setProperty(XMLInputFactory.IS_REPLACING_ENTITY_REFERENCES, false);
        factory.setProperty(XMLInputFactory.IS_COALESCING, true);
        factory.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        try {
            XMLStreamReader reader = factory.createXMLStreamReader(new StringReader(xml));
            return build(reader);
        } catch (XMLStreamException e) {
            // The parser's message can quote the document, so it is neither kept nor logged.
            throw new XmlRejectedException(Rejection.MALFORMED);
        }
    }

    private static XmlNode build(XMLStreamReader reader) throws XMLStreamException, XmlRejectedException {
        Deque<Open> open = new ArrayDeque<>();
        XmlNode root = null;
        int elements = 0;
        while (reader.hasNext()) {
            switch (reader.next()) {
                case XMLStreamConstants.START_ELEMENT -> {
                    if (open.size() >= MAX_DEPTH) {
                        throw new XmlRejectedException(Rejection.TOO_DEEP);
                    }
                    elements++;
                    if (elements > MAX_ELEMENTS) {
                        throw new XmlRejectedException(Rejection.TOO_MANY_ELEMENTS);
                    }
                    open.push(Open.start(reader));
                }
                case XMLStreamConstants.CHARACTERS, XMLStreamConstants.CDATA, XMLStreamConstants.SPACE -> {
                    if (!open.isEmpty()) {
                        open.peek().text.append(reader.getText());
                    }
                }
                case XMLStreamConstants.END_ELEMENT -> {
                    XmlNode done = open.pop().finish();
                    if (open.isEmpty()) {
                        root = done;
                    } else {
                        open.peek().children.add(done);
                    }
                }
                case XMLStreamConstants.DTD, XMLStreamConstants.ENTITY_REFERENCE ->
                    throw new XmlRejectedException(Rejection.DTD);
                default -> {
                    // Comments, processing instructions and the document markers carry nothing we read.
                }
            }
        }
        return Objects.requireNonNull(root, "A parsed document always has a root element");
    }

    /** An element that has started and not yet ended. */
    private static final class Open {

        private final String name;
        private final Map<String, String> attributes;
        private final StringBuilder text = new StringBuilder();
        private final List<XmlNode> children = new ArrayList<>();

        private Open(String name, Map<String, String> attributes) {
            this.name = name;
            this.attributes = attributes;
        }

        static Open start(XMLStreamReader reader) {
            Map<String, String> attributes = new LinkedHashMap<>();
            for (int i = 0; i < reader.getAttributeCount(); i++) {
                attributes.putIfAbsent(reader.getAttributeLocalName(i), reader.getAttributeValue(i));
            }
            return new Open(reader.getLocalName(), attributes);
        }

        XmlNode finish() {
            String content = children.isEmpty() || !text.toString().isBlank() ? text.toString() : "";
            return new XmlNode(name, attributes, content, children);
        }
    }
}
