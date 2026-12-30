package com.gathin.tvhome;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The one outside link this launcher answers: {@code tvhome://title/movie/<tmdb id>} or
 * {@code tvhome://title/tv/<tmdb id>}. It opens that title's page, where a person can press Play,
 * Request or Trailer. Nothing is played or requested by the link itself.
 *
 * A voice assistant can send it through Home Assistant's Android TV Remote ("open this title on the TV"). The shape is
 * strict on purpose: a kind, a number, and nothing else. No text, no address, no query, no fragment.
 */
final class TitleLink {

    static final String ACTION = "com.gathin.tvhome.action.OPEN_TITLE";
    static final String EXTRA_TYPE = "type";
    static final String EXTRA_ID = "id";

    private static final Pattern SHAPE = Pattern.compile("^tvhome://title/(movie|tv)/([1-9][0-9]{0,8})$");

    final String type;
    final int id;

    private TitleLink(String type, int id) {
        this.type = type;
        this.id = id;
    }

    /** The title a link names, or null for anything that is not exactly that shape. */
    static TitleLink parse(String uri) {
        if (uri == null) return null;
        Matcher m = SHAPE.matcher(uri);
        if (!m.matches()) return null;
        return of(m.group(1), Integer.parseInt(m.group(2)));
    }

    /** The same check for the kind and number once they are intent extras. */
    static TitleLink of(String type, int id) {
        if (!"movie".equals(type) && !"tv".equals(type)) return null;
        if (id <= 0 || id > 999_999_999) return null;
        return new TitleLink(type, id);
    }
}
