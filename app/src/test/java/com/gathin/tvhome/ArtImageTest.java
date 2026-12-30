package com.gathin.tvhome;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class ArtImageTest {

    @Test public void aFinishedJpegIsKept() {
        byte[] jpeg = new byte[16];
        jpeg[0] = (byte) 0xFF;
        jpeg[1] = (byte) 0xD8;
        jpeg[14] = (byte) 0xFF;
        jpeg[15] = (byte) 0xD9;
        assertArrayEquals(jpeg, ArtImage.accepted(jpeg, 16, false));
    }

    @Test public void aCutOffBodyIsNotAnImage() {
        byte[] jpeg = new byte[16];
        jpeg[0] = (byte) 0xFF;
        jpeg[1] = (byte) 0xD8;
        jpeg[14] = (byte) 0xFF;
        jpeg[15] = (byte) 0xD9;
        assertNull(ArtImage.accepted(jpeg, 16, true));
        assertNull(ArtImage.accepted(jpeg, 200, false));
        assertNull(ArtImage.accepted(jpeg, 0, false));
        assertFalse(ArtImage.complete(new byte[] {(byte) 0xFF, (byte) 0xD8, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0}));
    }

    @Test public void pngAndWebpTrailersCount() {
        byte[] png = new byte[24];
        png[0] = (byte) 0x89;
        png[1] = 'P';
        png[2] = 'N';
        png[3] = 'G';
        png[16] = 'I';
        png[17] = 'E';
        png[18] = 'N';
        png[19] = 'D';
        assertArrayEquals(png, ArtImage.accepted(png, -1, false));

        byte[] webp = new byte[20];
        webp[0] = 'R';
        webp[1] = 'I';
        webp[2] = 'F';
        webp[3] = 'F';
        int size = webp.length - 8;
        webp[4] = (byte) size;
        webp[8] = 'W';
        webp[9] = 'E';
        webp[10] = 'B';
        webp[11] = 'P';
        assertArrayEquals(webp, ArtImage.accepted(webp, -1, false));
    }

    @Test public void aJsonErrorBodyIsRejected() {
        byte[] json = "{\"error\":true, \"ok\":1}".getBytes();
        assertNull(ArtImage.accepted(json, json.length, false));
    }
}
