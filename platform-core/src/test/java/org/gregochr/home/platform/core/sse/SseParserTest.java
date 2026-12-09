package org.gregochr.home.platform.core.sse;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

/** The server-sent events parser: lines, comments, ids, dispatch, line ends, split chunks and the size cap. */
class SseParserTest {

    private static final long CAP = 1_000;

    private final List<String> events = new ArrayList<>();
    private final List<Long> tooLarge = new ArrayList<>();

    private SseParser parser(long cap) {
        return new SseParser(cap, new SseParser.Sink() {
            @Override
            public void event(String id, String data) {
                events.add(id + "|" + data);
            }

            @Override
            public void tooLarge(long bytes) {
                tooLarge.add(bytes);
            }
        });
    }

    private SseParser commentParser(long cap, List<String> comments) {
        return new SseParser(cap, new SseParser.Sink() {
            @Override
            public void event(String id, String data) {
                events.add(id + "|" + data);
            }

            @Override
            public void tooLarge(long bytes) {
                tooLarge.add(bytes);
            }

            @Override
            public void comment(String text) {
                comments.add(text);
            }
        });
    }

    private static void feed(SseParser parser, String text) {
        parser.feed(ByteBuffer.wrap(text.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void anEventIsDispatchedAtTheBlankLine() {
        SseParser parser = parser(CAP);

        feed(parser, "data: one\n");
        assertThat(events).isEmpty();
        feed(parser, "\n");

        assertThat(events).containsExactly("null|one");
    }

    @Test
    void multiLineDataIsJoinedWithNewlines() {
        feed(parser(CAP), "data: [1,\ndata: 2]\n\n");

        assertThat(events).containsExactly("null|[1,\n2]");
    }

    @Test
    void aCommentIsIgnoredAndMakesNoEvent() {
        feed(parser(CAP), ": hi\n\n: more\ndata: x\n\n");

        assertThat(events).containsExactly("null|x");
    }

    @Test
    void theIdIsReportedAndKeptForLaterEvents() {
        feed(parser(CAP), "id: 17:0\ndata: a\n\ndata: b\n\nid: 18\ndata: c\n\n");

        assertThat(events).containsExactly("17:0|a", "17:0|b", "18|c");
    }

    @Test
    void crLfLineEndsParseTheSame() {
        feed(parser(CAP), ": hi\r\n\r\nid: 5\r\ndata: a\r\ndata: b\r\n\r\n");

        assertThat(events).containsExactly("5|a\nb");
    }

    @Test
    void aLoneCarriageReturnEndsALine() {
        feed(parser(CAP), "data: a\r\rdata: b\r\r");

        assertThat(events).containsExactly("null|a", "null|b");
    }

    @Test
    void aCrLfSplitBetweenTwoChunksIsOneLineEnd() {
        SseParser parser = parser(CAP);

        feed(parser, "data: a\r");
        feed(parser, "\n\r");
        feed(parser, "\ndata: b\r\n\r\n");

        assertThat(events).containsExactly("null|a", "null|b");
    }

    @Test
    void aLineFeedAfterACarriageReturnIsSwallowedOnlyOnce() {
        feed(parser(CAP), "data: a\r\n\n");

        assertThat(events).containsExactly("null|a");
    }

    @Test
    void aMultiByteCharacterSplitBetweenChunksSurvives() {
        SseParser parser = parser(CAP);
        byte[] bytes = "data: café\n\n".getBytes(StandardCharsets.UTF_8);
        int split = 11;

        parser.feed(ByteBuffer.wrap(bytes, 0, split));
        parser.feed(ByteBuffer.wrap(bytes, split, bytes.length - split));

        assertThat(events).containsExactly("null|café");
    }

    @Test
    void theSpaceAfterTheColonIsOptionalAndOnlyOneIsDropped() {
        feed(parser(CAP), "data:a\n\ndata:  b\n\n");

        assertThat(events).containsExactly("null|a", "null| b");
    }

    @Test
    void aFieldWithoutAColonHasAnEmptyValue() {
        feed(parser(CAP), "data\n\n");

        assertThat(events).containsExactly("null|");
    }

    @Test
    void otherFieldsAreIgnored() {
        feed(parser(CAP), "event: x\nretry: 100\nfoo: bar\ndata: a\n\n");

        assertThat(events).containsExactly("null|a");
    }

    @Test
    void blankLinesAloneMakeNoEvent() {
        feed(parser(CAP), "\n\n\r\n");

        assertThat(events).isEmpty();
        assertThat(tooLarge).isEmpty();
    }

    @Test
    void anEventAtTheCapIsKeptAndOneByteOverIsDroppedAndReportedBySize() {
        SseParser parser = parser(9);

        feed(parser, "data: abc\n\n");
        feed(parser, "data: abcd\n\n");

        assertThat(events).containsExactly("null|abc");
        assertThat(tooLarge).containsExactly(10L);
    }

    @Test
    void anEventSpreadOverLinesIsCappedOnItsWholeSize() {
        SseParser parser = parser(20);

        feed(parser, "data: aaaaaaaa\ndata: bbbbbbbb\ndata: cc\n\n");

        assertThat(events).isEmpty();
        assertThat(tooLarge).hasSize(1);
        assertThat(tooLarge.get(0)).isEqualTo(14 + 14 + 8);
    }

    @Test
    void theEventAfterADroppedOneParsesNormally() {
        SseParser parser = parser(9);

        feed(parser, "data: abcdefghij\n\ndata: ok\n\n");

        assertThat(tooLarge).hasSize(1);
        assertThat(events).containsExactly("null|ok");
    }

    @Test
    void aDroppedEventKeepsNothingOfItsLines() {
        SseParser parser = parser(12);

        feed(parser, "data: first\ndata: second\n\ndata: next\n\n");

        assertThat(events).containsExactly("null|next");
    }

    @Test
    void everyCommentLineIsReportedWithoutItsColonAndBetweenEventsToo() {
        List<String> comments = new ArrayList<>();

        feed(commentParser(CAP, comments), ": hi\n:\n\ndata: x\n: mid\n\n:last\n");

        assertThat(comments).containsExactly(" hi", "", " mid", "last");
        assertThat(events).containsExactly("null|x");
    }

    @Test
    void aCommentInsideAnEventBeingDroppedForSizeIsNotReported() {
        List<String> comments = new ArrayList<>();

        feed(commentParser(9, comments), "data: abcdefghij\n: hidden\n\n: shown\n");

        assertThat(comments).containsExactly(" shown");
        assertThat(tooLarge).hasSize(1);
    }

    @Test
    void commentBytesDoNotCountTowardsTheNextEventsSize() {
        SseParser parser = parser(20);

        for (int i = 0; i < 50; i++) {
            feed(parser, ": keep-alive heartbeat\n");
        }
        feed(parser, "data: small\n\n");

        assertThat(events).containsExactly("null|small");
        assertThat(tooLarge).isEmpty();
    }

    @Test
    void anEventOverTheCapIsStillRejectedAfterCommentsAndAfterCommentsInsideIt() {
        List<String> comments = new ArrayList<>();
        SseParser parser = commentParser(20, comments);

        feed(parser, ": a\n: b\ndata: aaaaaaaa\n: c\ndata: bbbbbbbb\n\n");
        feed(parser, ": d\ndata: ok\n\n");

        assertThat(tooLarge).containsExactly(28L);
        assertThat(events).containsExactly("null|ok");
        assertThat(comments).containsExactly(" a", " b", " c", " d");
    }

    @Test
    void anEventAtTheCapWithCommentsAroundItIsKept() {
        SseParser parser = parser(9);

        feed(parser, ": long heartbeat text\ndata: abc\n: more heartbeat text\n\n");

        assertThat(events).containsExactly("null|abc");
        assertThat(tooLarge).isEmpty();
    }

    @Test
    void aCommentLongerThanTheCapIsReportedCutToItAndMakesNoEventTooLarge() {
        List<String> comments = new ArrayList<>();
        SseParser parser = commentParser(9, comments);

        feed(parser, ":" + "x".repeat(100) + "\ndata: ok\n\n");

        assertThat(comments).containsExactly("x".repeat(9));
        assertThat(tooLarge).isEmpty();
        assertThat(events).containsExactly("null|ok");
    }

    @Test
    void aColonInsideAFieldIsNotACommentAndStillCounts() {
        SseParser parser = parser(9);

        feed(parser, "data: a:b:c:d\n\n");

        assertThat(events).isEmpty();
        assertThat(tooLarge).containsExactly(13L);
    }

    @Test
    void aSinkThatDoesNotOverrideCommentIgnoresCommentsAndStillGetsEvents() {
        feed(parser(CAP), ": ignored\ndata: x\n\n");

        assertThat(events).containsExactly("null|x");
    }

    @Test
    void theLastIdIsReusedByLaterEventsAndNeverResetByAnEventWithoutOne() {
        feed(parser(CAP), "id: 3-1\ndata: a\n\ndata: b\n\n: beat\n\ndata: c\n\n");

        assertThat(events).containsExactly("3-1|a", "3-1|b", "3-1|c");
    }
}
