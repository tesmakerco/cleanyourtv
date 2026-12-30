package com.gathin.tvhome;

/** Which addresses may be used without https: ones that only exist inside a home network or a private tailnet. */
final class HomeHost {
    private HomeHost() {}

    /** A dotted address in 10/8, 172.16/12, 192.168/16, or 100.64/10 (Tailscale). Names and anything else are false. */
    static boolean isPrivate(String host) {
        int[] ip = ip(host);
        if (ip == null) return false;
        return ip[0] == 10
                || ip[0] == 172 && ip[1] >= 16 && ip[1] <= 31
                || ip[0] == 192 && ip[1] == 168
                || ip[0] == 100 && ip[1] >= 64 && ip[1] <= 127;
    }

    /** A name with a dot in it, such as seerr.example.com. Not an address: certificates are for names. */
    static boolean isName(String host) {
        return host != null && ip(host) == null
                && host.matches("(?i)[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)*\\.[a-z][a-z0-9-]*[a-z0-9]");
    }

    private static int[] ip(String host) {
        if (host == null || !host.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}")) return null;
        String[] parts = host.split("\\.");
        int[] ip = new int[4];
        for (int i = 0; i < 4; i++) {
            ip[i] = Integer.parseInt(parts[i]);
            if (ip[i] > 255) return null;
        }
        return ip;
    }
}
