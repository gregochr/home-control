package org.gregochr.home.platform.core.http;

import java.net.URI;
import java.net.URISyntaxException;

/**
 * The one rule for the base URL of a service a client calls: an absolute {@code http} URL with a host, no user
 * info, no query or fragment, and no path beyond {@code /}. A message names the property, never the value, because a
 * URL in a message can carry a secret.
 */
public final class BaseUrl {

    private BaseUrl() {
    }

    /**
     * Checks a base URL and normalises it to {@code http://<authority>}.
     *
     * @param property the configuration property that holds the URL, named in the message
     * @param text the URL as configured; null is refused
     * @return the URI with no path, query or fragment
     * @throws IllegalArgumentException naming the property if the URL breaks the rule
     */
    public static URI parse(String property, String text) {
        String problem = property + " must be an absolute http URL with a host, and no user info, path, query "
            + "or fragment";
        if (text == null) {
            throw new IllegalArgumentException(problem);
        }
        URI uri;
        try {
            uri = new URI(text);
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException(problem);
        }
        String path = uri.getRawPath();
        boolean plainPath = path == null || path.isEmpty() || "/".equals(path);
        if (!"http".equals(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null
            || uri.getRawQuery() != null || uri.getRawFragment() != null || !plainPath) {
            throw new IllegalArgumentException(problem);
        }
        return URI.create("http://" + uri.getRawAuthority());
    }
}
