package org.gregochr.home.sonos.testing;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.IntPredicate;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Finds what must never be committed under {@code sonos-service/src/test}: a real player, household or hardware
 * identifier, an address outside the documentation ranges, an account name or token, an email, or a room, device or
 * track name that is not on the placeholder list (names are allow-listed, because no pattern finds a real room
 * name). Some literals below are written in two pieces so that this file does not match its own patterns.
 */
public final class SonosFixtureScanner {

    private static final Set<String> PLACEHOLDER_ROOMS = Set.of("Lounge", "Kitchen", "Office", "Bed 1", "Bed 2",
        "Guest Room", "Den");
    private static final List<String> PLACEHOLDER_ITEM_KINDS = List.of("Favourite", "Track", "Artist", "Album");
    private static final String ITEM_TAIL_CHARACTERS = "&<>]\"' ";
    private static final List<String> ITEM_TAIL_ENTITIES = List.of("&amp;", "&lt;", "&gt;", "&quot;", "&apos;");
    private static final Pattern PLACEHOLDER_SYSTEM_TEXT = Pattern.compile("ZPSTR_[A-Z_]+");

    private static final Pattern PLAYER = Pattern.compile("(?i)RINCON_[0-9a-z]+");
    private static final Pattern HOUSEHOLD = Pattern.compile("Sonos_[A-Za-z0-9_-]+");
    private static final Pattern SERVICE_DESCRIPTOR = Pattern.compile("SA_RINCON\\d+_([^<\\s\"&]*)");
    private static final Pattern FAKE_SERVICE_ACCOUNT = Pattern.compile("X_#Svc\\d+-0-Token");
    private static final Pattern FAKE_SERIAL = Pattern.compile("00-00-00-00-00-0[1-9]:[A-Z]");
    private static final Pattern MAC = Pattern.compile(
        "(?<![0-9A-Fa-f])(?:[0-9A-Fa-f]{2}[:.-]){5}[0-9A-Fa-f]{2}(?![0-9A-Fa-f])");
    private static final Pattern EUI_64 = Pattern.compile(
        "(?<![0-9A-Fa-f])(?:[0-9A-Fa-f]{2}[:.-]){7}[0-9A-Fa-f]{2}(?![0-9A-Fa-f])");
    private static final Pattern BARE_MAC = Pattern.compile("(?<![0-9A-Za-z%])[0-9A-Fa-f]{12}(?![0-9A-Za-z])");
    private static final Pattern SERIAL = Pattern.compile("(?<!/)serialNum(?:>|=\\\\?[\"'])([^<\"'\\\\]*)");
    private static final Pattern SN = Pattern.compile("\\bsn=([0-9A-Za-z]+)");
    private static final Pattern SERVICE_TOKEN = Pattern.compile("#Svc\\d+-([^-\\s\"<]*)-Token");
    private static final Pattern ACCOUNT_ID = Pattern.compile(
        "(?i)(?:spoti" + "fy:|\\bra\\.|\\bpl\\.|x-sonos-" + "http:)" + "([^&?\\s\"'<,#)]*)");
    private static final Pattern ELEMENT_NAME = Pattern.compile(
        "<(dc:title|dc:creator|upnp:album|r:streamContent|roomName|friendlyName|displayName)(?:\\s[^>]*)?>([^<]*)</");
    private static final Pattern ATTRIBUTE_NAME = Pattern.compile(
        "(?<![A-Za-z])(ZoneName|roomName|friendlyName|displayName)=\\\\?[\"']([^\"'\\\\]*)");

    /** The IANA mDNS group (RFC 6762); it names no one. The owner approved it on 2026-12-14. */
    private static final String MDNS_GROUP = "224.0.0.251";
    /** The IANA SSDP group (UPnP); it names no one. The owner approved it on 2026-12-14. */
    private static final String SSDP_GROUP = "239.255.255.250";
    private static final List<String> DOCUMENTATION_PREFIXES = List.of("192.0.2.", "198.51.100.", "203.0.113.");
    private static final List<String> NAMESPACE_URLS = List.of("http://schemas.xmlsoap.org/soap/",
        "http://purl.org/dc/elements/1.1/", "http://www.w3.org/2001/XInclude");
    private static final String DOCUMENTATION_IPV6 = "2001:db8:";
    private static final int IPV6_GROUP_DIGITS = 4;

