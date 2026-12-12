package org.gregochr.home.admin.view;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** The addresses of the Commands page: built in Java, in a fixed order, with every value encoded. */
class LinksTest {

    @Test
    void aPageWithNothingAskedForIsTheBarePath() {
        assertThat(Links.commands("", "", "", "", "")).isEqualTo("commands");
    }

    @Test
    void everyParameterIsWrittenInAFixedOrder() {
        assertThat(Links.commands("hue", "failed", "deck", "rooms/lounge",
            "00000000-0000-4000-8000-0000000000a1")).isEqualTo("commands?service=hue&status=failed&client=deck"
            + "&resource=rooms%2Flounge&id=00000000-0000-4000-8000-0000000000a1");
    }

    @Test
    void anEmptyParameterIsLeftOutAndTheSeparatorsStayRight() {
        assertThat(Links.commands("", "failed", "", "", "")).isEqualTo("commands?status=failed");
        assertThat(Links.commands("sonos", "", "deck", "", "")).isEqualTo("commands?service=sonos&client=deck");
        assertThat(Links.commands("", "", "", "bridge/home", "")).isEqualTo("commands?resource=bridge%2Fhome");
    }

    @Test
    void aValueCannotChangeTheShapeOfTheAddress() {
        assertThat(Links.commands("", "", "a&b=c", "x y#z", ""))
            .isEqualTo("commands?client=a%26b%3Dc&resource=x+y%23z");
    }

    @Test
    void anAddressNeverStartsWithASlashSoTheTemplateWritesTheStart() {
        assertThat(Links.commands("hue", "", "", "", "")).doesNotStartWith("/");
        assertThat(Links.COMMANDS_PATH).isEqualTo("commands");
    }
}
