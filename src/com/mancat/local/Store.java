package com.mancat.local;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import com.grack.nanojson.JsonParser;
import com.grack.nanojson.JsonWriter;

final class Store {

    private final SQLiteDatabase db;
    private final java.util.concurrent.atomic.AtomicLong writes = new java.util.concurrent.atomic.AtomicLong();
    private final java.util.Map<String, Object[]> small = java.util.Collections.synchronizedMap(new java.util.LinkedHashMap<String, Object[]>(256, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(java.util.Map.Entry<String, Object[]> e) {
            return size() > 4000;
        }
    });

    Store(Context c) {
        db = SQLiteDatabase.openOrCreateDatabase(new java.io.File(c.getCacheDir(), "catalog.db"), null);
        db.enableWriteAheadLogging();
        db.execSQL("create table if not exists cache (key text primary key, value text not null, at integer not null)");
    }

    private void changed(String key) {
        writes.incrementAndGet();
        if (key == null) small.clear();
        else small.remove(key);
    }

    static long now() {
        return System.currentTimeMillis() / 1000;
    }

    Object get(String key, long ttl) {
        Object[] hit = small.get(key);
        if (hit != null) return ttl > 0 && now() - (Long) hit[1] > ttl ? null : hit[0];
        long seen = writes.get();
        try (Cursor c = db.rawQuery("select value, at from cache where key = ?", new String[]{key})) {
            if (!c.moveToFirst()) return null;
            long at = c.getLong(1);
            if (ttl > 0 && now() - at > ttl) return null;
            Object o = JsonParser.any().from(c.getString(0));
            if ((o instanceof String || o instanceof Number || o instanceof Boolean) && writes.get() == seen) small.put(key, new Object[]{o, at});
            return o;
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
        changed(key);
    }

    synchronized void putAll(java.util.Map<String, ?> values) {
        if (values.isEmpty()) return;
        long at = now();
        db.beginTransactionNonExclusive();
        try {
            for (java.util.Map.Entry<String, ?> e : values.entrySet()) {
                ContentValues v = new ContentValues();
                v.put("key", e.getKey());
                v.put("value", JsonWriter.string(e.getValue()));
                v.put("at", at);
                db.insertWithOnConflict("cache", null, v, SQLiteDatabase.CONFLICT_REPLACE);
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
            for (String k : values.keySet()) changed(k);
        }
    }

    synchronized void putStaleIfMissing(String key, String json) {
        ContentValues v = new ContentValues();
        v.put("key", key);
        v.put("value", json);
        v.put("at", 1L);
        db.insertWithOnConflict("cache", null, v, SQLiteDatabase.CONFLICT_IGNORE);
        changed(key);
    }

    synchronized void forget(String marker, String... patterns) {
        if (get(marker, 0) == null) for (String p : patterns) db.delete("cache", "key like ?", new String[]{p});
        changed(null);
        put(marker, 1);
    }

    synchronized void clear() {
        db.delete("cache", null, null);
        changed(null);
    }

    synchronized void trim(long olderThan) {
        db.delete("cache", "at < ?", new String[]{String.valueOf(now() - olderThan)});
        changed(null);
    }
}
