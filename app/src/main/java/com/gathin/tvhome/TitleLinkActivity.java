package com.gathin.tvhome;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

/**
 * Receives {@code tvhome://title/...} (see TitleLink), checks it, and brings Home forward on that
 * title's page. A link in any other shape is dropped without opening anything. No UI of its own.
 */
public class TitleLinkActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent in = getIntent();
        TitleLink link = in == null || in.getData() == null ? null : TitleLink.parse(in.getDataString());
        if (link != null) {
            startActivity(new Intent(this, MainActivity.class)
                    .setAction(TitleLink.ACTION)
                    .putExtra(TitleLink.EXTRA_TYPE, link.type)
                    .putExtra(TitleLink.EXTRA_ID, link.id)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        }
        finish();
    }
}
