package org.gregochr.home.deck.publicfiles;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Finds what must never be in a public, non-source file of the repository: an address that is not a documentation or
 * loopback one, a Tailscale address, a hardware address, a Sonos player or household id, a {@code uuid:} value with
 * real-looking hex, and (under {@code companion/}) the keys of a Companion export that hold a surface, a serial or the
 * user's own configuration. Real resource names cannot be found by a pattern, so they stay a review rule.
 *
 * <p>Every allowed fake is in the lists at the top of this class, and nowhere else.
 */
final class PublicFilesScanner {

    /**
     * The only addresses allowed anywhere, besides the RFC 5737 ranges: loopback and the SSDP and mDNS multicast
     * groups.
     */
    static final Set<String> ALLOWED_ADDRESSES = Set.of("127.0.0.1", "239.255.255.250", "224.0.0.251");

    /** The RFC 5737 documentation ranges. */
    static final List<String> DOCUMENTATION_PREFIXES = List.of("192.0.2.", "198.51.100.", "203.0.113.");

    /** Range names, written with their prefix length, that documents use to describe what the services refuse. */
    static final Set<String> ALLOWED_RANGES = Set.of("0.0.0.0/8", "100.64.0.0/10", "169.254.0.0/16", "172.16.0.0/12",
        "224.0.0.0/4");

    /** A line containing one of these words may name the any-address {@code 0.0.0.0} (a bind statement). */
    static final List<String> BIND_WORDS = List.of("bind", "listen", "refus", "reject", "never");

    /** The fake player ids the repository documents, as patterns. */
    static final List<Pattern> ALLOWED_PLAYERS = List.of(Pattern.compile("RINCON_0{10}(?:\\d\\d|NN)01400"));

    /** The fake household ids the repository documents, as patterns. */
    static final List<Pattern> ALLOWED_HOUSEHOLDS = List.of(Pattern.compile("Sonos_FAKEHOUSEHOLD\\d+"));

    /** The fake {@code uuid:} values the repository documents, as patterns. */
    static final List<Pattern> ALLOWED_UUIDS = List.of(Pattern.compile("0{8}-0{4}-0{4}-0{4}-0{9}\\d{3}"));

    private static final Set<String> SKIPPED_DIRECTORIES = Set.of("target", ".git", ".claude", "node_modules", "src",
        "secrets", "private-captures");
    private static final Set<String> TEXT_EXTENSIONS = Set.of("md", "yaml", "yml", "json", "txt", "sh");
    private static final Set<String> ALWAYS_SCANNED_DIRECTORIES = Set.of("companion", "pacts");
    private static final int MAX_OCTET = 255;
    private static final int TAILSCALE_FIRST = 64;
    private static final int TAILSCALE_LAST = 127;

    private static final Pattern IPV4 = Pattern.compile(
        "(?<![0-9.])(\\d{1,3}(?:\\.\\d{1,3}){3})(/\\d{1,2})?(?![0-9])");
    private static final Pattern MAC = Pattern.compile(
        "(?<![0-9A-Fa-f:])(?:[0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}(?![0-9A-Fa-f:])");
    private static final Pattern EUI_64 = Pattern.compile(
        "(?<![0-9A-Fa-f:])(?:[0-9A-Fa-f]{2}[:-]){7}[0-9A-Fa-f]{2}(?![0-9A-Fa-f:])");
    private static final Pattern PLAYER = Pattern.compile("(?i)RINCON_[0-9a-z]+");
    private static final Pattern HOUSEHOLD = Pattern.compile("Sonos_[A-Za-z0-9_-]+");
    private static final Pattern UUID_VALUE = Pattern.compile("uuid:([0-9A-Za-z-]+)");
    private static final Pattern HEX_RUN = Pattern.compile("[0-9A-Fa-f]{8,}");
    private static final Pattern COMPANION_KEY = Pattern.compile(
        "(?i)(?:^|[\\s{,])[\"']?(surfaces|userconfig|serial[a-z_]*)[\"']?\\s*:");

    private PublicFilesScanner() {
    }

    /**
     * Lists the files to scan under a repository root: every {@code *.md}, {@code *.yaml}, {@code *.yml},
     * {@code *.json}, {@code *.txt} and {@code *.sh} file, and every file under {@code companion/} and
     * {@code pacts/}, anywhere in the tree except below a {@code src}, {@code target}, {@code .git}, {@code .claude},
     * {@code node_modules}, {@code secrets} or {@code private-captures} directory. A root {@code config.yaml} and any
     * {@code .env} file are Git-ignored local files, so they are skipped too.
     *
     * @param root the repository root
     * @return the files, sorted
     * @throws IOException if the tree cannot be walked
     */
    static List<Path> filesUnder(Path root) throws IOException {
        try (Stream<Path> walk = Files.walk(root)) {
            return walk.filter(Files::isRegularFile).filter(file -> isScanned(root.relativize(file))).sorted()
                .toList();
        }
    }