    private SonosFixtureScanner() {
    }

    /**
     * Every regular file under a directory, whatever its name: the scan never trusts an extension to say what a
     * file is.
     *
     * @param root the directory, such as {@code src/test}
     * @return the files, sorted
     * @throws IOException if the directory cannot be walked
     */
    public static List<Path> filesUnder(Path root) throws IOException {
        try (Stream<Path> walk = Files.walk(root)) {
            return walk.filter(Files::isRegularFile).sorted().toList();
        }
    }

    /**
     * Finds the problems in one file. A file that does not decode as strict UTF-8 is itself a problem, because it
     * cannot be scanned.
     *
     * @param file the file
     * @param fixture true for a file under {@code src/test/resources}
     * @return one message per problem, empty if the file is clean
     * @throws IOException if the file cannot be read
     */
    public static List<String> problemsIn(Path file, boolean fixture) throws IOException {
        byte[] bytes = Files.readAllBytes(file);
        try {
            String text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
            return problems(text, fixture);
        } catch (CharacterCodingException e) {
            return List.of("not valid UTF-8, so it cannot be scanned");
        }
    }

    /**
     * Finds the problems in one file's text.
     *
     * @param text the text of a file under {@code src/test}
     * @param fixture true for a file under {@code src/test/resources}, where even a loopback address is not allowed
     * @return one message per problem, empty if the text is clean
     */
    public static List<String> problems(String text, boolean fixture) {
        List<String> problems = new ArrayList<>();
        identifierProblems(text, problems);
        hardwareProblems(text, problems);
        addressProblems(text, fixture, problems);
        accountProblems(text, problems);
        nameProblems(text, problems);
        return problems;
    }

    private static void identifierProblems(String text, List<String> problems) {
        found(PLAYER, text, token -> !FakeIds.PLAYERS.contains(token), "a player id that is not a fake id: ",
            problems);
        found(HOUSEHOLD, text, token -> !FakeIds.HOUSEHOLDS.contains(token),
            "a household id that is not a fake id: ", problems);
        Matcher descriptor = SERVICE_DESCRIPTOR.matcher(text);
        while (descriptor.find()) {
            String account = descriptor.group(1);
            if (!account.isEmpty() && !FAKE_SERVICE_ACCOUNT.matcher(account).matches()) {
                problems.add("a music-service descriptor with an account part: " + descriptor.group());
            }
        }
    }

    private static void hardwareProblems(String text, List<String> problems) {
        String withoutSerials = FAKE_SERIAL.matcher(text).replaceAll("");
        found(MAC, withoutSerials, token -> true, "a 6-octet hardware address: ", problems);
        found(EUI_64, withoutSerials, token -> true, "an 8-octet hardware address: ", problems);
        found(BARE_MAC, withoutSerials, token -> true, "a 12-character hex run: ", problems);
        Matcher serial = SERIAL.matcher(text);
        while (serial.find()) {
            if (!FAKE_SERIAL.matcher(serial.group(1)).matches()) {
                problems.add("a serial number that is not the fake form: " + serial.group(1));
            }
        }
    }

    private static void addressProblems(String text, boolean fixture, List<String> problems) {
        for (String address : Ipv4Addresses.in(text)) {
            if (!isAllowedIpv4(address, fixture)) {
                problems.add("an IPv4 address outside RFC 5737: " + address);
            }
        }
        for (String address : ipv6Candidates(text)) {
            if (isForbiddenIpv6(address)) {
                problems.add("an IPv6 address other than ::1 and 2001:db8::/32: " + address);
            }
        }
        for (String[] url : urls(text)) {
            String host = hostOf(url[1]);
            if (!host.isEmpty() && !isAllowedHost(host, fixture) && !isNamespace(url[0])) {
                problems.add("a URL whose host is not a documentation host: " + url[0]);
            }
        }
        for (String[] email : emails(text)) {
            if (!isDocumentationName(email[1].toLowerCase(Locale.ROOT))) {
                problems.add("an email address outside example.com, example.org and .invalid: " + email[0]);
            }
        }
    }

