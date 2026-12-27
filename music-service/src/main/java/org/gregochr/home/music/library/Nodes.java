package org.gregochr.home.music.library;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.NodeTuple;
import org.yaml.snakeyaml.nodes.ScalarNode;
import org.yaml.snakeyaml.nodes.Tag;

/** Small readers of SnakeYAML's nodes. Nothing is ever constructed from them. */
final class Nodes {

    private Nodes() {
    }

    /** The line a node starts on, from 1. */
    static int line(Node node) {
        return node.getStartMark().getLine() + 1;
    }

    /** The text of a scalar as written, or null if the node is not a scalar or is null. */
    static String text(Node node) {
        return node instanceof ScalarNode scalar && !Tag.NULL.equals(scalar.getTag()) ? scalar.getValue() : null;
    }

    /** A field of a map: its name, its value and the line of the name. */
    record Field(String name, Node value, int line) {
    }

    /**
     * The fields of a map whose names are among those given, reporting each other name as {@code unknown-key} and
     * each name written twice as {@code repeated-key}.
     */
    static List<Field> fields(MappingNode map, Set<String> known, String key, List<ListProblem> problems) {
        List<Field> fields = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (NodeTuple tuple : map.getValue()) {
            String name = text(tuple.getKeyNode());
            int line = line(tuple.getKeyNode());
            if (name == null || !known.contains(name)) {
                problems.add(ListProblem.of(line, key, ProblemReason.UNKNOWN_KEY));
            } else if (!seen.add(name)) {
                problems.add(ListProblem.of(line, key, ProblemReason.REPEATED_KEY));
            } else {
                fields.add(new Field(name, tuple.getValueNode(), line));
            }
        }
        return fields;
    }
}