    private static boolean isScanned(Path relative) {
        int names = relative.getNameCount();
        for (int i = 0; i < names - 1; i++) {
            if (SKIPPED_DIRECTORIES.contains(relative.getName(i).toString())) {
                return false;
            }
        }
        String name = relative.getFileName().toString();
        if (names == 1 && "config.yaml".equals(name) || name.startsWith(".env")) {
            return false;
        }
        return names > 1 && ALWAYS_SCANNED_DIRECTORIES.contains(relative.getName(0).toString())
            || TEXT_EXTENSIONS.contains(extensionOf(name));
    }

    private static String extensionOf(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    /**
     * Finds the problems in one file. A file that does not decode as strict UTF-8 is itself a problem, because it
     * cannot be scanned.
     *
     * @param root the repository root
     * @param file the file
     * @return one message per problem, each naming the file and line; empty if the file is clean
     * @throws IOException if the file cannot be read
     */
    static List<String> problemsIn(Path root, Path file) throws IOException {
        String relative = root.relativize(file).toString().replace('\\', '/');
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(Files.readAllBytes(file)))
                .toString();
        } catch (CharacterCodingException e) {
            return List.of(relative + ": not valid UTF-8, so it cannot be scanned");
        }
        boolean companion = relative.startsWith("companion/");
        List<String> problems = new ArrayList<>();
        String[] lines = text.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String where = relative + ":" + (i + 1) + ": ";
            for (String problem : problems(lines[i], companion)) {
                problems.add(where + problem);
            }
        }
        return problems;
    }

    /**
     * Finds the problems in one line.
     *
     * @param line the line
     * @param companion true for a line of a file under {@code companion/}, where export keys are also checked
     * @return one message per problem, empty if the line is clean
     */
    static List<String> problems(String line, boolean companion) {
        List<String> problems = new ArrayList<>();
        addressProblems(line, problems);
        hardwareProblems(line, problems);
        identifierProblems(line, problems);
        if (companion) {
            Matcher key = COMPANION_KEY.matcher(line);
            while (key.find()) {
                problems.add("a Companion export key that holds a surface, serial or user configuration: "
                    + key.group(1));
            }
        }
        return problems;
    }

    private static void addressProblems(String line, List<String> problems) {
        Matcher address = IPV4.matcher(line);
        while (address.find()) {
            String found = address.group(1);
            if (!isAddress(found) || isAllowed(found, address.group(2), line, address.end(1))) {
                continue;
            }
            problems.add(isTailscale(found) ? "a Tailscale (100.64.0.0/10) address: " + found
                : "an IPv4 address that is not loopback or in RFC 5737: " + found);
        }
    }

    private static boolean isAddress(String found) {
        for (String octet : found.split("\\.")) {
            if (Integer.parseInt(octet) > MAX_OCTET) {
                return false;
            }
        }
        return true;
    }

    private static boolean isAllowed(String address, String prefixLength, String line, int end) {
        if (ALLOWED_ADDRESSES.contains(address) || DOCUMENTATION_PREFIXES.stream().anyMatch(address::startsWith)) {
            return true;
        }
        if (prefixLength != null && ALLOWED_RANGES.contains(address + prefixLength)) {
            return true;
        }
        return "0.0.0.0".equals(address) && (line.startsWith(":", end) || isBindStatement(line));
    }

    private static boolean isBindStatement(String line) {
        String lower = line.toLowerCase(Locale.ROOT);
        return BIND_WORDS.stream().anyMatch(lower::contains);
    }

    private static boolean isTailscale(String address) {
        String[] octets = address.split("\\.");
        int second = Integer.parseInt(octets[1]);
        return "100".equals(octets[0]) && second >= TAILSCALE_FIRST && second <= TAILSCALE_LAST;
    }

    private static void hardwareProblems(String line, List<String> problems) {
        for (Pattern pattern : List.of(MAC, EUI_64)) {
            Matcher matcher = pattern.matcher(line);
            while (matcher.find()) {
                problems.add("a hardware address: " + matcher.group());
            }
        }
    }

    private static void identifierProblems(String line, List<String> problems) {
        found(PLAYER, line, ALLOWED_PLAYERS, "a Sonos player id that is not a fake id: ", problems);
        found(HOUSEHOLD, line, ALLOWED_HOUSEHOLDS, "a Sonos household id that is not a fake id: ", problems);
        Matcher value = UUID_VALUE.matcher(line);
        while (value.find()) {
            String id = value.group(1);
            if (!id.startsWith("RINCON_") && isRealLooking(id)) {
                problems.add("a uuid: value with real-looking hex: " + value.group());
            }
        }
    }

    private static boolean isRealLooking(String id) {
        if (ALLOWED_UUIDS.stream().anyMatch(allowed -> allowed.matcher(id).matches())) {
            return false;
        }
        return HEX_RUN.matcher(id.replace("-", "")).find();
    }

    private static void found(Pattern pattern, String line, List<Pattern> allowed, String message,
                              List<String> problems) {
        Matcher matcher = pattern.matcher(line);
        while (matcher.find()) {
            String token = matcher.group();
            if (allowed.stream().noneMatch(fake -> fake.matcher(token).matches())) {
                problems.add(message + token);
            }
        }
    }
}
