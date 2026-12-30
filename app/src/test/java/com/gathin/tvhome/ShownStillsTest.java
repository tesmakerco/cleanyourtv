package com.gathin.tvhome;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;

import org.junit.Test;

import java.util.HashSet;
import java.util.Random;
import java.util.Set;

public class ShownStillsTest {
    private static ShownStills of(int... stills) {
        ShownStills history = new ShownStills();
        for (int still : stills) history.add(still);
        return history;
    }

    @Test
    public void leftAndRightFollowTheOrderShown() {
        ShownStills history = of(40, 7, 23);
        assertEquals(7, history.back());
        assertEquals(40, history.back());
        assertEquals(7, history.forward());
        assertEquals(23, history.forward());
        assertEquals("a new still is due", ShownStills.NONE, history.forward());
        assertEquals(23, history.current());
    }

    @Test
    public void leftOnTheOldestStays() {
        ShownStills history = of(5, 6);
        assertEquals(5, history.back());
        assertEquals(ShownStills.NONE, history.back());
        assertEquals(5, history.current());
        assertEquals(6, history.forward());
        assertEquals(ShownStills.NONE, new ShownStills().back());
        assertEquals(ShownStills.NONE, new ShownStills().forward());
    }

    @Test
    public void leftAfterAnAdvanceFromAnOlderStillIsTheOneThatWasShowing() {
        ShownStills history = of(1, 2, 3, 4);
        history.back();
        assertEquals(2, history.back());
        history.add(9);
        assertEquals(2, history.back());
        assertEquals("nothing that was shown is lost", 4, history.back());
        assertEquals(3, history.back());
        assertEquals(1, history.back());
    }

    @Test
    public void keepsTheLastTwenty() {
        ShownStills history = new ShownStills();
        for (int i = 0; i < 50; i++) history.add(i);
        int steps = 0;
        int last = history.current();
        for (int still = history.back(); still != ShownStills.NONE; still = history.back()) {
            assertEquals(last - 1, still);
            last = still;
            steps++;
        }
        assertEquals(ShownStills.MAX - 1, steps);
    }

    @Test
    public void aFailedStepComesBackToTheStillOnScreen() {
        ShownStills history = of(1, 2, 3);
        history.back();
        history.back();
        history.stayOn(3);
        assertEquals(3, history.current());
        assertEquals(2, history.back());
    }

    @Test
    public void aNewStillIsOneNotShownLatelyWhenThereIsOne() {
        ShownStills history = of(0, 1, 2);
        Random random = new Random(4);
        Set<Integer> picked = new HashSet<>();
        for (int i = 0; i < 200; i++) picked.add(history.pick(6, 2, random));
        assertEquals(Set.of(3, 4, 5), picked);
        for (int i = 0; i < 50; i++) assertNotEquals(2, history.pick(3, 2, random));
        assertEquals(0, history.pick(1, 0, random));
        assertFalse(picked.contains(2));
    }
}
