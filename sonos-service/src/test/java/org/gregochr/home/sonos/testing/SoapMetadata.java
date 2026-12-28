package org.gregochr.home.sonos.testing;

import java.io.IOException;
import java.io.StringReader;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;

import org.w3c.dom.Document;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;

/** Reads the metadata of a SOAP request by parsing it, the request first and then the document in its argument. */
public final class SoapMetadata {

    private SoapMetadata() {
    }

    /**
     * The {@code dc:title} of the metadata an argument of a request holds.
     *
     * @param body the SOAP request
     * @param argument the argument's name
     * @return the title, as the speaker would read it
     * @throws IllegalStateException if the request or its metadata is not well formed
     */
    public static String title(String body, String argument) {
        return text(body, argument, "http://purl.org/dc/elements/1.1/", "title");
    }

    /**
     * The text of an element of the metadata an argument of a request holds.
     *
     * @param body the SOAP request
     * @param argument the argument's name
     * @param namespace the element's namespace
     * @param name the element's name
     * @return its text
     * @throws IllegalStateException if the request or its metadata is not well formed
     */
    public static String text(String body, String argument, String namespace, String name) {
        Document metadata = parse(parse(body).getElementsByTagName(argument).item(0).getTextContent());
        return metadata.getElementsByTagNameNS(namespace, name).item(0).getTextContent();
    }

    private static Document parse(String xml) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            return factory.newDocumentBuilder().parse(new InputSource(new StringReader(xml)));
        } catch (ParserConfigurationException | SAXException | IOException e) {
            throw new IllegalStateException("The XML is not well formed", e);
        }
    }
}
