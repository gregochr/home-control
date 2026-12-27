package org.gregochr.home.admin.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.samskivert.mustache.Mustache;
import com.samskivert.mustache.MustacheException;
import org.gregochr.home.admin.read.CommandsQuery;
import org.gregochr.home.admin.read.CommandsReads;
import org.gregochr.home.admin.read.DevicesReads;
import org.gregochr.home.admin.read.MusicHealth;
import org.gregochr.home.admin.read.MusicQuery;
import org.gregochr.home.admin.read.ServiceCommands;
import org.gregochr.home.admin.testing.Bodies;
import org.gregochr.home.admin.testing.Reads;
import org.gregochr.home.admin.testing.StubSourceConfig;
import org.gregochr.home.admin.view.CataloguePage;
import org.gregochr.home.admin.view.CommandRow;
import org.gregochr.home.admin.view.CommandSection;
import org.gregochr.home.admin.view.CommandsPage;
import org.gregochr.home.admin.view.DevicesPage;
import org.gregochr.home.admin.view.DiscoveryPage;
import org.gregochr.home.admin.view.DiscoverySection;
import org.gregochr.home.admin.view.MusicPage;
import org.gregochr.home.admin.view.PendingRow;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

/**
 * JMustache looks a name up through every enclosing context, so inside a loop a name the item lacks would silently
 * print the page's. Every item has names of its own, and this proves it: the body of each loop of the real templates
 * is rendered with its item alone, with the app's own compiler, and must not fail.
 */
@Tag("spring")
@ActiveProfiles("test")
@SpringBootTest
@Import(StubSourceConfig.class)
class LoopIsolationTest {

    private static final Path TEMPLATES = Path.of("src/main/resources/templates");

    @Autowired
    private Mustache.Compiler compiler;

    private static String allTemplates() throws IOException {
        StringBuilder text = new StringBuilder();
        try (var files = Files.list(TEMPLATES)) {
            for (Path file : files.sorted().toList()) {
                text.append(Files.readString(file, StandardCharsets.UTF_8)).append('\n');
            }
        }
        return text.toString();
    }

    private static List<String> bodiesOf(String loop) throws IOException {
        Matcher matcher = Pattern.compile("\\{\\{#" + loop + "\\}\\}(.*?)\\{\\{/" + loop + "\\}\\}", Pattern.DOTALL)
            .matcher(allTemplates());
        List<String> bodies = matcher.results().map(result -> result.group(1)).toList();
        assertThat(bodies).as("the template has a loop over " + loop).isNotEmpty();
        return bodies;
    }

    private void assertEachItemRendersAlone(String loop, List<?> items) throws IOException {
        assertThat(items).as("the page has items for " + loop).isNotEmpty();
        for (String body : bodiesOf(loop)) {
            for (Object item : items) {
                assertThat(compiler.compile(body).execute(item)).as(loop + " with " + item).isNotNull();
            }
        }
    }

    @Test
    void everyLoopRendersFromItsItemAlone() throws IOException {
        DevicesPage page = DevicesPage.of(Reads.allWell(), 15);
        DevicesReads missing = Reads.of("{\"resources\":{}}", "{}", "{\"resources\":{}}", "{}");
        DevicesPage withBanners = DevicesPage.of(new DevicesReads(Reads.missing("timeout"), missing.sonosCatalogue(),
            missing.hueState(), missing.hueCatalogue(), true, Reads.missing("timeout"), MusicHealth.NONE), 15);

        assertEachItemRendersAlone("banners", withBanners.banners());
        assertEachItemRendersAlone("stats", page.stats());
        assertEachItemRendersAlone("rooms", page.rooms());
        assertEachItemRendersAlone("groups", page.groups());
        assertEachItemRendersAlone("frame", List.of(page.frame()));
        assertEachItemRendersAlone("frameNav", page.frame().frameNav());
        assertEachItemRendersAlone("frameDots", page.frame().frameDots());
    }

