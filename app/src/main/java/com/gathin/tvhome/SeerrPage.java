package com.gathin.tvhome;

import android.app.Activity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.TextView;

import java.net.URI;

/** Seerr's address and key, asked for once on the Discover tab, and the way into a title. */
final class SeerrPage {
    private static boolean checking;

    private SeerrPage() {}

    static void bind(Activity activity) {
        EditText url = activity.findViewById(R.id.seerrUrl);
        EditText key = activity.findViewById(R.id.seerrKey);
        if (url != null) {
            URI saved = SeerrClient.origin(activity);
            url.setText(saved != null ? saved.toString() : activity.getString(R.string.seerr_url_hint));
        }
        if (key != null) {
            key.setOnEditorActionListener((v, actionId, event) -> {
                if (actionId == EditorInfo.IME_ACTION_DONE) {
                    save(activity);
                    return true;
                }
                return false;
            });
        }
        refresh(activity);
    }

    static void onShow(Activity activity) {
        refresh(activity);
    }

    private static void refresh(Activity activity) {
        boolean ready = SeerrClient.ready(activity);
        View setup = activity.findViewById(R.id.searchSetup);
        if (setup != null) setup.setVisibility(ready ? View.GONE : View.VISIBLE);
    }

    private static void save(Activity activity) {
        EditText url = activity.findViewById(R.id.seerrUrl);
        EditText key = activity.findViewById(R.id.seerrKey);
        TextView notice = activity.findViewById(R.id.seerrSetupNotice);
        if (url == null || key == null || checking) return;
        if (SeerrUrl.parse(url.getText().toString()) == null) {
            if (notice != null) notice.setText(R.string.house_url_rejected);
            return;
        }
        String secret = key.getText().toString().trim();
        if (secret.isEmpty()) return;
        LightsPage.hideIme(key);
        checking = true;
        if (notice != null) notice.setText(R.string.seerr_checking);
        SeerrClient.connect(activity, url.getText().toString(), secret, error -> {
            checking = false;
            if (error == null) {
                key.setText("");
                if (notice != null) notice.setText("");
                refresh(activity);
                SeerrShelves.load(activity);
                DiscoverPage.onPage(activity, TopTabs.showingSearch());
                FocusRows.focus(DiscoverPage.focusTarget());
                return;
            }
            if (notice == null) return;
            if ("refused".equals(error)) notice.setText(R.string.seerr_refused);
            else if ("rejected".equals(error)) notice.setText(R.string.house_url_rejected);
            else notice.setText(R.string.seerr_failed);
        });
    }

    /** Poster rows and search results open the detail panel. Play and request happen there. */
    static void open(Activity activity, SeerrClient.Hit hit) {
        SeerrDetail.show(activity, hit, null);
    }

    /** Opens the title in Plex on its details page (PlexLink). */
    static void play(Activity activity, SeerrClient.Hit hit) {
        PlexLink.open(activity, hit);
    }
}
