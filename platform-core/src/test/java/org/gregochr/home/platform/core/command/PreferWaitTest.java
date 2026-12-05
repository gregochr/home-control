package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PreferWaitTest {

    private static Optional<Duration> parse(String... headers) {
        return PreferWait.parse(Arrays.asList(headers));
    }

    @Test
    void noHeadersMeansNoWait() {
        assertThat(PreferWait.parse(null)).isEmpty();
        assertThat(PreferWait.parse(List.of())).isEmpty();
    }

    @Test
    void aSimpleWaitIsRead() {
        assertThat(parse("wait=5")).contains(Duration.ofSeconds(5));
    }

    @Test
    void theNameIsCaseInsensitive() {
        assertThat(parse("WAIT=3")).contains(Duration.ofSeconds(3));
        assertThat(parse("Wait=4")).contains(Duration.ofSeconds(4));
    }

    @Test
    void aQuotedValueIsRead() {
        assertThat(parse("wait=\"7\"")).contains(Duration.ofSeconds(7));
    }

    @Test
    void waitZeroMeansNoWait() {
        assertThat(parse("wait=0")).isEmpty();
    }

    @Test
    void waitZeroWinsOverALaterValueBecauseTheFirstValidOneCounts() {
        assertThat(parse("wait=0, wait=5")).isEmpty();
    }

    @Test
    void theValueIsCappedAtTenSeconds() {
        assertThat(parse("wait=10")).contains(Duration.ofSeconds(10));
        assertThat(parse("wait=11")).contains(Duration.ofSeconds(10));
        assertThat(parse("wait=999999999")).contains(Duration.ofSeconds(10));
    }

    @Test
    void theCapIsTenSeconds() {
        assertThat(PreferWait.MAX_WAIT).isEqualTo(Duration.ofSeconds(10));
    }

    @Test
    void aCommaListIsSearched() {
        assertThat(parse("respond-async, wait=6, handling=lenient")).contains(Duration.ofSeconds(6));
    }

    @Test
    void severalHeaderLinesAreSearchedInOrder() {
        assertThat(parse("respond-async", "wait=2")).contains(Duration.ofSeconds(2));
        assertThat(parse("wait=2", "wait=8")).contains(Duration.ofSeconds(2));
    }

    @Test
    void nullHeaderLinesAreSkipped() {
        assertThat(parse(null, "wait=2")).contains(Duration.ofSeconds(2));
    }

    @Test
    void parametersAfterTheValueAreIgnored() {
        assertThat(parse("wait=5; foo=bar")).contains(Duration.ofSeconds(5));
    }

    @Test
    void aCommaInsideQuotesDoesNotSplit() {
        assertThat(parse("handling=\"a,wait=3\", wait=4")).contains(Duration.ofSeconds(4));
    }

    @Test
    void aSemicolonInsideQuotesDoesNotCutTheValue() {
        assertThat(parse("wait=\"5;6\"")).isEmpty();
    }

    @Test
    void anInvalidValueIsIgnoredAndALaterValidOneIsUsed() {
        assertThat(parse("wait=abc, wait=3")).contains(Duration.ofSeconds(3));
    }

    @ParameterizedTest
    @ValueSource(strings = {"wait", "wait=", "wait=-1", "wait=1.5", "wait=abc", "wait= ", "wait=\"\"",
        "wait=1234567890", "waiting=5", "xwait=5", "=5", "", ",", "wait==5", "wait=5s", "wait=+5"})
    void invalidHeadersAreIgnored(String header) {
        assertThat(parse(header)).isEmpty();
    }

    @Test
    void whitespaceAroundTheNameAndValueIsAllowed() {
        assertThat(parse("  wait = 5 ")).contains(Duration.ofSeconds(5));
    }

    @Test
    void aSingleQuoteCharacterIsNotAQuotedValue() {
        assertThat(parse("wait=\"5")).isEmpty();
        assertThat(parse("wait=5\"")).isEmpty();
    }
}