    @Test
    void everyLoopOfTheDiscoveryPageRendersFromItsItemAlone() throws IOException {
        String catalogue = "{\"rooms\":[{\"key\":\"lounge\",\"id\":\"0123456789abcdef\",\"name\":\"Lounge\","
            + "\"pinned\":true}],\"households\":[{\"id\":\"00112233445566ff\",\"chosen\":true},"
            + "{\"id\":\"ffeeddccbbaa9988\"}],\"unresolved\":[{\"kind\":\"rooms\",\"id\":\"fedcba9876543210\","
            + "\"reason\":\"collision\"}]}";
        DiscoveryPage page = DiscoveryPage.of(Reads.of("{\"resources\":{}}", catalogue, "{\"resources\":{}}", "{}"));
        DiscoverySection section = page.sections().getFirst();

        assertEachItemRendersAlone("services", page.sections());
        assertEachItemRendersAlone("sectionRows", section.sectionRows());
        assertEachItemRendersAlone("sectionHouseholds", section.sectionHouseholds());
    }

    @Test
    void everyLoopOfTheCommandsPageRendersFromItsItemAlone() throws IOException {
        String id = "00000000-0000-4000-8000-0000000000a1";
        CommandsQuery query = CommandsQuery.parse("sonos", "", "deck", "rooms/lounge", id).orElseThrow();
        CommandsReads well = Reads.commands(query,
            Reads.sonosCommands(Bodies.SONOS_COMMANDS, Bodies.SONOS_STATE_WITH_STATUS),
            Reads.hueCommands(Bodies.HUE_COMMANDS, Bodies.HUE_STATE_WITH_STATUS),
            Reads.outcome(Bodies.tree(Bodies.SONOS_COMMANDS).get("commands").get(0).toString()));
        CommandsPage page = CommandsPage.of(well, 15);
        CommandsPage unfiltered = CommandsPage.of(Reads.commandsAllWell(CommandsQuery.NONE), 15);
        CommandsPage withBanners = CommandsPage.of(Reads.commands(CommandsQuery.NONE,
            new ServiceCommands<>(Reads.missing("timeout"), Reads.missing("timeout"), Reads.missing("timeout"),
                Reads.missing("timeout")), well.hue(), Reads.missing("not read")), 15);
        List<CommandSection> sections = unfiltered.sections();

        assertEachItemRendersAlone("banners", withBanners.banners());
        assertEachItemRendersAlone("serviceLinks", page.serviceLinks());
        assertEachItemRendersAlone("statusLinks", page.statusLinks());
        assertEachItemRendersAlone("activeFilters", page.activeFilters());
        assertEachItemRendersAlone("details", page.details());
        assertEachItemRendersAlone("detFacts", page.details().get(0).detFacts());
        assertEachItemRendersAlone("sections", sections);
        assertEachItemRendersAlone("secPending", sections.stream().flatMap(each -> each.secPending().stream())
            .toList());
        assertEachItemRendersAlone("pendCommand", sections.stream().flatMap(each -> each.secPending().stream())
            .map(PendingRow::pendCommand).toList());
        assertEachItemRendersAlone("secRows", sections.stream().flatMap(each -> each.secRows().stream()).toList());
        assertEachItemRendersAlone("rowClient", sections.stream().flatMap(each -> each.secRows().stream())
            .map(CommandRow::rowClient).toList());
        assertEachItemRendersAlone("rowResource", sections.stream().flatMap(each -> each.secRows().stream())
            .map(CommandRow::rowResource).toList());
        assertEachItemRendersAlone("rowDetail", sections.stream().flatMap(each -> each.secRows().stream())
            .map(CommandRow::rowDetail).toList());
        assertEachItemRendersAlone("cards", unfiltered.cards());
        assertEachItemRendersAlone("cardFacts", unfiltered.cards().stream()
            .flatMap(each -> each.cardFacts().stream()).toList());
        assertEachItemRendersAlone("frameNav", page.frame().frameNav());
    }

