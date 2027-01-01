package com.gathin.tvhome;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class WheatFieldTest {
    @Test
    public void theMeshFitsInOneDraw() {
        // Corners are numbered with a short, so the whole field has to stay under 32768 of them.
        int n = WheatField.count();
        assertTrue(n * WheatField.VERTS < Short.MAX_VALUE);
        assertEquals(n * WheatField.INDICES, WheatField.indices(n).length);
    }

    @Test
    public void everyTriangleStaysInItsOwnStalkAndEveryCornerIsUsed() {
        int n = 3;
        short[] at = WheatField.indices(n);
        boolean[] used = new boolean[n * WheatField.VERTS];
        for (int i = 0; i < at.length; i++) {
            assertEquals(i / WheatField.INDICES, at[i] / WheatField.VERTS);
            used[at[i]] = true;
        }
        for (boolean one : used) assertTrue(one);
        // The stem ends at corner 9 and the head starts at 10: no triangle joins the two.
        for (int i = 0; i < at.length; i += 3) {
            boolean head = at[i] % WheatField.VERTS >= 10;
            for (int j = 1; j < 3; j++) assertEquals(head, at[i + j] % WheatField.VERTS >= 10);
        }
    }
}
