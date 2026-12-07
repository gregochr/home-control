package org.gregochr.home.sonos.upnp;

import java.io.StringWriter;
import java.io.Writer;
import java.util.List;

import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamWriter;

/**
 * Writes a SOAP request with an XML writer, so every value is escaped exactly once and no XML is ever built by
 * joining strings. Arguments go out in the order given, which is the action's declared order.
 */
public final class SoapEnvelopeWriter {

    private static final String ENVELOPE_NS = "http://schemas.xmlsoap.org/soap/envelope/";
    private static final String ENCODING_NS = "http://schemas.xmlsoap.org/soap/encoding/";

    private SoapEnvelopeWriter() {
    }

    /** Writes text so that a carriage return survives: a raw one would be read back as a line feed. */
    private static void writeText(XMLStreamWriter writer, String text) throws XMLStreamException {
        int start = 0;
        for (int at = text.indexOf('\r'); at >= 0; at = text.indexOf('\r', start)) {
            writer.writeCharacters(text.substring(start, at));
            writer.writeEntityRef("#13");
            start = at + 1;
        }
        writer.writeCharacters(text.substring(start));
    }

    /**
     * Writes the envelope for one action.
     *
     * @param action the action
     * @param args its arguments, in declared order
     * @return the request body
     */
    public static String write(Action action, List<SoapArg> args) {
        StringWriter out = new StringWriter();
        write(action, args, out);
        return out.toString();
    }

    /**
     * Writes the envelope to a writer.
     *
     * @param action the action
     * @param args the arguments, in order
     * @param out where the XML goes
     */
    static void write(Action action, List<SoapArg> args, Writer out) {
        try {
            XMLStreamWriter writer = XMLOutputFactory.newDefaultFactory().createXMLStreamWriter(out);
            writer.writeStartElement("s", "Envelope", ENVELOPE_NS);
            writer.writeNamespace("s", ENVELOPE_NS);
            writer.writeAttribute("s", ENVELOPE_NS, "encodingStyle", ENCODING_NS);
            writer.writeStartElement("s", "Body", ENVELOPE_NS);
            writer.writeStartElement("u", action.soapName(), action.service().urn());
            writer.writeNamespace("u", action.service().urn());
            for (SoapArg arg : args) {
                writer.writeStartElement(arg.name());
                writeText(writer, arg.value());
                writer.writeEndElement();
            }
            writer.writeEndElement();
            writer.writeEndElement();
            writer.writeEndElement();
            writer.flush();
        } catch (XMLStreamException e) {
            // Writing to a StringWriter cannot fail on I/O; a failure here is a malformed name, a bug in the caller.
            throw new IllegalStateException("The SOAP envelope could not be written", e);
        }
    }
}