    /**
     * Finds every URL, as pairs of the whole URL and what follows the slashes. The scheme is the
     * run of scheme characters before the colon, from its first letter. It is found by walking back from each
     * {@code ://} rather than by one pattern, because a pattern that starts at every letter of a long run of
     * scheme characters is quadratic.
     */
    private static List<String[]> urls(String text) {
        List<String[]> found = new ArrayList<>();
        int consumed = 0;
        int colon = text.indexOf("://");
        while (colon >= 0) {
            int start = colon;
            while (start > consumed && isSchemeCharacter(text.charAt(start - 1))) {
                start--;
            }
            while (start < colon && !isAsciiLetter(text.charAt(start))) {
                start++;
            }
            int next = colon + 1;
            if (start < colon) {
                int end = colon + 3;
                while (end < text.length() && !isUrlEnd(text.charAt(end))) {
                    end++;
                }
                found.add(new String[] {text.substring(start, end), text.substring(colon + 3, end)});
                consumed = end;
                next = end;
            }
            colon = text.indexOf("://", next);
        }
        return found;
    }

    private static boolean isUrlEnd(char c) {
        return " \t\n\u000B\f\r".indexOf(c) >= 0 || c == '"' || c == '\'' || c == '<' || c == '>' || c == '\\';
    }

    private static boolean isAsciiLetter(int c) {
        return c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z';
    }

    private static boolean isSchemeCharacter(char c) {
        return isAsciiLetter(c) || c >= '0' && c <= '9' || c == '+' || c == '.' || c == '-';
    }

    private static void accountProblems(String text, List<String> problems) {
        Matcher sn = SN.matcher(text);
        while (sn.find()) {
            if (!"1".equals(sn.group(1))) {
                problems.add("an sn= other than sn=1: " + sn.group());
            }
        }
        Matcher token = SERVICE_TOKEN.matcher(text);
        while (token.find()) {
            if (!"0".equals(token.group(1))) {
                problems.add("a service token whose account part is not 0: " + token.group());
            }
        }
        Matcher id = ACCOUNT_ID.matcher(text);
        while (id.find()) {
            if (!id.group(1).isEmpty() && !id.group(1).startsWith("*") && !isZeroId(id.group(1))) {
                problems.add("a music-service id that is not all zeros: " + id.group());
            }
        }
    }

    private static void nameProblems(String text, List<String> problems) {
        Set<String> seen = new LinkedHashSet<>();
        String once = unescape(text);
        for (String variant : List.of(text, once, unescape(once))) {
            names(ELEMENT_NAME, variant, seen);
            names(ATTRIBUTE_NAME, variant, seen);
        }
        seen.stream().filter(name -> !isPlaceholderName(name)).forEach(name -> problems.add(
            "a name that is not on the placeholder list: " + name));
    }

    private static void names(Pattern pattern, String text, Set<String> seen) {
        Matcher matcher = pattern.matcher(text);
        while (matcher.find()) {
            String kind = matcher.group(1);
            String value = matcher.group(2);
            if ("r:streamContent".equals(kind)) {
                for (String part : value.split(" - ", -1)) {
                    seen.add(part);
                }
            } else if (!value.isEmpty()) {
                seen.add(value);
            }
        }
    }

    private static boolean isPlaceholderName(String name) {
        return PLACEHOLDER_ROOMS.contains(name) || isPlaceholderItem(name)
            || PLACEHOLDER_SYSTEM_TEXT.matcher(name).matches();
    }

    private static void found(Pattern pattern, String text, Predicate<String> bad, String message,
                              List<String> problems) {
        Matcher matcher = pattern.matcher(text);
        while (matcher.find()) {
            if (bad.test(matcher.group())) {
                problems.add(message + matcher.group());
            }
        }
    }

