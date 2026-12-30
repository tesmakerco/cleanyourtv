package com.gathin.tvhome;

import android.app.Activity;

import java.util.ArrayList;
import java.util.List;

/**
 * One catalog, fetched a page at a time.
 * Discover's shelves each hold a pager. Home's library rows do too.
 * The next page starts while focus is still above the last row, or near the end of a row.
 */
final class RowPager {
    /** Close to three rows of a poster page. */
    static final int TAKE = 18;
    /** Stop a catalog that never reports an end. */
    private static final int PAGE_CAP = 30;

    static final class Batch {
        final List<SeerrClient.Hit> hits;
        final boolean more;
        Batch(List<SeerrClient.Hit> hits, boolean more) {
            this.hits = hits == null ? new ArrayList<>() : hits;
            this.more = more && !this.hits.isEmpty();
        }
    }

    interface Query {
        void fetch(Activity activity, int page, Cb cb);
    }

    interface Cb {
        void onBatch(Batch batch, String error);
    }

    private int generation;
    private int nextPage = 1;
    private boolean more = true;
    private boolean busy;

    /** Drop any page already on the way. The next prefetch asks for page 1. */
    void reset() {
        generation++;
        nextPage = 1;
        more = true;
        busy = false;
    }

    /** Page 1 is already on screen. The next prefetch asks for {@code page}. */
    void startAt(int page) {
        reset();
        nextPage = Math.max(1, page);
    }

    /** The next page this catalog would ask for. Page 1 is already on screen when this is 2. */
    int pending() {
        return nextPage;
    }

    /** True when a later page of this same list can still be asked for. */
    boolean more() {
        return more && nextPage <= PAGE_CAP;
    }

    /** Fetch the next page unless one is already on the way, or the catalog ended. */
    boolean prefetch(Activity activity, Query query, Cb cb) {
        if (activity == null || query == null || cb == null || !more || busy || nextPage > PAGE_CAP) return false;
        busy = true;
        int page = nextPage;
        int gen = generation;
        query.fetch(activity, page, (batch, error) -> {
            if (gen != generation || activity.isDestroyed()) return;
            busy = false;
            Batch got = batch == null ? new Batch(null, false) : batch;
            if (error != null || got.hits.isEmpty()) {
                more = false;
                cb.onBatch(got, error);
                return;
            }
            nextPage = page + 1;
            more = got.more;
            cb.onBatch(got, null);
        });
        return true;
    }
}
