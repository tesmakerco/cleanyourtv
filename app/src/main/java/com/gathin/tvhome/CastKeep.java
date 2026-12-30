package com.gathin.tvhome;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.IBinder;
import android.util.Log;

/**
 * Keeps the TV's Cast receiver awake. On Google TV the stock launcher holds a binding to the receiver; with
 * that launcher disabled the receiver is a cached process, Android freezes it a few seconds after it last
 * did anything, and the TV drops off phones' cast lists until an app such as YouTube wakes it. Home is
 * always running, so a binding held from here keeps the receiver out of the cached state. Nothing is sent
 * over the binding. On a TV without the receiver the bind finds nothing and this does nothing.
 */
final class CastKeep {
    private static final String TAG = "CastKeep";
    private static final String RECEIVER = "com.google.android.apps.mediashell";
    private static final String SERVICE = RECEIVER + ".CastReceiverService";
    private static final String ACTION = "com.google.cast.action.BIND";

    private static boolean bound;

    private static final ServiceConnection CONNECTION = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder service) {
            Log.i(TAG, "holding " + name.flattenToShortString());
        }

        // The receiver's process died. BIND_AUTO_CREATE brings it back and connects again by itself.
        @Override public void onServiceDisconnected(ComponentName name) {
        }

        @Override public void onBindingDied(ComponentName name) {
            // The receiver was updated or force-stopped: this binding is finished, so make a new one.
            Context context = app;
            release();
            if (context != null) hold(context);
        }

        @Override public void onNullBinding(ComponentName name) {
            // Still a binding as far as the process's importance goes. Keep it.
        }
    };

    private static Context app;

    private CastKeep() {
    }

    /** Safe to call any number of times; the first call that reaches the receiver keeps the binding. */
    static synchronized void hold(Context context) {
        if (bound) return;
        app = context.getApplicationContext();
        if (app == null) return;
        Intent intent = new Intent(ACTION).setComponent(new ComponentName(RECEIVER, SERVICE));
        try {
            bound = app.bindService(intent, CONNECTION, Context.BIND_AUTO_CREATE);
            if (!bound) app.unbindService(CONNECTION);
        } catch (RuntimeException e) {
            // Not installed, disabled, or this firmware refuses the bind.
            bound = false;
            Log.w(TAG, "cast receiver not held: " + e);
        }
    }

    private static synchronized void release() {
        if (!bound || app == null) return;
        try {
            app.unbindService(CONNECTION);
        } catch (RuntimeException ignored) {
        }
        bound = false;
    }
}