    /**
     * Finds every run of hex digits and colons that looks like an IPv6 address: it has at least two colons, no group
     * of more than four hex digits, and no letter, digit, colon or dot on either side. A walk over each run, not a
     * pattern, because the pattern that said the same thing recursed once per group and overflowed the stack on a
     * run of a few thousand colons.
     */
    private static List<String> ipv6Candidates(String text) {
        List<String> found = new ArrayList<>();
        int i = 0;
        while (i < text.length()) {
            if (!isHexOrColon(text.charAt(i))) {
                i++;
                continue;
            }
            int end = i;
            while (end < text.length() && isHexOrColon(text.charAt(end))) {
                end++;
            }
            boolean opened = i == 0 || !isAddressNeighbour(text.charAt(i - 1));
            boolean closed = end == text.length() || !isAddressNeighbour(text.charAt(end));
            if (opened && closed && isGroups(text, i, end)) {
                found.add(text.substring(i, end));
            }
            i = end;
        }
        return found;
    }

    private static boolean isGroups(String text, int from, int to) {
        int colons = 0;
        int group = 0;
        for (int at = from; at < to; at++) {
            if (text.charAt(at) == ':') {
                colons++;
                group = 0;
            } else if (++group > IPV6_GROUP_DIGITS) {
                return false;
            }
        }
        return colons >= 2;
    }

    private static boolean isHexOrColon(char c) {
        return c == ':' || c >= '0' && c <= '9' || c >= 'A' && c <= 'F' || c >= 'a' && c <= 'f';
    }

    private static boolean isAddressNeighbour(char c) {
        return isHexOrColon(c) || c == '.' || isAsciiLetter(c);
    }

    /**
     * Finds every email address, as pairs of the whole address and its domain. The local part is a whole run of
     * local-part characters that nothing of the kind precedes, the domain is one or more dot-separated labels of
     * letters, digits and hyphens with at least one dot, and a run whose domain does not fit is passed over, so
     * the characters after its {@code @} can start an address of their own. A walk, not a pattern, so that no
     * input can make it do more than one pass.
     */
    private static List<String[]> emails(String text) {
        List<String[]> found = new ArrayList<>();
        int i = 0;
        while (i < text.length()) {
            if (!isLocalPartCharacter(text.charAt(i))) {
                i++;
                continue;
            }
            int atSign = runEnd(text, i, SonosFixtureScanner::isLocalPartCharacter);
            int domainEnd = atSign < text.length() && text.charAt(atSign) == '@' ? domainEnd(text, atSign + 1) : -1;
            if (domainEnd < 0) {
                i = atSign;
            } else {
                found.add(new String[] {text.substring(i, domainEnd), text.substring(atSign + 1, domainEnd)});
                i = runEnd(text, atSign + 1, SonosFixtureScanner::isLocalPartCharacter);
            }
        }
        return found;
    }

    /** The end of the domain that starts at {@code from}, or -1 if no label, dot and label follow. */
    private static int domainEnd(String text, int from) {
        int end = runEnd(text, from, SonosFixtureScanner::isLabelCharacter);
        if (end == from) {
            return -1;
        }
        boolean dotted = false;
        while (end + 1 < text.length() && text.charAt(end) == '.' && isLabelCharacter(text.charAt(end + 1))) {
            end = runEnd(text, end + 1, SonosFixtureScanner::isLabelCharacter);
            dotted = true;
        }
        return dotted ? end : -1;
    }

    private static int runEnd(String text, int from, IntPredicate member) {
        int end = from;
        while (end < text.length() && member.test(text.charAt(end))) {
            end++;
        }
        return end;
    }

    private static boolean isLocalPartCharacter(int c) {
        return isLabelCharacter(c) || c == '.' || c == '_' || c == '%' || c == '+';
    }

    private static boolean isLabelCharacter(int c) {
        return c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z' || c >= '0' && c <= '9' || c == '-';
    }

