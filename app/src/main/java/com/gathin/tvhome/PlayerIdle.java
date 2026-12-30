package com.gathin.tvhome;

import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Opens the existing screensaver after home_idle_clock_minutes on a quiet YouTube, Plezy, or Plex
 * screen, including YouTube left on its home screen. Uses the notification listener Home already
 * has. If that listener is not enabled, this does nothing and does not ask for it. A moving
 * playhead, or audio with no session, stays uncovered. F1 stays uncovered when
 * {@link PlaybackIdle#coverF1} is false. The system idle timer is not used: YouTube resets it.
 */
final class PlayerIdle {
    private static final Handler HANDLER = new Handler(Looper.getMainLooper());
    private static final List<MediaController> CONTROLLERS = new ArrayList<>();
    private static final Runnable TICK = PlayerIdle::evaluate;

    private static final MediaController.Callback CALLBACK = new MediaController.Callback() {
        @Override
        public void onPlaybackStateChanged(PlaybackState state) {
            evaluate();
        }

        @Override
        public void onSessionDestroyed() {
            refresh();
        }
    };

    private static final MediaSessionManager.OnActiveSessionsChangedListener LISTENER =
            controllers -> HANDLER.post(() -> bind(controllers));

    private static MediaSessionManager sessions;
    private static ComponentName listenerName;
    private static Context appContext;
    private static boolean attached;
    /** Last resumed package from usage stats, so a long stay in one app still counts. */
    private static String usageFront;
    private static String lastReport;
    private static long idleMs;
    private static long quietSince;
    private static long lastInput;
    private static long reopenAfter;
    private static boolean homeVisible;
    private static boolean autoOpen;
    /** Reported position and the moment it last changed, per player package. */
    private static final Map<String, Seen> SEEN = new HashMap<>();

    private static final class Seen {
        final long raw;
        final long updated;
        final long since;

        Seen(long raw, long updated, long since) {
            this.raw = raw;
            this.updated = updated;
            this.since = since;
        }
    }

    private PlayerIdle() {}

    /** From GuardRevival once the listener is connected. Safe to call again after stop(). */
    static void attach(Context context) {
        if (attached || context == null) return;
        Context app = context.getApplicationContext();
        int minutes;
        try {
            minutes = Config.load(app).homeIdleClockMinutes;
        } catch (RuntimeException e) {
            return;
        }
        if (minutes <= 0) {
            attached = true;
            return;
        }
        idleMs = minutes * 60_000L;
        appContext = app;
        try {
            MediaSessionManager manager = app.getSystemService(MediaSessionManager.class);
            if (manager == null) return;
            listenerName = new ComponentName(app, GuardRevival.class);
            manager.addOnActiveSessionsChangedListener(LISTENER, listenerName);
            sessions = manager;
            attached = true;
            bind(manager.getActiveSessions(listenerName));
        } catch (SecurityException e) {
            // The listener is not enabled. Do not request it.
            attached = true;
            sessions = null;
            Log.i("PlayerIdle", "listener-unavailable");
        }
    }

    static void stop() {
        HANDLER.removeCallbacks(TICK);
        MediaSessionManager manager = sessions;
        sessions = null;
        if (manager != null) {
            try {
                manager.removeOnActiveSessionsChangedListener(LISTENER);
            } catch (RuntimeException ignored) {
            }
        }
        clearControllers();
        attached = false;
        autoOpen = false;
        quietSince = 0;
        reopenAfter = 0;
        appContext = null;
        usageFront = null;
        lastReport = null;
    }

    /** Any key the accessibility helper already sees. It is not consumed here. */
    static void noteInteraction() {
        lastInput = SystemClock.elapsedRealtime();
        // While Home is in front the answer is always "hold", and working that out asks every media
        // session for its state on Home's own thread, for every key. Leaving Home posts a tick.
        if (homeVisible) return;
        HANDLER.post(TICK);
    }

    static void homeVisible(boolean visible) {
        homeVisible = visible;
        HANDLER.post(TICK);
    }

    /** The screensaver's own window. auto is true only when this class opened it. */
    static void artShowing(boolean auto) {
        autoOpen = auto;
        HANDLER.post(TICK);
    }

    /** The still closed. A paused player waits the full idle time before it can come back. */
    static void closed() {
        autoOpen = false;
        long now = SystemClock.elapsedRealtime();
        quietSince = now;
        if (idleMs > 0) reopenAfter = now + idleMs;
        HANDLER.post(TICK);
    }

    static void onFront() {
        HANDLER.post(TICK);
    }

    private static void refresh() {
        MediaSessionManager manager = sessions;
        ComponentName name = listenerName;
        if (manager == null || name == null) return;
        try {
            bind(manager.getActiveSessions(name));
        } catch (SecurityException ignored) {
            // Listener dropped. Leave the still alone.
        }
    }

    private static void bind(List<MediaController> fresh) {
        clearControllers();
        if (fresh != null) {
            for (MediaController controller : fresh) {
                if (controller == null) continue;
                controller.registerCallback(CALLBACK, HANDLER);
                CONTROLLERS.add(controller);
            }
        }
        evaluate();
    }

    private static void clearControllers() {
        for (MediaController controller : CONTROLLERS) {
            try {
                controller.unregisterCallback(CALLBACK);
            } catch (RuntimeException ignored) {
            }
        }
        CONTROLLERS.clear();
        SEEN.clear();
    }

    private static void evaluate() {
        if (!attached || sessions == null || idleMs <= 0) return;
        try {
            long now = SystemClock.elapsedRealtime();
            List<PlaybackIdle.Snap> snaps = new ArrayList<>();
            Set<String> live = new HashSet<>();
            for (MediaController controller : CONTROLLERS) {
                String pkg = controller.getPackageName();
                if (pkg == null) pkg = "";
                PlaybackState state = controller.getPlaybackState();
                int code = state == null ? PlaybackIdle.NONE : state.getState();
                long shown = state == null ? 0 : state.getPosition();
                float speed = state == null ? 0f : state.getPlaybackSpeed();
                long updated = state == null ? 0 : state.getLastPositionUpdateTime();
                long raw = PlaybackIdle.rawPosition(code, shown, speed, updated, now);
                Seen prior = SEEN.get(pkg);
                boolean stalled = false;
                if (prior == null || prior.raw != raw || prior.updated != updated) {
                    SEEN.put(pkg, new Seen(raw, updated, now));
                } else {
                    stalled = PlaybackIdle.frozen(code, now, prior.since);
                }
                live.add(pkg);
                snaps.add(new PlaybackIdle.Snap(pkg, code, stalled));
            }
            SEEN.keySet().retainAll(live);
            boolean known = HomeKeyService.frontKnown();
            String front = HomeKeyService.frontApp();
            if (!known) {
                String usage = usageFront();
                if (usage != null && !usage.isEmpty()) {
                    known = true;
                    front = usage;
                }
            }
            boolean audible = musicActive();
            PlaybackIdle.Status status = PlaybackIdle.step(now, quietSince, lastInput, idleMs, reopenAfter,
                    homeVisible, known, front, autoOpen, ClockActivity.isUp(), audible, snaps);
            report(front, audible, snaps.size(), status);
            if (status.busy) reopenAfter = 0;
            quietSince = status.quietSince;
            if (status.action == PlaybackIdle.DISMISS) ClockActivity.dismissAuto();
            if (status.action == PlaybackIdle.OPEN && !ClockActivity.isUp()) {
                autoOpen = true;
                if (!openArt()) {
                    autoOpen = false;
                    quietSince = now;
                    reopenAfter = now + 60_000L;
                }
            }
            schedule(now);
        } catch (RuntimeException ignored) {
            // A session binder died. The next change tries again.
        }
    }

    private static void schedule(long now) {
        HANDLER.removeCallbacks(TICK);
        long delay = 30_000L;
        long mark = quietSince;
        if (lastInput > mark) mark = lastInput;
        if (mark > 0 && idleMs > 0) {
            long remain = idleMs - (now - mark);
            if (remain < delay) delay = Math.max(remain, 1_000L);
        }
        if (reopenAfter > now) {
            long remain = reopenAfter - now;
            if (remain < delay) delay = Math.max(remain, 1_000L);
        }
        HANDLER.postDelayed(TICK, delay);
    }

    /** The activity that last came forward. Empty until usage stats can be read. */
    private static String usageFront() {
        Context context = appContext;
        if (context == null) return usageFront;
        try {
            UsageStatsManager usage = context.getSystemService(UsageStatsManager.class);
            if (usage == null) return usageFront;
            long now = System.currentTimeMillis();
            long start = usageFront == null ? now - 7L * 24 * 60 * 60 * 1000L : now - 60_000L;
            UsageEvents events = usage.queryEvents(start, now);
            if (events == null) return usageFront;
            UsageEvents.Event event = new UsageEvents.Event();
            while (events.hasNextEvent()) {
                events.getNextEvent(event);
                int type = event.getEventType();
                if (type != UsageEvents.Event.ACTIVITY_RESUMED
                        && type != UsageEvents.Event.MOVE_TO_FOREGROUND) continue;
                String pkg = event.getPackageName();
                if (pkg != null && !pkg.isEmpty()) usageFront = pkg;
            }
        } catch (RuntimeException ignored) {
            // The usage op is not granted. Leave the last package, or none.
        }
        return usageFront;
    }

    private static boolean musicActive() {
        Context context = appContext;
        if (context == null) return false;
        try {
            AudioManager audio = context.getSystemService(AudioManager.class);
            return audio != null && audio.isMusicActive();
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    /** The art screen. The accessibility helper does it when that helper is bound. Otherwise the overlay grant. */
    private static boolean openArt() {
        if (HomeKeyService.openArt(true)) return true;
        Context context = appContext;
        if (context == null || !Settings.canDrawOverlays(context)) return false;
        try {
            context.startActivity(new Intent(context, ClockActivity.class)
                    .putExtra(ClockActivity.EXTRA_AUTO, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return true;
        } catch (RuntimeException blocked) {
            Log.i("PlayerIdle", "open-blocked");
            return false;
        }
    }

    private static void report(String front, boolean audible, int sessions, PlaybackIdle.Status status) {
        String line = "front=" + front + " audible=" + audible + " sessions=" + sessions
                + " action=" + status.action + " busy=" + status.busy;
        if (line.equals(lastReport)) return;
        lastReport = line;
        Log.i("PlayerIdle", line);
    }
}
