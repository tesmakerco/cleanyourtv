package com.gathin.tvhome;

import java.net.URI;
import java.net.URLDecoder;
import java.util.Locale;

/**
 * One same-host hop for a Plex photo response. The token stays in the request header.
 * A redirect to another host, or one whose path still carries a token, is not followed.
 */
final class ArtRedirect {
    private ArtRedirect() {}

    /** A path and query on base, or null. The result never contains a token parameter. */
    static String sameHostTarget(String base, String location) {
        if (base == null || location == null || location.isEmpty()) return null;
        try {
            URI baseUri = URI.create(base);
            if (baseUri.getHost() == null || baseUri.getScheme() == null) return null;
            URI loc = location.startsWith("/") ? baseUri.resolve(location) : URI.create(location);
            if (loc.getHost() == null || !baseUri.getHost().equalsIgnoreCase(loc.getHost())) return null;
            if (!baseUri.getScheme().equalsIgnoreCase(loc.getScheme())) return null;
            if (port(baseUri) != port(loc)) return null;
            String path = loc.getRawPath();
            if (path == null || !path.startsWith("/") || path.contains("..")) return null;
            if (carriesToken(path)) return null;
            String query = stripSecrets(loc.getRawQuery());
            if (query == null) return null;
            return query.isEmpty() ? path : path + "?" + query;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static int port(URI uri) {
        if (uri.getPort() != -1) return uri.getPort();
        if ("http".equalsIgnoreCase(uri.getScheme())) return 80;
        if ("https".equalsIgnoreCase(uri.getScheme())) return 443;
        return -1;
    }

    /** Empty when there is nothing to keep. Null when a remaining part still carries a token. */
    private static String stripSecrets(String query) {
        if (query == null || query.isEmpty()) return "";
        String[] parts = query.split("&", -1);
        StringBuilder kept = new StringBuilder();
        for (String part : parts) {
            if (part.isEmpty()) continue;
            int eq = part.indexOf('=');
            String name = eq < 0 ? part : part.substring(0, eq);
            if (secretName(name)) continue;
            if (carriesToken(part)) return null;
            if (kept.length() > 0) kept.append('&');
            kept.append(part);
        }
        return kept.toString();
    }

    private static boolean secretName(String name) {
        String n = name.toLowerCase(Locale.US);
        return n.equals("token") || n.equals("x-plex-token") || n.equals("accesstoken") || n.equals("access_token");
    }

    private static boolean carriesToken(String raw) {
        if (raw == null) return false;
        if (raw.toLowerCase(Locale.US).contains("x-plex-token")) return true;
        try {
            String decoded = URLDecoder.decode(raw, "UTF-8");
            return decoded.toLowerCase(Locale.US).contains("x-plex-token");
        } catch (Exception e) {
            return true;
        }
    }
}
