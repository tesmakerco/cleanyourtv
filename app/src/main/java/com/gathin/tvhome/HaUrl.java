package com.gathin.tvhome;

import java.net.URI;
import java.util.Locale;

/**
 * Home Assistant origin. http only for an address on the home network or a tailnet, with its port.
 * https for any other name.
 */
final class HaUrl {
    private HaUrl() {}

    /** Parsed origin when {@code raw} is allowed, otherwise null. */
    static URI parse(String raw) {
        if (raw == null) return null;
        String text = raw.trim();
        if (text.isEmpty()) return null;
        URI uri;
        try {
            uri = new URI(text);
        } catch (Exception e) {
            return null;
        }
        if (uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null) return null;
        String path = uri.getPath();
        if (path != null && !path.isEmpty() && !"/".equals(path)) return null;
        String scheme = uri.getScheme();
        String host = uri.getHost();
        if (scheme == null || host == null) return null;
        int port = uri.getPort();
        if (port == 0) return null;
        if ("http".equalsIgnoreCase(scheme)) {
            if (!HomeHost.isPrivate(host) || port < 0) return null;
        } else if ("https".equalsIgnoreCase(scheme)) {
            if (!HomeHost.isName(host)) return null;
        } else {
            return null;
        }
        try {
            return new URI(scheme.toLowerCase(Locale.ROOT), null, host.toLowerCase(Locale.ROOT), port, null, null, null);
        } catch (Exception e) {
            return null;
        }
    }
}
