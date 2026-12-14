package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.gregochr.home.sonos.testing.MdnsPacketBuilder;
import org.junit.jupiter.api.Test;

/** The cheap sort made before a packet is parsed: a response that holds the {@code _sonos} label in wire form. */
class MdnsSortingTest {

    private static final byte[] LABEL = {6, '_', 's', 'o', 'n', 'o', 's'};
    private static final int HEADER = 12;

    /** A response header of the given length of zero bytes, then the bytes. */
    private static byte[] response(byte[]... parts) {
        byte[] header = new byte[HEADER];
        header[2] = (byte) 0x84;
        return MdnsPacketBuilder.cat(header, MdnsPacketBuilder.cat(parts));
    }

    @Test
    void aSpeakersResponseIsWorthParsing() {
        assertThat(MdnsMessages.worthParsing(MdnsPacketBuilder.speaker())).isTrue();
    }

    @Test
    void theLabelRightAfterTheHeaderIsFound() {
        assertThat(MdnsMessages.worthParsing(response(LABEL))).isTrue();
    }

    @Test
    void theLabelAtTheVeryEndOfThePacketIsFoundAndOneByteShortIsNot() {
        byte[] atEnd = response(new byte[] {1, 2, 3}, LABEL);
        byte[] cut = Arrays.copyOf(atEnd, atEnd.length - 1);

        assertThat(MdnsMessages.worthParsing(atEnd)).isTrue();
        assertThat(MdnsMessages.worthParsing(cut)).isFalse();
    }

    @Test
    void theLabelIsFoundWhateverTheAsciiCaseOfItsLetters() {
        assertThat(MdnsMessages.worthParsing(response(new byte[] {6, '_', 'S', 'O', 'N', 'O', 'S'}))).isTrue();
        assertThat(MdnsMessages.worthParsing(response(new byte[] {6, '_', 's', 'O', 'n', 'O', 's'}))).isTrue();
    }

    @Test
    void theDottedTextAloneIsNotTheLabel() {
        byte[] dotted = "_sonos._tcp.local".getBytes(StandardCharsets.US_ASCII);

        assertThat(MdnsMessages.worthParsing(response(dotted))).isFalse();
    }

    @Test
    void theLabelWithAnotherLengthByteOrAnotherLetterIsNot() {
        assertThat(MdnsMessages.worthParsing(response(new byte[] {7, '_', 's', 'o', 'n', 'o', 's'}))).isFalse();
        assertThat(MdnsMessages.worthParsing(response(new byte[] {6, '_', 's', 'o', 'n', 'o', 'z'}))).isFalse();
        assertThat(MdnsMessages.worthParsing(response(new byte[] {6, '-', 's', 'o', 'n', 'o', 's'}))).isFalse();
    }

    @Test
    void aLetterJustBesideTheAsciiCapitalsIsNotFoldedOntoALabelLetter() {
        // '@' (just under 'A') and '[' (just over 'Z') must stay as they are.
        assertThat(MdnsMessages.worthParsing(response(new byte[] {6, '_', 's', 'o', 'n', 'o', '@'}))).isFalse();
        assertThat(MdnsMessages.worthParsing(response(new byte[] {6, '_', '{', 'o', 'n', 'o', 's'}))).isFalse();
        assertThat(MdnsMessages.worthParsing(response(new byte[] {6, '_', '[', 'o', 'n', 'o', 's'}))).isFalse();
    }

    @Test
    void aLabelThatLiesInsideTheHeaderDoesNotCount() {
        byte[] packet = new byte[HEADER + 3];
        System.arraycopy(LABEL, 0, packet, 4, LABEL.length);
        packet[2] = (byte) 0x84;

        assertThat(MdnsMessages.worthParsing(packet)).isFalse();
    }

    @Test
    void aQueryIsNotWorthParsingEvenWithTheLabel() {
        byte[] query = response(LABEL);
        query[2] = 0;

        assertThat(MdnsMessages.worthParsing(query)).isFalse();
    }

    @Test
    void aPacketShorterThanTheHeaderIsNotWorthParsing() {
        assertThat(MdnsMessages.worthParsing(new byte[0])).isFalse();
        assertThat(MdnsMessages.worthParsing(new byte[HEADER - 1])).isFalse();
    }

    @Test
    void aResponseOfJustTheHeaderHasNoLabel() {
        assertThat(MdnsMessages.worthParsing(response())).isFalse();
    }
}
