package org.gregochr.home.music.library;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.media.MusicItem;
import org.gregochr.home.platform.core.media.ShareLink;
import org.gregochr.home.platform.core.text.DeviceText;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.ScalarNode;
import org.yaml.snakeyaml.nodes.Tag;

/** Reads one entry. An entry with any problem is not served. */
final class EntryParser {

    /** The longest name kept. */
    static final int NAME_LENGTH = 100;

    private static final Set<String> FIELDS = Set.of("name", "item", "link", "shuffle");
    private static final Set<String> ITEM_FIELDS = Set.of("provider", "type", "id");

    private final String key;
    private final int line;
    private final List<ListProblem> problems;

    private EntryParser(String key, int line, List<ListProblem> problems) {
        this.key = key;
        this.line = line;
        this.problems = problems;
    }

    /** The entry, or empty if something is wrong with it, which is added to {@code problems}. */
    static Optional<Entry> parse(String key, Node value, int line, List<ListProblem> problems) {
        return new EntryParser(key, line, problems).read(value);
    }

    private Optional<Entry> read(Node value) {
        if (!(value instanceof MappingNode map)) {
            add(line, ProblemReason.NOT_A_MAP);
            return Optional.empty();
        }
        int before = problems.size();
        Map<String, Nodes.Field> fields = new HashMap<>();
        Nodes.fields(map, FIELDS, key, problems).forEach(field -> fields.put(field.name(), field));
        String name = name(fields.get("name"));
        MusicItem item = item(fields.get("item"), fields.get("link"));
        Boolean shuffle = shuffle(fields.get("shuffle"), item);
        if (problems.size() > before) {
            return Optional.empty();
        }
        return Optional.of(new Entry(ResourceKey.of(key), name, item, shuffle));
    }

    private String name(Nodes.Field field) {
        // Text that is missing or is no text is cleaned to nothing.
        String text = field == null ? null : Nodes.text(field.value());
        String clean = DeviceText.sanitize(text, NAME_LENGTH).strip();
        if (clean.isEmpty()) {
            add(field == null ? line : field.line(), ProblemReason.NO_NAME);
        }
        return clean;
    }

    private MusicItem item(Nodes.Field item, Nodes.Field link) {
        if ((item == null) == (link == null)) {
            add(line, ProblemReason.ITEM_OR_LINK);
            return null;
        }
        return item == null ? fromLink(link) : fromItem(item);
    }

    private MusicItem fromLink(Nodes.Field link) {
        String text = Nodes.text(link.value());
        Optional<MusicItem> item = text == null ? Optional.empty() : ShareLink.parse(text).flatMap(ShareLink::item);
        if (item.isEmpty()) {
            add(link.line(), ProblemReason.UNSUPPORTED_LINK);
        }
        return item.orElse(null);
    }

    private MusicItem fromItem(Nodes.Field field) {
        if (!(field.value() instanceof MappingNode map)) {
            add(field.line(), ProblemReason.NOT_A_MAP);
            return null;
        }
        Map<String, Nodes.Field> parts = new HashMap<>();
        Nodes.fields(map, ITEM_FIELDS, key, problems).forEach(part -> parts.put(part.name(), part));
        Optional<MusicItem.Provider> provider = text(parts, "provider").flatMap(MusicItem.Provider::of);
        if (provider.isEmpty()) {
            add(field.line(), ProblemReason.UNKNOWN_PROVIDER);
            return null;
        }
        return typed(provider.get(), parts, field.line());
    }

    private MusicItem typed(MusicItem.Provider provider, Map<String, Nodes.Field> parts, int itemLine) {
        Optional<MusicItem.Type> type = text(parts, "type").flatMap(MusicItem.Type::of)
            .filter(provider::has);
        if (type.isEmpty()) {
            add(itemLine, ProblemReason.UNKNOWN_TYPE);
            return null;
        }
        String id = text(parts, "id").orElse("");
        if (!MusicItem.isId(provider, type.get(), id)) {
            add(itemLine, ProblemReason.BAD_ID);
            return null;
        }
        return new MusicItem(provider, type.get(), id);
    }

    private static Optional<String> text(Map<String, Nodes.Field> parts, String name) {
        return Optional.ofNullable(parts.get(name)).map(part -> Nodes.text(part.value()));
    }

    private Boolean shuffle(Nodes.Field field, MusicItem item) {
        if (field == null) {
            return null;
        }
        Boolean value = null;
        if (item != null && item.type() == MusicItem.Type.STATION) {
            add(field.line(), ProblemReason.SHUFFLE_ON_STATION);
        } else if (field.value() instanceof ScalarNode scalar && Tag.BOOL.equals(scalar.getTag())
                && ("true".equalsIgnoreCase(scalar.getValue()) || "false".equalsIgnoreCase(scalar.getValue()))) {
            value = Boolean.valueOf(scalar.getValue());
        } else {
            add(field.line(), ProblemReason.BAD_SHUFFLE);
        }
        return value;
    }

    private void add(int at, ProblemReason reason) {
        problems.add(ListProblem.of(at, key, reason));
    }
}
