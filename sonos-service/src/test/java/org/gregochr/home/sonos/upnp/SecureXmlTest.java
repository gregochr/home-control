package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLOutputFactory;

import org.gregochr.home.sonos.testing.Fixtures;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SecureXmlTest {

    private static final String CANARY_TEXT = "canary-contents-that-must-never-appear";

    @TempDir
    Path directory;

    private Path canary() throws Exception {
        Path file = directory.resolve("canary.txt");
        Files.writeString(file, CANARY_TEXT, StandardCharsets.UTF_8);
        return file;
    }

    private static Rejection rejection(String xml) {
        return org.junit.jupiter.api.Assertions.assertThrows(XmlRejectedException.class,
            () -> SecureXml.parse(xml)).rejection();
    }

    @Test
    void readsElementsAttributesAndTextWithPrefixesDropped() throws Exception {
        XmlNode root = SecureXml.parse("<a:root xmlns:a=\"urn:one\" xmlns:b=\"urn:two\" b:kind=\"x\" plain=\"y\">"
            + "<a:child>hello</a:child><b:child>second</b:child></a:root>");

        assertThat(root.name()).isEqualTo("root");
        assertThat(root.attribute("kind")).contains("x");
        assertThat(root.attribute("plain")).contains("y");
        assertThat(root.attribute("missing")).isEmpty();
        assertThat(root.childText("child")).contains("hello");
        assertThat(root.children("child")).extracting(XmlNode::text).containsExactly("hello", "second");
    }

    @Test
    void anElementThatHoldsChildrenDropsItsWhitespaceText() throws Exception {
        XmlNode root = SecureXml.parse("<r>\n  <a>  kept  </a>\n</r>");

        assertThat(root.text()).isEmpty();
        assertThat(root.child("a").orElseThrow().text()).isEqualTo("  kept  ");
    }

    @Test
    void anElementWithChildrenKeepsTextThatIsNotWhitespace() throws Exception {
        XmlNode root = SecureXml.parse("<r>words<a/></r>");

        assertThat(root.text()).isEqualTo("words");
    }

    @Test
    void textIsCoalescedSoSplitEventsCannotTruncateAValue() throws Exception {
        String longText = "x".repeat(40_000);
        XmlNode root = SecureXml.parse("<r>start &amp; <![CDATA[middle <b>]]> " + longText + " end</r>");

        assertThat(root.text()).isEqualTo("start & middle <b> " + longText + " end");
    }

    @Test
    void descendFollowsAPathAndStopsAtAMissingStep() throws Exception {
        XmlNode root = SecureXml.parse("<a><b><c>deep</c></b></a>");

        assertThat(root.descend("b", "c").orElseThrow().text()).isEqualTo("deep");
        assertThat(root.descend("b", "missing")).isEmpty();
        assertThat(root.descend()).contains(root);
    }

    @Test
    void theParsersAreTheJdksOwnImplementations() {
        assertThat(XMLInputFactory.newDefaultFactory().getClass().getModule().getName()).isEqualTo("java.xml");
        assertThat(XMLInputFactory.newDefaultFactory().getClass().getName())
            .isEqualTo("com.sun.xml.internal.stream.XMLInputFactoryImpl");
        assertThat(XMLOutputFactory.newDefaultFactory().getClass().getModule().getName()).isEqualTo("java.xml");
    }

    @Test
    void aDocumentThirtyTwoDeepIsAcceptedAndThirtyThreeIsNot() throws Exception {
        assertThat(SecureXml.parse("<e>".repeat(SecureXml.MAX_DEPTH) + "</e>".repeat(SecureXml.MAX_DEPTH)).name())
            .isEqualTo("e");

        assertThat(rejection("<e>".repeat(SecureXml.MAX_DEPTH + 1) + "</e>".repeat(SecureXml.MAX_DEPTH + 1)))
            .isEqualTo(Rejection.TOO_DEEP);
    }

    @Test
    void aDocumentOfTenThousandElementsIsAcceptedAndOneMoreIsNot() throws Exception {
        String atLimit = "<r>" + "<a/>".repeat(SecureXml.MAX_ELEMENTS - 1) + "</r>";
        String over = "<r>" + "<a/>".repeat(SecureXml.MAX_ELEMENTS) + "</r>";

        assertThat(SecureXml.parse(atLimit).children()).hasSize(SecureXml.MAX_ELEMENTS - 1);
        assertThat(rejection(over)).isEqualTo(Rejection.TOO_MANY_ELEMENTS);
    }

    @Test
    void whitespaceAndCommentsOutsideTheRootAreIgnored() throws Exception {
        XmlNode root = SecureXml.parse("<?xml version=\"1.0\"?>\n<!-- one -->\n<a>text</a>\n<!-- two -->\n");

        assertThat(root.name()).isEqualTo("a");
        assertThat(root.text()).isEqualTo("text");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "not xml", "<a><b></a>", "<a>", "<a/><b/>"})
    void aDocumentThatIsNotWellFormedIsRejectedAsMalformed(String xml) {
        assertThat(rejection(xml)).isEqualTo(Rejection.MALFORMED);
    }

    @Test
    void aNullDocumentIsAProgrammingError() {
        assertThatThrownBy(() -> SecureXml.parse(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void anExternalEntityIsRejectedAndNothingIsRead() throws Exception {
        String attack = Fixtures.attack("attacks/xxe-external-entity.xml", canary());

        assertThat(rejection(attack)).isEqualTo(Rejection.DTD);
    }

    @Test
    void aBillionLaughsExpansionIsRejectedAndNothingExpands() {
        assertThat(rejection(Fixtures.text("attacks/billion-laughs.xml"))).isEqualTo(Rejection.DTD);
    }

    @Test
    void aDoctypeWithNoEntitiesIsRejectedToo() {
        assertThat(rejection(Fixtures.text("attacks/doctype-no-entities.xml"))).isEqualTo(Rejection.DTD);
    }

    @Test
    void aBareEntityReferenceIsRejected() {
        assertThat(rejection("<r>&undeclared;</r>")).isIn(Rejection.DTD, Rejection.MALFORMED);
    }

    @Test
    void anXIncludeIsOnlyAnElementAndIsNotFollowed() throws Exception {
        XmlNode root = SecureXml.parse(Fixtures.attack("attacks/xinclude.xml", canary()));

        assertThat(root.children()).hasSize(1);
        assertThat(root.child("include").orElseThrow().text()).isEmpty();
        assertThat(root.toString()).doesNotContain(CANARY_TEXT);
    }

    @Test
    void theExceptionNeverQuotesTheDocument() throws Exception {
        String attack = Fixtures.attack("attacks/xxe-external-entity.xml", canary());

        XmlRejectedException thrown = org.junit.jupiter.api.Assertions.assertThrows(XmlRejectedException.class,
            () -> SecureXml.parse(attack));

        assertThat(thrown.getMessage()).isEqualTo("Document rejected: DTD");
        assertThat(thrown.getCause()).isNull();
    }

    @Test
    void anAttackIsAlsoRejectedInsideAnEscapedLayer() throws Exception {
        String attack = Fixtures.attack("attacks/xxe-external-entity.xml", canary());
        String propertySet = "<e:propertyset xmlns:e=\"urn:schemas-upnp-org:event-1-0\"><e:property><LastChange>"
            + org.gregochr.home.sonos.testing.SoapAnswers.escape(attack)
            + "</LastChange></e:property></e:propertyset>";

        String inner = PropertySetParser.parse(propertySet).get("LastChange");

        assertThat(rejection(inner)).isEqualTo(Rejection.DTD);
    }

    @Test
    void everyRejectionSaysHowACallReportsIt() {
        assertThat(Rejection.DTD.badReason()).isEqualTo(org.gregochr.home.sonos.device.BadReason.XML_REJECTED);
        assertThat(Rejection.TOO_DEEP.badReason()).isEqualTo(org.gregochr.home.sonos.device.BadReason.XML_REJECTED);
        assertThat(Rejection.TOO_MANY_ELEMENTS.badReason())
            .isEqualTo(org.gregochr.home.sonos.device.BadReason.XML_REJECTED);
        assertThat(Rejection.MALFORMED.badReason()).isEqualTo(org.gregochr.home.sonos.device.BadReason.UNPARSEABLE);
        assertThat(Rejection.UNEXPECTED_STRUCTURE.badReason())
            .isEqualTo(org.gregochr.home.sonos.device.BadReason.UNPARSEABLE);
    }
}
