package org.gregochr.home.admin;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.gregochr.home.admin.testing.TemplateRules;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Scans every template for what the page must never contain. The scan is shown to bite: each rule has a planted
 * sample in a temporary directory that the same scan reports, and a sample that breaks nothing that the scan passes.
 */
class TemplateRulesTest {

    private static final Path TEMPLATES = Path.of("src/main/resources/templates");

    @Test
    void everyTemplateOfTheAppKeepsEveryRule() throws IOException {
        assertThat(TemplateRules.scan(TEMPLATES)).isEmpty();
    }

    @Test
    void theScanSeesTheTemplatesOfTheApp() throws IOException {
        try (var files = Files.list(TEMPLATES)) {
            assertThat(files.map(file -> file.getFileName().toString()).sorted().toList())
                .containsExactly("bad-request.mustache", "catalogue.mustache", "commands.mustache", "devices.mustache",
                    "discovery.mustache", "foot.mustache", "head.mustache", "music.mustache");
        }
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
        triple mustache|<p>{{{name}}}</p>|triple mustache or ampersand tag (unescaped output)
        ampersand tag|<p>{{&name}}</p>|triple mustache or ampersand tag (unescaped output)
        script|<script>x()</script>|script element
        upper case script|<SCRIPT src="/a.js"></SCRIPT>|script element
        svg|<svg></svg>|svg element
        event handler|<a href="/" onclick="x()">a</a>|event handler attribute
        style attribute|<p style="color: red">a</p>|style attribute
        form|<form action="/x"></form>|form element
        post form|<form method="post" action="/music#search" role="search"></form>|form element
        form without the fragment|<form method="get" action="/music" role="search"></form>|form element
        form to elsewhere|<form method="get" action="/elsewhere" role="search"></form>|form element
        second form|<form method="get" action="/music#search" role="search"></form><form></form>|form element
        form attribute of a button|<button formaction="/x">a</button>|form override attribute
        form method of a button|<input formmethod="post">|form override attribute
        iframe|<iframe src="/x"></iframe>|iframe element
        http address|<img src="/a.png"> http://example.com|http or https address (no external resource)
        https address|<link href="https://example.com/a.css">|http or https address (no external resource)
        unquoted value|<p class=big>a</p>|attribute value that is not double-quoted
        single quoted value|<p class='big'>a</p>|attribute value that is not double-quoted
        tag as value|<p class={{x}}>a</p>|attribute value that is not double-quoted
        href starting with a tag|<a href="{{target}}">a</a>|href or src that does not start with a literal slash
        src starting with text|<img src="a.png">|href or src that does not start with a literal slash
        href to an anchor|<a href="#top">a</a>|href or src that does not start with a literal slash
        query after a tag|<a href="/x{{page}}?a=1">a</a>|query character next to a tag inside an address
        query before a tag|<a href="/x?{{v}}">a</a>|query character next to a tag inside an address
        ampersand before a tag|<a href="/x&{{v}}">a</a>|query character next to a tag inside an address
        ampersand after a tag|<a href="/{{v}}&a=1">a</a>|query character next to a tag inside an address
        """)
    void eachRuleBitesOnAPlantedSample(String label, String sample, String rule, @TempDir Path dir)
            throws IOException {
        Files.writeString(dir.resolve("planted.mustache"), sample);

        assertThat(TemplateRules.scan(dir)).as(label).contains("planted.mustache: " + rule);
        assertThat(TemplateRules.violations(sample)).contains(rule);
    }

    @Test
    void everyRuleHasAPlantedSampleAbove() {
        assertThat(TemplateRules.names()).hasSize(12);
    }

    private static final String THE_FORM = "<form method=\"get\" action=\"/music#search\" role=\"search\">";

    @Test
    void theOneSearchFormOfTheMusicPageIsAllowedOnceAndNowhereElse(@TempDir Path dir) throws IOException {
        Files.writeString(dir.resolve("music.mustache"), "<p>a</p>" + THE_FORM + "</form>");
        assertThat(TemplateRules.scan(dir)).isEmpty();

        Files.writeString(dir.resolve("music.mustache"), THE_FORM + "</form>" + THE_FORM + "</form>");
        assertThat(TemplateRules.scan(dir)).containsExactly("music.mustache: form element");

        Files.writeString(dir.resolve("music.mustache"), "<p>a</p>");
        Files.writeString(dir.resolve("other.mustache"), THE_FORM + "</form>");
        assertThat(TemplateRules.scan(dir)).containsExactly("other.mustache: form element");
    }

    @Test
    void theAppHasExactlyThatForm() throws IOException {
        StringBuilder all = new StringBuilder();
        try (var files = Files.list(TEMPLATES)) {
            for (Path file : files.sorted().toList()) {
                all.append(Files.readString(file));
            }
        }

        assertThat(all.toString().split("<form", -1)).hasSize(2);
        assertThat(Files.readString(TEMPLATES.resolve("music.mustache"))).containsOnlyOnce(THE_FORM);
    }

    @Test
    void aTemplateThatBreaksNoRulePasses(@TempDir Path dir) throws IOException {
        Files.writeString(dir.resolve("fine.mustache"), """
            <!DOCTYPE html>
            <html lang="en"><head><meta http-equiv="refresh" content="{{seconds}}">
            <link rel="stylesheet" href="/static/admin.css"></head>
            <body><a href="/{{path}}" aria-current="page">{{text}}</a>
            <meter min="0" max="100" value="{{level}}">{{label}}</meter></body></html>
            """);

        assertThat(TemplateRules.scan(dir)).isEmpty();
    }

    @Test
    void aBreachIsReportedWithItsFileName(@TempDir Path dir) throws IOException {
        Files.writeString(dir.resolve("a.mustache"), "<p>ok</p>");
        Files.writeString(dir.resolve("b.mustache"), "<p style=\"x\">{{{y}}}</p>");

        List<String> found = TemplateRules.scan(dir);

        assertThat(found).containsExactly("b.mustache: style attribute",
            "b.mustache: triple mustache or ampersand tag (unescaped output)");
    }
}
