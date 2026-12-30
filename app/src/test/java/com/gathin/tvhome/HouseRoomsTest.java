package com.gathin.tvhome;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class HouseRoomsTest {
    @Test
    public void mainRoomsStayInHouseOrder() {
        assertEquals(0, HouseRooms.rank("Living Room", "Living Room Light", "light.a"));
        assertEquals(1, HouseRooms.rank("Kitchen", "Kitchen Light", "light.b"));
        assertEquals(2, HouseRooms.rank("Dining", "Dining Light", "light.c"));
        assertEquals(3, HouseRooms.rank("Bedroom", "Bedroom Light", "light.d"));
        assertEquals(3, HouseRooms.rank("Office", "Office Light", "light.e"));
        assertEquals(3, HouseRooms.rank("Porch", "Porch Light", "light.f"));
    }

    @Test
    public void allOnUsesOnlyTheThreeRooms() {
        assertTrue(HouseRooms.main("Living Room", "Ceiling", "light.a"));
        assertTrue(HouseRooms.main("", "Kitchen Light", "light.b"));
        assertTrue(HouseRooms.main("", "Lamp", "light.dining_pendants"));
        assertFalse(HouseRooms.main("Bedroom", "Bedroom Light", "light.d"));
        assertFalse(HouseRooms.main("Porch", "Porch Light", "light.porch"));
        assertFalse(HouseRooms.main("", "Pendant", "light.hall"));
    }

    @Test
    public void autoFollowsTheCeilingLights() {
        assertEquals("input_boolean.kitchen_light_auto",
                HouseRooms.autoEntity("", "Kitchen Light", "light.kitchen"));
        assertEquals("input_boolean.office_light_auto",
                HouseRooms.autoEntity("Office", "Lamp", "light.lamp"));
        assertEquals("", HouseRooms.autoEntity("Porch", "Porch Light", "light.porch"));
        assertEquals("", HouseRooms.autoEntity("", "Pendant", "light.hall"));
    }

    @Test
    public void everyLightFindsItsRoomInThePicture() {
        assertEquals("porch", HouseRooms.roomKey("", "Porch Light", "light.porch"));
        assertEquals("laundry", HouseRooms.roomKey("Laundry", "Lamp", "light.new_one"));
        assertEquals("living_room", HouseRooms.roomKey("Living Room", "Lamp", "light.new_one"));
        assertEquals("", HouseRooms.roomKey("Garage", "Lamp", "light.new_one"));
        assertEquals("", HouseRooms.roomKey(null, null, null));
    }

    @Test
    public void everyRoomHasAPictureAndCanBeReached() throws Exception {
        java.nio.file.Path house = java.nio.file.Paths.get("src/main/assets/house");
        String text = new String(java.nio.file.Files.readAllBytes(house.resolve("house.json")), java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(java.nio.file.Files.size(house.resolve("base.webp")) > 0);
        java.util.Set<String> reached = new java.util.HashSet<>();
        java.util.regex.Matcher way = java.util.regex.Pattern.compile("\"(?:left|right|up|down)\"\\s*:\\s*\"([a-z_]+)\"").matcher(text);
        while (way.find()) {
            assertTrue(way.group(1), java.util.Arrays.asList(HouseRooms.KEYS).contains(way.group(1)));
            reached.add(way.group(1));
        }
        for (String key : HouseRooms.KEYS) {
            assertTrue(key, java.nio.file.Files.size(house.resolve(key + ".webp")) > 0);
            assertTrue(key, reached.contains(key));
        }
    }

    @Test
    public void brightnessStepsStayOnAndInRange() {
        assertEquals(70, HouseRooms.nextLevel(true, 60, true, false));
        assertEquals(70, HouseRooms.nextLevel(true, 63, true, false));
        assertEquals(60, HouseRooms.nextLevel(true, 63, false, false));
        assertEquals(5, HouseRooms.nextLevel(true, 10, false, false));
        assertEquals(1, HouseRooms.nextLevel(true, 5, false, false));
        assertEquals(1, HouseRooms.nextLevel(true, 1, false, true));
        assertEquals(5, HouseRooms.nextLevel(true, 1, true, false));
        assertEquals(100, HouseRooms.nextLevel(true, 100, true, false));
        assertEquals(40, HouseRooms.nextLevel(false, 0, true, false));
        assertEquals(0, HouseRooms.nextLevel(false, 0, false, false));
    }
}
