package com.mancat.api;

import com.grack.nanojson.JsonObject;

public final class Episode {

    public final int index;
    public final int season;
    public final int number;
    public final String title;
    public final String overview;
    public final String still;
    public final String air;
    public final boolean upcoming;

    Episode(JsonObject o) {
        index = o.getInt("index", 0);
        season = o.getInt("season", 0);
        number = o.getInt("number", 0);
        title = o.getString("title", "");
        overview = o.getString("overview", "");
        still = o.getString("still", null);
        air = o.getString("air", null);
        upcoming = o.getBoolean("upcoming", false);
    }

    public String label() {
        return com.mancat.app.L.f("Episode %s", index);
    }

    public String labelWithTitle() {
        return title.isEmpty() ? label() : label() + ": " + title;
    }
}
