package org.gregochr.home.sonos.device;

import java.net.URI;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Decides whether a reference is outside art, under the {@code sonos.art.outside} setting (ADR-0032). A reference
 * is outside art only if it is an {@code https} URL with a strict authority (a host, no user-info, no port or
 * exactly {@code :443}), no fragment, a host that passes {@link OutsideHost}, a path that passes
 * {@link OutsidePath}, and the setting allows the host. Anything else is no art. It is pure: where the host may be
 * connected to is decided at fetch time.
 *
 * @param mode the setting
 * @param listed the hosts of {@code sonos.art.outside-hosts}, used only in {@link OutsideMode#LISTED}
 */
public record ArtRules(OutsideMode mode, Set<OutsideHost> listed) {

    private static final Pattern AUTHORITY = Pattern.compile("([A-Za-z0-9.-]+)(?::443)?");

    /**
     * Copies the hosts.
     *
     * @throws NullPointerException if a part is null
     */
    public ArtRules {
        Objects.requireNonNull(mode, "mode");
        listed = Set.copyOf(Objects.requireNonNull(listed, "listed"));
    }

    /**
     * The shipped rules: any public host.
     *
     * @return the rules
     */
    public static ArtRules defaults() {
        return new ArtRules(OutsideMode.ANY, Set.of());
    }

    /**
     * Applies every rule to a reference: the speaker shape rules, then, if it is not a speaker's, the outside
     * rules under this setting. This is the one place that says whether a reference has art, so state, the catalogue
     * and the art endpoints agree.
     *
     * @param uri the {@code upnp:albumArtURI}, or null
     * @return what it names, or empty if it is no art under this setting
     */
    public Optional<ArtShape.Target> parse(String uri) {
        Optional<ArtShape.Target> speaker = ArtShape.parse(uri);
        return speaker.isPresent() ? speaker : outside(uri).map(ArtShape.Outside::new);
    }

    /**
     * Applies the outside rules to a reference.
     *
     * @param uri the {@code upnp:albumArtURI}, or null
     * @return what it names, or empty if it is no outside art under this setting
     */
    public Optional<OutsideTarget> outside(String uri) {
        if (uri == null || mode == OutsideMode.OFF) {
            return Optional.empty();
        }
        return target(uri).filter(target -> mode == OutsideMode.ANY || listed.contains(target.host()));
    }

    private static Optional<OutsideTarget> target(String text) {
        URI uri;
        try {
            uri = URI.create(text);
        } catch (IllegalArgumentException e) {
            // Not a URI at all: it is no art.
            return Optional.empty();
        }
        Optional<OutsideHost> host = host(uri);
        Optional<OutsidePath> path = host.isPresent() ? path(uri) : Optional.empty();
        return path.isPresent() ? Optional.of(new OutsideTarget(host.get(), path.get())) : Optional.empty();
    }

    private static Optional<OutsideHost> host(URI uri) {
        String authority = uri.getRawAuthority();
        if (!"https".equals(lower(uri.getScheme())) || uri.getRawFragment() != null || authority == null) {
            return Optional.empty();
        }
        Matcher matcher = AUTHORITY.matcher(authority);
        return matcher.matches() ? OutsideHost.parse(matcher.group(1)) : Optional.empty();
    }

    private static Optional<OutsidePath> path(URI uri) {
        String rawPath = uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/" : uri.getRawPath();
        String query = uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery();
        return OutsidePath.parse(rawPath + query);
    }

    private static String lower(String text) {
        return text == null ? "" : text.toLowerCase(Locale.ROOT);
    }
}