    @Test
    void everyLoopOfTheMusicPageRendersFromItsItemAlone() throws IOException {
        MusicQuery query = MusicQuery.parse(null, null, "x", null, text -> false);
        MusicPage page = MusicPage.of(Reads.music(query, """
            {"resources":{"library/home":{"reported":{"list":"stale","problems":[{"line":1,"reason":"empty"}]}}}}
            """, Bodies.MUSIC_CATALOGUE, Reads.search("""
            {"results":[{"item":{"provider":"apple-music","type":"album","id":"1"},"name":"A","artist":"B"}]}
            """)));
        MusicPage down = MusicPage.of(Reads.music(query, "[]", "[]", Reads.missing("timeout")));

        assertEachItemRendersAlone("banners", down.banners());
        assertEachItemRendersAlone("problems", page.problems());
        assertEachItemRendersAlone("entries", page.entries());
        assertEachItemRendersAlone("results", page.panel().results());
    }

    @Test
    void everyLoopOfTheCataloguePageRendersFromItsItemAlone() throws IOException {
        CataloguePage page = CataloguePage.of(Reads.allWell());
        DevicesReads missing = Reads.of("{\"resources\":{}}", "{}", "{\"resources\":{}}", "{}");
        CataloguePage withBanners = CataloguePage.of(new DevicesReads(Reads.missing("timeout"),
            Reads.missing("timeout"), missing.hueState(), Reads.missing("timeout"), true, Reads.missing("timeout"),
            MusicHealth.NONE));

        assertEachItemRendersAlone("banners", withBanners.banners());
        assertEachItemRendersAlone("favourites", page.favourites());
        assertEachItemRendersAlone("sceneGroups", page.sceneGroups());
        assertEachItemRendersAlone("groupScenes", page.sceneGroups().getFirst().groupScenes());
        assertEachItemRendersAlone("frame", List.of(page.frame()));
        assertEachItemRendersAlone("frameNav", page.frame().frameNav());
        assertEachItemRendersAlone("frameDots", page.frame().frameDots());
    }

    @Test
    void theRealCataloguePageUsesEveryLoopTheTestAboveChecks() throws IOException {
        String text = Files.readString(TEMPLATES.resolve("catalogue.mustache"), StandardCharsets.UTF_8);

        for (String loop : List.of("banners", "favourites", "sceneGroups", "groupScenes")) {
            assertThat(text).contains("{{#" + loop + "}}");
        }
        assertThat(allTemplates()).contains("{{#frameNav}}", "{{#frameDots}}");
    }

    @Test
    void theRealPageUsesEveryLoopThisTestChecks() throws IOException {
        String text = allTemplates();

        for (String loop : List.of("banners", "stats", "rooms", "groups", "frame", "frameNav", "frameDots")) {
            assertThat(text).contains("{{#" + loop + "}}");
        }
    }

    @Test
    void theRealCommandsPageUsesEveryLoopTheTestAboveChecks() throws IOException {
        String text = allTemplates();

        for (String loop : List.of("banners", "serviceLinks", "statusLinks", "activeFilters", "details", "detFacts",
                "sections", "secPending", "pendCommand", "secRows", "rowClient", "rowResource", "rowDetail", "cards",
                "cardFacts")) {
            assertThat(text).contains("{{#" + loop + "}}");
        }
    }

    @Test
    void theTestBitesAnItemThatLeansOnItsParentsName() {
        String leaky = "{{#rows}}{{name}}{{/rows}}";
        Map<String, Object> page = Map.of("name", "the page name", "rows", List.of(Map.of("id", "1")));

        // With the page around it, the lookup quietly finds the page's name: this is the danger.
        assertThat(compiler.compile(leaky).execute(page)).isEqualTo("the page name");
        // With the item alone, the same body fails, so the test above would catch it.
        assertThatThrownBy(() -> compiler.compile("{{name}}").execute(Map.of("id", "1")))
            .isInstanceOf(MustacheException.class);
    }
}
