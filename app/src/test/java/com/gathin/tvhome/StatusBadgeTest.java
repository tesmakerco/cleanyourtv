package com.gathin.tvhome;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class StatusBadgeTest {

    @Test
    public void availableAndPartlyAvailableAreOwned() {
        assertEquals(StatusBadge.OWNED, StatusBadge.kindOf(5));
        assertEquals(StatusBadge.OWNED, StatusBadge.kindOf(4));
    }

    @Test
    public void pendingAndProcessingAreWaiting() {
        assertEquals(StatusBadge.WAITING, StatusBadge.kindOf(2));
        assertEquals(StatusBadge.WAITING, StatusBadge.kindOf(3));
    }

    @Test
    public void unknownGetsNoMark() {
        assertEquals(StatusBadge.NONE, StatusBadge.kindOf(0));
        assertEquals(StatusBadge.NONE, StatusBadge.kindOf(1));
        assertEquals(StatusBadge.NONE, StatusBadge.kindOf(6));
    }
}
