package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * The house on the Lights page: a picture of it unlit, and one picture per light of what that light alone adds.
 * tools/house/make-house.py renders them from the house model and writes house.json, which also says where each room is
 * in the picture and which room is next to it. Nothing about the house is written in code.
 */
final class HouseScene {
    static final int LEFT = 0, UP = 1, RIGHT = 2, DOWN = 3;
    private static final String[] WAYS = {"left", "up", "right", "down"};
    private static final String DIR = "house/";

    static final class Room {
        String key;
        String name;
        String image;
        int x, y, w, h;
        /** Four corners, x then y, in picture pixels: the top of the walls around the room. */
        final float[] outline = new float[8];
        float labelX, labelY;
        final String[] go = new String[4];
        Bitmap glow;
    }

    int width, height;
    String baseImage;
    Bitmap base;
    final List<Room> rooms = new ArrayList<>();

    private HouseScene() {}

    static HouseScene parse(String text) throws Exception {
        JSONObject root = new JSONObject(text);
        HouseScene scene = new HouseScene();
        scene.width = root.getInt("width");
        scene.height = root.getInt("height");
        scene.baseImage = root.getString("base");
        JSONArray rows = root.getJSONArray("rooms");
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i);
            Room room = new Room();
            room.key = row.getString("key");
            room.name = row.getString("name");
            room.image = row.getString("image");
            JSONArray at = row.getJSONArray("at");
            room.x = at.getInt(0);
            room.y = at.getInt(1);
            room.w = at.getInt(2);
            room.h = at.getInt(3);
            JSONArray outline = row.getJSONArray("outline");
            for (int k = 0; k < 4; k++) {
                room.outline[k * 2] = (float) outline.getJSONArray(k).getDouble(0);
                room.outline[k * 2 + 1] = (float) outline.getJSONArray(k).getDouble(1);
            }
            JSONArray label = row.getJSONArray("label");
            room.labelX = (float) label.getDouble(0);
            room.labelY = (float) label.getDouble(1);
            JSONObject go = row.optJSONObject("go");
            for (int way = 0; way < 4; way++) room.go[way] = go == null ? "" : go.optString(WAYS[way], "");
            scene.rooms.add(room);
        }
        return scene;
    }

    Room room(String key) {
        for (Room room : rooms) if (room.key.equals(key)) return room;
        return null;
    }

    /** Off the main thread: reads the layout and decodes the pictures. */
    static HouseScene load(Context context) throws Exception {
        HouseScene scene = parse(new String(bytes(context, DIR + "house.json"), StandardCharsets.UTF_8));
        scene.base = picture(context, scene.baseImage);
        for (Room room : scene.rooms) room.glow = picture(context, room.image);
        return scene;
    }

    private static Bitmap picture(Context context, String name) throws Exception {
        try (InputStream in = context.getAssets().open(DIR + name)) {
            // Drawn about 1300 pixels wide on a 1080p set. Decoding to that size halves the memory.
            BitmapFactory.Options shrink = new BitmapFactory.Options();
            shrink.inScaled = true;
            shrink.inDensity = 1760;
            shrink.inTargetDensity = 1300;
            Bitmap got = BitmapFactory.decodeStream(in, null, shrink);
            if (got == null) throw new IllegalStateException(name);
            return got;
        }
    }

    private static byte[] bytes(Context context, String path) throws Exception {
        try (InputStream in = context.getAssets().open(path)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) >= 0) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }
}
