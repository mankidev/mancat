package com.mancat.local;

import com.grack.nanojson.JsonArray;
import com.grack.nanojson.JsonObject;

import java.io.IOException;

final class Jikan {

    private static final String API = "https://api.jikan.moe/v4/manga/";

    private Jikan() {
    }

    static JsonObject info(Store store, int mal) throws IOException {
        String key = "jk1:" + mal;
        Object hit = store.get(key, 86400);
        if (hit instanceof JsonObject) return J.copy((JsonObject) hit);
        JsonObject d = J.o(Net.json(API + mal + "/full", null, 1), "data");
        if (d == null) throw new IOException("jikan empty");
        JsonArray staff = new JsonArray();
        for (Object a : J.a(d, "authors")) staff.add(J.obj("name", flip(J.s(a, "name")), "role", "Story & Art", "aid", 0));
        JsonArray cast = new JsonArray();
        try {
            for (Object c : J.a(Net.json(API + mal + "/characters", null, 1), "data")) {
                JsonObject ch = J.o(c, "character");
                String img = J.s(J.o(J.o(ch, "images"), "jpg"), "image_url");
                if (img != null && img.contains("questionmark")) img = null;
                cast.add(J.obj("character", flip(J.s(ch, "name")), "characterImage", img, "main", "Main".equals(J.s(c, "role"))));
            }
        } catch (IOException ignored) {
        }
        JsonObject pub = J.o(d, "published");
        double score = J.d(d, "score", 0);
        JsonObject out = J.obj("score", (int) Math.round(score * 10), "chapters", J.n(d, "chapters"), "volumes", J.n(d, "volumes"),
                "start", day(J.s(pub, "from")), "end", day(J.s(pub, "to")), "staff", staff, "cast", cast,
                "synopsis", clean(J.s(d, "synopsis")));
        store.put(key, out);
        return J.copy(out);
    }

    private static String flip(String name) {
        if (name == null) return "";
        int comma = name.indexOf(", ");
        return comma > 0 ? name.substring(comma + 2) + " " + name.substring(0, comma) : name;
    }

    private static String day(String iso) {
        return iso == null || iso.length() < 10 ? null : iso.substring(0, 10);
    }

    private static String clean(String text) {
        if (text == null) return "";
        int cut = text.indexOf("[Written by MAL Rewrite]");
        if (cut > 0) text = text.substring(0, cut);
        cut = text.indexOf("(Source:");
        if (cut > 0) text = text.substring(0, cut);
        return text.replaceAll("\n{3,}", "\n\n").trim();
    }
}
