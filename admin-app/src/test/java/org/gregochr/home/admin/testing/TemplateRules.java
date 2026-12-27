package org.gregochr.home.admin.testing;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The rules every template must keep (STEP-8, "Template rules"): none can print unescaped text, run a script, load a
 * resource from outside, carry inline style, or let a tag write the start or the query of an address. Each rule is a
 * pattern with a name; {@link #violations} says which a text breaks.
 */
public final class TemplateRules {

    /**
     * The one form there is (STEP-12B section 5): the Music page's search, a GET to the app itself. It is taken out of
     * {@code music.mustache} once before the rules run, so a second one, another one or one elsewhere breaks a rule.
     */
    private static final String SEARCH_FORM = "<form method=\"get\" action=\"/music#search\" role=\"search\">";

    private static final String SEARCH_TEMPLATE = "music.mustache";

    private static final Map<String, Pattern> RULES = rules();

    private TemplateRules() {
    }

    private static Map<String, Pattern> rules() {
        return Map.ofEntries(
            Map.entry("triple mustache or ampersand tag (unescaped output)", Pattern.compile("\\{\\{\\{|\\{\\{&")),
            Map.entry("script element", Pattern.compile("<script", Pattern.CASE_INSENSITIVE)),
            Map.entry("svg element", Pattern.compile("<svg", Pattern.CASE_INSENSITIVE)),
            Map.entry("event handler attribute", Pattern.compile("\\son[a-z]+\\s*=", Pattern.CASE_INSENSITIVE)),
            Map.entry("style attribute", Pattern.compile("\\sstyle\\s*=", Pattern.CASE_INSENSITIVE)),
            Map.entry("form element", Pattern.compile("<form", Pattern.CASE_INSENSITIVE)),
            Map.entry("form override attribute",
                Pattern.compile("\\sform(?:action|method|enctype|target)\\s*=", Pattern.CASE_INSENSITIVE)),
            Map.entry("iframe element", Pattern.compile("<iframe", Pattern.CASE_INSENSITIVE)),
            Map.entry("http or https address (no external resource)",
                Pattern.compile("https?:", Pattern.CASE_INSENSITIVE)),
            Map.entry("attribute value that is not double-quoted",
                Pattern.compile("<[a-zA-Z][^>]*\\s[\\w:-]+=(?!\")")),
            Map.entry("href or src that does not start with a literal slash",
                Pattern.compile("\\s(?:href|src)\\s*=\\s*\"(?!/)", Pattern.CASE_INSENSITIVE)),
            Map.entry("query character next to a tag inside an address",
                Pattern.compile("\\s(?:href|src)\\s*=\\s*\"[^\"]*(?:\\}\\}[?&]|[?&]\\{\\{)",
                    Pattern.CASE_INSENSITIVE)));
    }

    /**
     * Names the rules a text breaks.
     *
     * @param text a template's text
     * @return the names of the rules it breaks, empty when it breaks none
     */
    public static List<String> violations(String text) {
        List<String> broken = new ArrayList<>();
        for (Map.Entry<String, Pattern> rule : RULES.entrySet()) {
            Matcher matcher = rule.getValue().matcher(text);
            if (matcher.find()) {
                broken.add(rule.getKey());
            }
        }
        return broken.stream().sorted().toList();
    }

    /**
     * Names the rules every template of a directory breaks.
     *
     * @param directory the templates' directory
     * @return one entry per breach, {@code <file>: <rule>}
     * @throws IOException if a file cannot be read
     */
    public static List<String> scan(Path directory) throws IOException {
        List<String> found = new ArrayList<>();
        try (Stream<Path> files = Files.list(directory)) {
            for (Path file : files.sorted().toList()) {
                String text = Files.readString(file, StandardCharsets.UTF_8);
                if (SEARCH_TEMPLATE.equals(file.getFileName().toString())) {
                    text = text.replaceFirst(Pattern.quote(SEARCH_FORM), "");
                }
                for (String rule : violations(text)) {
                    found.add(file.getFileName() + ": " + rule);
                }
            }
        }
        return found;
    }

    /**
     * Gives the names of all the rules.
     *
     * @return the names, sorted
     */
    public static List<String> names() {
        return RULES.keySet().stream().sorted().toList();
    }
}