    /**
     * Tells whether a music-service id is all zeros: any number of letter groups each ended by a colon or
     * {@code %3a}, then zeros, then optionally a dot and letters or digits.
     */
    private static boolean isZeroId(String id) {
        int at = 0;
        int letters = runEnd(id, at, SonosFixtureScanner::isAsciiLetter);
        while (letters > at) {
            if (id.startsWith(":", letters)) {
                at = letters + 1;
            } else if (id.startsWith("%3a", letters)) {
                at = letters + 3;
            } else {
                return false;
            }
            letters = runEnd(id, at, SonosFixtureScanner::isAsciiLetter);
        }
        int zeros = runEnd(id, at, c -> c == '0');
        if (zeros == at) {
            return false;
        }
        if (zeros == id.length()) {
            return true;
        }
        int extension = zeros + 1;
        return id.charAt(zeros) == '.' && extension < id.length()
            && runEnd(id, extension, c -> isAsciiLetter(c) || c >= '0' && c <= '9') == id.length();
    }

    /**
     * Tells whether a name is a placeholder item: a kind, a space and a number, then optionally a space and any
     * run of the punctuation and entities the fixtures use.
     */
    private static boolean isPlaceholderItem(String name) {
        String kind = PLACEHOLDER_ITEM_KINDS.stream().filter(candidate -> name.startsWith(candidate + " "))
            .findFirst().orElse(null);
        if (kind == null) {
            return false;
        }
        int digits = kind.length() + 1;
        int end = runEnd(name, digits, c -> c >= '0' && c <= '9');
        if (end == digits) {
            return false;
        }
        if (end == name.length()) {
            return true;
        }
        if (name.charAt(end) != ' ') {
            return false;
        }
        int at = end + 1;
        while (at < name.length()) {
            int entityEnd = entityEnd(name, at);
            if (entityEnd > at) {
                at = entityEnd;
            } else if (ITEM_TAIL_CHARACTERS.indexOf(name.charAt(at)) >= 0) {
                at++;
            } else {
                return false;
            }
        }
        return true;
    }

    private static int entityEnd(String name, int at) {
        for (String entity : ITEM_TAIL_ENTITIES) {
            if (name.startsWith(entity, at)) {
                return at + entity.length();
            }
        }
        return at;
    }

    private static boolean isAllowedIpv4(String address, boolean fixture) {
        return DOCUMENTATION_PREFIXES.stream().anyMatch(address::startsWith) || !fixture && "127.0.0.1".equals(address)
            || MDNS_GROUP.equals(address) || SSDP_GROUP.equals(address);
    }

    private static boolean isForbiddenIpv6(String address) {
        boolean hasHex = address.chars().anyMatch(c -> Character.digit(c, 16) >= 0);
        return hasHex && !"::1".equals(address) && !address.toLowerCase(Locale.ROOT).startsWith(DOCUMENTATION_IPV6);
    }

    private static String hostOf(String rest) {
        int end = rest.length();
        for (char stop : new char[] {'/', '?', '#'}) {
            int at = rest.indexOf(stop);
            end = at >= 0 ? Math.min(end, at) : end;
        }
        String authority = rest.substring(0, end);
        String host = authority.contains("@") ? authority.substring(authority.indexOf('@') + 1) : authority;
        int colon = host.lastIndexOf(':');
        return colon >= 0 && host.indexOf(':') == colon ? host.substring(0, colon) : host;
    }

    private static boolean isAllowedHost(String host, boolean fixture) {
        return DOCUMENTATION_PREFIXES.stream().anyMatch(prefix -> host.startsWith(prefix))
            || !fixture && ("127.0.0.1".equals(host) || RefusalTestHosts.allows(host))
            || isDocumentationName(host.toLowerCase(Locale.ROOT));
    }

    private static boolean isDocumentationName(String host) {
        return "example.com".equals(host) || host.endsWith(".example.com") || "example.org".equals(host)
            || host.endsWith(".example.org") || host.endsWith(".invalid");
    }

    private static boolean isNamespace(String url) {
        return NAMESPACE_URLS.stream().anyMatch(url::startsWith);
    }

    private static String unescape(String text) {
        return text.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'")
            .replace("&amp;", "&");
    }
}
