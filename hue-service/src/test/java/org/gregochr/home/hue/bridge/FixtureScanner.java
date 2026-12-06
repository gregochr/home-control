package org.gregochr.home.hue.bridge;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;

/**
 * Finds what must never be in a saved fixture: a real id, a hardware address (with or without separators), a
 * bridge ID, an {@code id_v1} path,
 * an address that is not in an RFC 5737 documentation range, or a resource type outside the ones v1 uses.
 */
final class FixtureScanner {

    static final Set<String> ALLOWED_TYPES = Set.of("room", "zone", "grouped_light", "scene", "light", "device",
        "bridge", "update", "add", "delete", "error");
    static final Set<String> ALLOWED_REFERENCE_TYPES = Set.of("room", "zone", "grouped_light", "scene", "light",
        "device", "bridge", "bridge_home");

    private static final Pattern UUID =
        Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    private static final Pattern MAC =
        Pattern.compile("(?<![0-9a-fA-F])([0-9a-fA-F]{2}[:.-]){5}[0-9a-fA-F]{2}(?![0-9a-fA-F])");
    private static final Pattern EUI_64 =
        Pattern.compile("(?<![0-9a-fA-F])([0-9a-fA-F]{2}[:.-]){7}[0-9a-fA-F]{2}(?![0-9a-fA-F])");
    private static final Pattern BARE_MAC = Pattern.compile("(?<![0-9a-fA-F-])[0-9a-fA-F]{12}(?![0-9a-fA-F-])");
    private static final Pattern SIXTEEN_HEX = Pattern.compile("(?<![0-9a-fA-F-])[0-9a-fA-F]{16}(?![0-9a-fA-F-])");
    private static final Pattern IPV4 = Pattern.compile("(?<![0-9.])(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})"
        + "(?![0-9.])");
    private static final List<String> DOCUMENTATION_PREFIXES = List.of("192.0.2.", "198.51.100.", "203.0.113.");

    private FixtureScanner() {
    }

    static List<String> problems(String text, JsonNode parsed) {
        List<String> problems = new ArrayList<>();
        UUID.matcher(text).results().map(match -> match.group())
            .filter(id -> !FakeIds.ALL.contains(id))
            .forEach(id -> problems.add("a UUID that is not a fake id: " + id));
        MAC.matcher(text).results().forEach(match -> problems.add("a 6-octet hardware address: " + match.group()));
        BARE_MAC.matcher(text).results()
            .forEach(match -> problems.add("a 12-character hex hardware address: " + match.group()));
        EUI_64.matcher(text).results().forEach(match -> problems.add("an 8-octet hardware address: " + match.group()));
        SIXTEEN_HEX.matcher(text).results().map(match -> match.group())
            .filter(hex -> !FakeIds.BRIDGE_ID.equals(hex))
            .forEach(hex -> problems.add("a 16-character hex string: " + hex));
        if (text.contains("id_v1")) {
            problems.add("an id_v1 path");
        }
        Matcher address = IPV4.matcher(text);
        while (address.find()) {
            String found = address.group();
            if (DOCUMENTATION_PREFIXES.stream().noneMatch(found::startsWith)) {
                problems.add("an address outside the documentation ranges: " + found);
            }
        }
        collectTypeProblems(parsed, problems);
        return problems;
    }

    private static void collectTypeProblems(JsonNode node, List<String> problems) {
        if (node.isObject()) {
            node.properties().forEach(entry -> {
                checkType(entry.getKey(), entry.getValue(), problems);
                collectTypeProblems(entry.getValue(), problems);
            });
        } else if (node.isArray()) {
            node.forEach(child -> collectTypeProblems(child, problems));
        }
    }

    private static void checkType(String name, JsonNode value, List<String> problems) {
        if ("type".equals(name) && value.isString() && !ALLOWED_TYPES.contains(value.stringValue())) {
            problems.add("a resource type that is not allowed: " + value.stringValue());
        }
        if ("rtype".equals(name) && value.isString() && !ALLOWED_REFERENCE_TYPES.contains(value.stringValue())) {
            problems.add("a referenced type that is not allowed: " + value.stringValue());
        }
    }
}
