package com.gathin.tvhome;

import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.view.View;
import android.widget.TextView;

/**
 * The glass pill for buttons and chips built in code (the Seerr pages), drawn the same way as glass_pill.xml on
 * Home's bar: a quiet frosted pill at rest, a brighter one with a white edge when picked, and solid white with a
 * soft white halo when focused. The pill sits HALO inside the view so the halo has room; the first paint grows
 * the view's padding by that much, so the text keeps its space.
 */
final class Glass {
    static final int REST = 0, PICKED = 1, FOCUSED = 2, MUTED = 3;
    static final float HALO_DP = 3f;
    static final float LIFT = 1.05f;

    private Glass() {}

    /** Paints the pill for this state with this corner radius (dp, of the pill itself). */
    static void paint(TextView view, int state, float radiusDp) {
        float density = view.getResources().getDisplayMetrics().density;
        int halo = Math.round(HALO_DP * density);
        if (view.getTag(R.id.glassPadded) == null) {
            view.setTag(R.id.glassPadded, Boolean.TRUE);
            view.setPadding(view.getPaddingLeft() + halo, view.getPaddingTop() + halo,
                    view.getPaddingRight() + halo, view.getPaddingBottom() + halo);
        }
        view.setBackground(pill(state, radiusDp * density, halo));
        view.setTextColor(text(state));
    }

    static Drawable pill(int state, float radius, int halo) {
        GradientDrawable body = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, body(state));
        body.setCornerRadius(radius);
        float px = halo / HALO_DP;
        if (state == PICKED) body.setStroke(Math.max(2, Math.round(1.5f * px)), 0xD9FFFFFF);
        else if (state == REST) body.setStroke(Math.max(1, Math.round(px)), 0x30FFFFFF);
        else if (state == MUTED) body.setStroke(Math.max(1, Math.round(px)), 0x24FFFFFF);
        else body.setStroke(Math.max(1, Math.round(px)), 0x29000000);
        if (state != FOCUSED) {
            LayerDrawable layers = new LayerDrawable(new Drawable[]{body});
            layers.setLayerInset(0, halo, halo, halo, halo);
            return layers;
        }
        GradientDrawable outer = new GradientDrawable();
        outer.setCornerRadius(radius + halo);
        outer.setColor(0x47FFFFFF);
        GradientDrawable inner = new GradientDrawable();
        inner.setCornerRadius(radius + halo / 2f);
        inner.setColor(0x8CFFFFFF);
        LayerDrawable layers = new LayerDrawable(new Drawable[]{outer, inner, body});
        int half = halo / 2;
        layers.setLayerInset(1, half, half, half, half);
        layers.setLayerInset(2, halo, halo, halo, halo);
        return layers;
    }

    private static int[] body(int state) {
        switch (state) {
            case FOCUSED: return new int[]{0xFFFFFFFF, 0xFFE6E9F0};
            case PICKED: return new int[]{0x57FFFFFF, 0x33FFFFFF};
            case MUTED: return new int[]{0x14FFFFFF, 0x0AFFFFFF};
            default: return new int[]{0x29FFFFFF, 0x0FFFFFFF};
        }
    }

    static int text(int state) {
        switch (state) {
            case FOCUSED: return 0xFF101018;
            case PICKED: return 0xFFFFFFFF;
            case MUTED: return 0x99FFFFFF;
            default: return 0xE0FFFFFF;
        }
    }

    /** The focused pill grows a little; others settle back. */
    static void lift(View view, boolean focused, float scale) {
        float to = focused ? scale : 1f;
        if (Math.abs(view.getScaleX() - to) < 0.005f) return;
        view.animate().scaleX(to).scaleY(to).setDuration(focused ? 150 : 120).start();
    }
}
