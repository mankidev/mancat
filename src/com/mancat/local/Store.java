package com.mancat.local;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import com.grack.nanojson.JsonParser;
import com.grack.nanojson.JsonWriter;

final class Store {

    private final SQLiteDatabase db;

    Store(Context c) {
        db = SQLiteDatabase.openOrCreateDatabase(new java.io.File(c.getCacheDir(), "catalog.db"), null);
        db.execSQL("create table if not exists cache (key text primary key, value text not null, at integer not null)");
    }

    static long now() {
        return System.currentTimeMillis() / 1000;
    }

    synchronized Object get(String key, long ttl) {
        try (Cursor c = db.rawQuery("select value, at from cache where key = ?", new String[]{key})) {
            if (!c.moveToFirst()) return null;
            if (ttl > 0 && now() - c.getLong(1) > ttl) return null;
            return JsonParser.any().from(c.getString(0));
        } catch (Exception e) {
            return null;
        }
    }

    synchronized void put(String key, Object value) {
        ContentValues v = new ContentValues();
        v.put("key", key);
        v.put("value", JsonWriter.string(value));
        v.put("at", now());
        db.insertWithOnConflict("cache", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    synchronized void putStaleIfMissing(String key, String json) {
        ContentValues v = new ContentValues();
        v.put("key", key);
        v.put("value", json);
        v.put("at", 1L);
        db.insertWithOnConflict("cache", null, v, SQLiteDatabase.CONFLICT_IGNORE);
    }

    synchronized void forget(String marker, String... patterns) {
        if (get(marker, 0) == null) for (String p : patterns) db.delete("cache", "key like ?", new String[]{p});
        put(marker, 1);
    }

    synchronized void clear() {
        db.delete("cache", null, null);
    }

    synchronized void trim(long olderThan) {
        db.delete("cache", "at < ?", new String[]{String.valueOf(now() - olderThan)});
    }
}
