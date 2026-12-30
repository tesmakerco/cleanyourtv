package com.gathin.tvhome;

/**
 * A finished JPEG, PNG or WebP small enough to decode. A short read is not an image:
 * returning the cut-off bytes made Home keep a picture that never decoded.
 */
final class ArtImage {
    static final int CAP = 4 * 1024 * 1024;

    private ArtImage() {}

    /**
     * The bytes to decode, or null. contentLength -1 means the server did not say.
     * overflow means the cap was hit with more bytes still to read.
     */
    static byte[] accepted(byte[] data, int contentLength, boolean overflow) {
        if (overflow || data == null || data.length == 0) return null;
        if (contentLength == 0 || contentLength > CAP) return null;
        if (contentLength > 0 && data.length != contentLength) return null;
        return complete(data) ? data : null;
    }

    static boolean complete(byte[] data) {
        if (data == null || data.length < 12 || data.length > CAP) return false;
        return jpeg(data) || png(data) || webp(data);
    }

    private static boolean jpeg(byte[] data) {
        return (data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xD8
                && (data[data.length - 2] & 0xFF) == 0xFF && (data[data.length - 1] & 0xFF) == 0xD9;
    }

    private static boolean png(byte[] data) {
        if (data.length < 20) return false;
        if ((data[0] & 0xFF) != 0x89 || data[1] != 'P' || data[2] != 'N' || data[3] != 'G') return false;
        int end = data.length - 12;
        return data[end + 4] == 'I' && data[end + 5] == 'E' && data[end + 6] == 'N' && data[end + 7] == 'D';
    }

    private static boolean webp(byte[] data) {
        if (data[0] != 'R' || data[1] != 'I' || data[2] != 'F' || data[3] != 'F') return false;
        if (data[8] != 'W' || data[9] != 'E' || data[10] != 'B' || data[11] != 'P') return false;
        int size = (data[4] & 0xFF) | ((data[5] & 0xFF) << 8) | ((data[6] & 0xFF) << 16) | ((data[7] & 0xFF) << 24);
        return size > 0 && size + 8 == data.length;
    }
}
