package org.gregochr.home.sonos.upnp;

import java.io.StringWriter;
import java.io.Writer;

import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamWriter;

import org.gregochr.home.platform.core.text.DeviceText;
import org.gregochr.home.sonos.device.SpeakerItem;
import org.gregochr.home.sonos.device.StreamTarget;

/**
 * Writes the DIDL-Lite metadata that goes with a URI, with an XML writer. The text is escaped once here; the
 * result becomes one SOAP argument, which the envelope writer escapes again, once per layer (PLAN 5.6).
 */
public final class DidlWriter {

    private static final String DIDL_NS = "urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/";
    private static final String DC_NS = "http://purl.org/dc/elements/1.1/";
    private static final String UPNP_NS = "urn:schemas-upnp-org:metadata-1-0/upnp/";
    private static final String RINCON_NS = "urn:schemas-rinconnetworks-com:metadata-1-0/";
    private static final String MP3_RADIO_PREFIX = "x-rincon-mp3radio:";

    private DidlWriter() {
    }

    /**
     * Writes a stream's metadata: one {@code item} (id {@code R:0/0/0}, parent {@code R:0/0}, restricted) with its
     * title cut to 200 characters, the class {@code object.item.audioItem.audioBroadcast}, a {@code res} whose
     * {@code protocolInfo} is {@code http-get:*:audio/mpeg:*} for an mp3radio URI and {@code http-get:*:*:*}
     * otherwise, and the {@code cdudn} descriptor other clients send with a plain stream, so the speaker shows the
     * title.
     *
     * @param stream the stream
     * @return the DIDL-Lite document, not yet escaped for a SOAP argument
     */
    public static String stream(StreamTarget stream) {
        StringWriter out = new StringWriter();
        write(stream, out);
        return out.toString();
    }

    /**
     * Writes the metadata of a music service's item: one {@code item} with the table's id and class, parent
     * {@code -1}, its title and the service's descriptor, and no {@code res}. An item even for a container.
     *
     * @param entry how the item is queued
     * @param title the title, possibly empty
     * @return the DIDL-Lite document, not yet escaped for a SOAP argument
     */
    static String item(SpeakerItem entry, String title) {
        return item(entry, title, null);
    }

    /**
     * As {@link #item(SpeakerItem, String)}, with a picture if there is one.
     *
     * @param entry how the item is told
     * @param title the title, possibly empty
     * @param artUri the picture, or null
     * @return the DIDL-Lite document, not yet escaped for a SOAP argument
     */
    static String item(SpeakerItem entry, String title, String artUri) {
        StringWriter out = new StringWriter();
        document(out, writer -> {
            writer.writeStartElement("item");
            writer.writeAttribute("id", entry.itemId());
            writer.writeAttribute("parentID", "-1");
            writer.writeAttribute("restricted", "true");
            element(writer, "dc", DC_NS, "title", DeviceText.sanitize(title, DidlParser.TEXT_LENGTH));
            element(writer, "upnp", UPNP_NS, "class", entry.upnpClass());
            if (artUri != null) {
                element(writer, "upnp", UPNP_NS, "albumArtURI", artUri);
            }
            descriptor(writer, entry.descriptor());
            writer.writeEndElement();
        });
        return out.toString();
    }

    /**
     * Writes the metadata that goes with a relay address: as a stream's, with the favourite's title and art, so the
     * speaker and the app show the station as before.
     *
     * @param title the favourite's title
     * @param artUri the favourite's art, or null
     * @param relayUri the relay address
     * @return the DIDL-Lite document, not yet escaped for a SOAP argument
     */
    static String relay(String title, String artUri, String relayUri) {
        StringWriter out = new StringWriter();
        write(title, artUri, relayUri, out);
        return out.toString();
    }

    /**
     * Writes the metadata to a writer.
     *
     * @param stream the stream
     * @param out where the XML goes
     */
    static void write(StreamTarget stream, Writer out) {
        write(stream.title(), null, stream.uri(), out);
    }

    /** The content of a document's root element. */
    @FunctionalInterface
    private interface Content {
        void write(XMLStreamWriter writer) throws XMLStreamException;
    }

    private static void write(String title, String artUri, String uri, Writer out) {
        document(out, writer -> {
            writer.writeStartElement("item");
            writer.writeAttribute("id", "R:0/0/0");
            writer.writeAttribute("parentID", "R:0/0");
            writer.writeAttribute("restricted", "true");
            element(writer, "dc", DC_NS, "title", DeviceText.sanitize(title, DidlParser.TEXT_LENGTH));
            element(writer, "upnp", UPNP_NS, "class", "object.item.audioItem.audioBroadcast");
            if (artUri != null) {
                element(writer, "upnp", UPNP_NS, "albumArtURI", artUri);
            }
            writer.writeStartElement("res");
            writer.writeAttribute("protocolInfo", protocolInfo(uri));
            writer.writeCharacters(uri);
            writer.writeEndElement();
            descriptor(writer, "SA_RINCON65031_");
            writer.writeEndElement();
        });
    }

    private static void document(Writer out, Content content) {
        try {
            XMLStreamWriter writer = XMLOutputFactory.newDefaultFactory().createXMLStreamWriter(out);
            writer.writeStartElement("DIDL-Lite");
            writer.writeDefaultNamespace(DIDL_NS);
            writer.writeNamespace("dc", DC_NS);
            writer.writeNamespace("upnp", UPNP_NS);
            writer.writeNamespace("r", RINCON_NS);
            content.write(writer);
            writer.writeEndElement();
            writer.flush();
        } catch (XMLStreamException e) {
            // Writing to a StringWriter cannot fail on I/O; a failure here is a bug in the caller.
            throw new IllegalStateException("The DIDL could not be written", e);
        }
    }

    private static void descriptor(XMLStreamWriter writer, String text) throws XMLStreamException {
        writer.writeStartElement("desc");
        writer.writeAttribute("id", "cdudn");
        writer.writeAttribute("nameSpace", RINCON_NS);
        writer.writeCharacters(text);
        writer.writeEndElement();
    }

    private static void element(XMLStreamWriter writer, String prefix, String namespace, String name, String text)
        throws XMLStreamException {
        writer.writeStartElement(prefix, name, namespace);
        writer.writeCharacters(text);
        writer.writeEndElement();
    }

    private static String protocolInfo(String uri) {
        return uri.startsWith(MP3_RADIO_PREFIX) ? "http-get:*:audio/mpeg:*" : "http-get:*:*:*";
    }
}
