package org.gregochr.home.sonos.relay;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.sonos.relay.Frames.Codec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Taking ICY metadata out and putting it back. */
class IcyTest {

    private static final class Taken implements IcyReader.Sink {

        private final ByteArrayOutputStream audio = new ByteArrayOutputStream();
        private final List<String> titles = new ArrayList<>();

        @Override
        public void audio(byte[] data, int from, int length) {
            audio.write(data, from, length);
        }

        @Override
        public void title(String title) {
            titles.add(title);
        }
    }

    private static Taken read(int interval, byte[] stream, int size) {
        Taken taken = new Taken();
        IcyReader reader = new IcyReader(interval, taken);
        for (byte[] part : Frames.chunks(stream, size)) {
            reader.feed(part, part.length);
        }
        return taken;
    }

    private static Taken title(String block) {
        return read(1, Frames.join(new byte[1], Frames.block(block)), 100);
    }

    @ParameterizedTest(name = "in parts of {0}")
    @ValueSource(ints = {1, 7, 100, 100_000})
    void theAudioComesOutWithoutTheBlocksHoweverItIsSplit(int size) {
        byte[] audio = Frames.audio(Codec.AAC, 1, 5);
        Taken taken = read(64, Frames.icy(audio, 64, "A - B"), size);
        assertThat(taken.audio.toByteArray()).isEqualTo(audio);
        assertThat(taken.titles).hasSize(audio.length / 64).containsOnly("A - B");
    }

    @Test
    void anEmptyBlockSaysNothingAndAnEmptyTitleSaysSo() {
        assertThat(title(null).titles).isEmpty();
        assertThat(title("StreamUrl='x';").titles).isEmpty();
        assertThat(title("StreamTitle='unfinished").titles).isEmpty();
        assertThat(title("StreamTitle='';").titles).containsExactly("");
    }

    @Test
    void withNoIntervalEverythingIsAudio() {
        byte[] audio = Frames.audio(Codec.AAC, 1, 2);
        assertThat(read(0, audio, 50).audio.toByteArray()).isEqualTo(audio);
    }

    @Test
    void onlyTheTitleIsPassedOnCleanedAndCut() {
        assertThat(title("StreamTitle=' It's\tfine\u0007 ';adw='1';").titles).containsExactly("It'sfine");
        assertThat(title("StreamTitle='" + "x".repeat(300) + "';").titles).containsExactly("x".repeat(200));
        String note = Character.toString(0x1F3B5);
        assertThat(title("StreamTitle='" + "x".repeat(199) + note + "';").titles).containsExactly("x".repeat(199));
    }

    @Test
    void aTitleThatIsNotUtf8IsReadAsLatin1() {
        byte[] block = new byte[33];
        block[0] = 2;
        byte[] text = "StreamTitle='Caf\u00e9';".getBytes(StandardCharsets.ISO_8859_1);
        System.arraycopy(text, 0, block, 1, text.length);
        assertThat(read(1, Frames.join(new byte[1], block), 100).titles).containsExactly("Caf\u00e9");
    }

    @Test
    void theWriterPutsATitleBackOnceAtItsOwnCountOfBytes() {
        byte[] audio = Frames.audio(Codec.AAC, 1, 5);
        IcyWriter writer = new IcyWriter(64);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] part : Frames.chunks(audio, 90)) {
            out.writeBytes(writer.wrap(part, "Caf\u00e9"));
        }
        Taken taken = read(64, out.toByteArray(), 1_000);
        assertThat(taken.audio.toByteArray()).isEqualTo(audio);
        assertThat(taken.titles).containsExactly("Caf\u00e9");
    }

    @Test
    void aBlockIsAsLongAsItsTextNeedsAndNoLonger() {
        // "StreamTitle='a';" is 16 bytes: one unit, with no padding after it.
        byte[] wrapped = new IcyWriter(1).wrap(new byte[1], "a");
        assertThat(wrapped).isEqualTo(Frames.join(new byte[1], new byte[] {1},
            "StreamTitle='a';".getBytes(StandardCharsets.US_ASCII)));
    }

    @Test
    void theWriterSendsAChangedTitleAndCannotBeBrokenByItsText() {
        IcyWriter writer = new IcyWriter(4);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(writer.wrap(new byte[4], ""));
        out.writeBytes(writer.wrap(new byte[4], "a';b"));
        out.writeBytes(writer.wrap(new byte[4], ""));
        assertThat(read(4, out.toByteArray(), 1_000).titles).containsExactly("a' ;b", "");
    }
}
