package com.gathin.tvhome;

import java.util.Locale;

/** Living room, kitchen, and dining are the lights All on and All off cover. */
final class HouseRooms {
    private HouseRooms() {}

    /** 0 living, 1 kitchen, 2 dining, 3 everything else. */
    static int rank(String area, String name, String id) {
        String hay = hay(area, name, id);
        if (word(hay, "living")) return 0;
        if (word(hay, "kitchen")) return 1;
        if (word(hay, "dining")) return 2;
        return 3;
    }

    /** The Auto switch for a light, by its room word: an input_boolean in Home Assistant, if there is one. */
    static String autoEntity(String area, String name, String id) {
        String hay = hay(area, name, id);
        if (word(hay, "living")) return "input_boolean.living_room_light_auto";
        if (word(hay, "kitchen")) return "input_boolean.kitchen_light_auto";
        if (word(hay, "dining")) return "input_boolean.dining_light_auto";
        if (word(hay, "bedroom")) return "input_boolean.bedroom_light_auto";
        if (word(hay, "office")) return "input_boolean.office_light_auto";
        return "";
    }

    /** The rooms of the house picture that have a light (tools/house/lights.json). */
    static final String[] KEYS = {"living_room", "kitchen", "dining", "bedroom", "bathroom", "office", "laundry", "porch"};

    /** The room of the picture a light is in, by a room word in its area, name or id, or "" for none of them. */
    static String roomKey(String area, String name, String id) {
        String hay = hay(area, name, id);
        for (String key : KEYS) if (word(hay, "living_room".equals(key) ? "living" : key)) return key;
        return "";
    }

    /** Next level for one press: tens, then fives while the key is held. Never all the way to off by accident. */
    static int nextLevel(boolean on, int pct, boolean up, boolean held) {
        if (!on) return up ? 40 : 0;
        int step = held || (up ? pct < 10 : pct <= 10) ? 5 : 10;
        int next = up ? (pct / step + 1) * step : ((pct + step - 1) / step - 1) * step;
        return Math.max(1, Math.min(100, next));
    }

    private static String hay(String area, String name, String id) {
        return ((area == null ? "" : area) + " " + (name == null ? "" : name) + " "
                + (id == null ? "" : id)).toLowerCase(Locale.US);
    }

    static boolean main(String area, String name, String id) {
        return rank(area, name, id) < 3;
    }

    private static boolean word(String hay, String room) {
        int at = hay.indexOf(room);
        while (at >= 0) {
            boolean before = at == 0 || !Character.isLetter(hay.charAt(at - 1));
            int end = at + room.length();
            boolean after = end >= hay.length() || !Character.isLetter(hay.charAt(end));
            if (before && after) return true;
            at = hay.indexOf(room, at + 1);
        }
        return false;
    }
}
