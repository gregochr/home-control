package org.gregochr.home.music.library;

import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.gregochr.home.platform.core.ResourceKey;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.error.Mark;
import org.yaml.snakeyaml.error.MarkedYAMLException;
import org.yaml.snakeyaml.events.AliasEvent;
import org.yaml.snakeyaml.events.CollectionEndEvent;
import org.yaml.snakeyaml.events.CollectionStartEvent;
import org.yaml.snakeyaml.events.DocumentStartEvent;
import org.yaml.snakeyaml.events.Event;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.NodeTuple;
import org.yaml.snakeyaml.nodes.ScalarNode;
import org.yaml.snakeyaml.nodes.Tag;

/**
 * Reads the bytes of the list file into entries and problems, with SnakeYAML's {@code compose} into nodes and never
 * objects, which gives every mistake its line and keeps a numeric id as text (docs/STEP-12B.md section 4). It never
 * throws: whatever is wrong with the file is a problem.
 */
final class ListParser {

    /** The most entries the list holds. */
    static final int MAX_ENTRIES = 200;

    /** The deepest nesting accepted. */
    static final int MAX_DEPTH = 10;

    private static final String ENTRIES = "entries";

    private ListParser() {
    }

    static ParsedList parse(byte[] content) {
        String text;
        try {
            text = decode(content);
        } catch (CharacterCodingException e) {
            return ParsedList.failed(ListProblem.file(ProblemReason.NOT_UTF8));
        }
        Node root;
        try {
            Optional<ListProblem> refused = refusal(text);
            if (refused.isPresent()) {
                return ParsedList.failed(refused.get());
            }
            root = yaml().compose(new StringReader(text));
        } catch (MarkedYAMLException e) {
            Mark mark = e.getProblemMark();
            Integer line = mark == null ? null : mark.getLine() + 1;
            return ParsedList.failed(ListProblem.of(line, null, ProblemReason.NOT_YAML));
        } catch (RuntimeException e) {
            // SnakeYAML lets some mistakes out as other exceptions, a NumberFormatException for an escape such as
            // \UFFFFFFFF among them. Only its own calls are inside this: whatever it throws, the file is wrong.
            return ParsedList.failed(ListProblem.file(ProblemReason.NOT_YAML));
        }
        return document(root);
    }

    private static String decode(byte[] content) throws CharacterCodingException {
        String text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(content)).toString();
        return text.startsWith("\uFEFF") ? text.substring(1) : text;
    }

    private static Yaml yaml() {
        LoaderOptions options = new LoaderOptions();
        options.setNestingDepthLimit(MAX_DEPTH + 1);
        return new Yaml(options);
    }

    /** What the stream of events refuses before anything is composed: aliases, depth and a second document. */
    private static Optional<ListProblem> refusal(String text) {
        int depth = 0;
        int documents = 0;
        for (Event event : yaml().parse(new StringReader(text))) {
            int line = event.getStartMark() == null ? 1 : event.getStartMark().getLine() + 1;
            if (event instanceof AliasEvent) {
                return Optional.of(ListProblem.of(line, null, ProblemReason.ALIAS));
            }
            if (event instanceof DocumentStartEvent && ++documents > 1) {
                return Optional.of(ListProblem.of(line, null, ProblemReason.MULTIPLE_DOCUMENTS));
            }
            if (event instanceof CollectionStartEvent && ++depth > MAX_DEPTH) {
                return Optional.of(ListProblem.of(line, null, ProblemReason.TOO_DEEP));
            }
            if (event instanceof CollectionEndEvent) {
                depth--;
            }
        }
        return Optional.empty();
    }

    private static ParsedList document(Node root) {
        if (root == null) {
            return ParsedList.failed(ListProblem.file(ProblemReason.EMPTY));
        }
        if (!(root instanceof MappingNode map)) {
            return ParsedList.failed(ListProblem.of(Nodes.line(root), null, ProblemReason.NO_ENTRIES));
        }
        List<ListProblem> problems = new ArrayList<>();
        Optional<Nodes.Field> entries = Nodes.fields(map, Set.of(ENTRIES), null, problems).stream().findFirst();
        if (entries.isEmpty() || isNull(entries.get().value())) {
            problems.add(ListProblem.of(Nodes.line(root), null, ProblemReason.NO_ENTRIES));
            return new ParsedList(List.of(), problems);
        }
        if (!(entries.get().value() instanceof MappingNode listed)) {
            problems.add(ListProblem.of(entries.get().line(), null, ProblemReason.ENTRIES_NOT_A_MAP));
            return new ParsedList(List.of(), problems);
        }
        return new ParsedList(entries(listed, problems), problems);
    }

    private static boolean isNull(Node node) {
        return node instanceof ScalarNode scalar && Tag.NULL.equals(scalar.getTag());
    }

    private static List<Entry> entries(MappingNode listed, List<ListProblem> problems) {
        List<NodeTuple> tuples = listed.getValue();
        if (tuples.size() > MAX_ENTRIES) {
            problems.add(ListProblem.of(Nodes.line(tuples.get(MAX_ENTRIES).getKeyNode()), null,
                ProblemReason.TOO_MANY_ENTRIES));
        }
        Set<String> repeated = repeatedKeys(tuples);
        List<Entry> entries = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (NodeTuple tuple : tuples.subList(0, Math.min(tuples.size(), MAX_ENTRIES))) {
            String key = Nodes.text(tuple.getKeyNode());
            int line = Nodes.line(tuple.getKeyNode());
            if (!ResourceKey.isValid(key)) {
                problems.add(ListProblem.of(line, null, ProblemReason.BAD_KEY));
            } else if (repeated.contains(key)) {
                // The first of a repeated key is not a problem of its own, but none of them can be told right.
                if (!seen.add(key)) {
                    problems.add(ListProblem.of(line, key, ProblemReason.REPEATED_KEY));
                }
            } else {
                EntryParser.parse(key, tuple.getValueNode(), line, problems).ifPresent(entries::add);
            }
        }
        return entries;
    }

    private static Set<String> repeatedKeys(List<NodeTuple> tuples) {
        Set<String> seen = new HashSet<>();
        Set<String> repeated = new HashSet<>();
        for (NodeTuple tuple : tuples) {
            String key = Nodes.text(tuple.getKeyNode());
            if (key != null && !seen.add(key)) {
                repeated.add(key);
            }
        }
        return repeated;
    }
}
