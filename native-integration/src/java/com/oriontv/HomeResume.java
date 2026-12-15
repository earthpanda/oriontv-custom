package com.oriontv;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;

import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

import okhttp3.HttpUrl;

final class HomeResume {
    static final class Record {
        final String key, title, source, id, cover, action;
        final long position, duration, saved;
        final int episode;

        Record(String key, String title, String source, String id, String cover, String action,
               long position, long duration, long saved, int episode) {
            this.key = key;
            this.title = title;
            this.source = source;
            this.id = id;
            this.cover = cover;
            this.action = action;
            this.position = position;
            this.duration = duration;
            this.saved = saved;
            this.episode = episode;
        }
    }

    private static final Map<String, Record> actions = new HashMap<>();

    static synchronized void clear() {
        actions.clear();
    }

    static synchronized List<Record> read(Context context, String server) {
        if (server.isEmpty()) {
            clear();
            return Collections.emptyList();
        }
        File storage = context.getDatabasePath("RKStorage");
        List<Record> records = new ArrayList<>();
        try (SQLiteDatabase db = SQLiteDatabase.openDatabase(storage.getPath(), null, SQLiteDatabase.OPEN_READONLY);
             Cursor cursor = db.query("catalystLocalStorage", new String[]{"value"}, "key=?",
                     new String[]{"mytv_play_records"}, null, null, null)) {
            if (!cursor.moveToFirst()) {
                clear();
                return Collections.emptyList();
            }
            JSONObject stored = new JSONObject(cursor.getString(0));
            Iterator<String> keys = stored.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                int separator = key.indexOf('+');
                JSONObject value = stored.optJSONObject(key);
                if (separator <= 0 || separator == key.length() - 1 || key.length() > 400 || value == null) continue;
                String title = value.optString("title", "").trim();
                long position = value.optLong("play_time");
                long duration = value.optLong("total_time");
                int episode = value.optInt("index");
                if (title.isEmpty() || title.length() > 64 || position <= 0 || position > Long.MAX_VALUE / 1000
                        || duration <= position
                        || episode <= 0 || title.matches(".*[\\p{Cc}\\u202a-\\u202e\\u2066-\\u2069].*")) continue;
                String action = "resume-" + HomeCatalog.digest(server + "\n" + key);
                records.add(new Record(key, title, key.substring(0, separator), key.substring(separator + 1),
                        value.optString("cover", ""), action, position, duration, value.optLong("save_time"), episode));
            }
        } catch (Exception unavailable) {
            clear();
            return Collections.emptyList();
        }
        Collections.sort(records, (left, right) -> Long.compare(right.saved, left.saved));
        List<Record> selected = new ArrayList<>();
        Set<String> titles = new HashSet<>();
        for (Record record : records) {
            if (titles.add(record.title.toLowerCase(java.util.Locale.ROOT))) selected.add(record);
            if (selected.size() == 3) break;
        }
        actions.clear();
        for (Record record : selected) {
            actions.put(record.action, record);
            HttpUrl endpoint = HttpUrl.parse(server);
            HttpUrl poster = HttpUrl.parse(record.cover);
            if (endpoint != null && poster != null && poster.username().isEmpty() && poster.password().isEmpty()) {
                HttpUrl proxy = endpoint.newBuilder().addPathSegments("api/image-proxy")
                        .addQueryParameter("url", poster.toString()).build();
                HomeCatalog.saveCoverAsync(context, new HomeCatalog.Film(record.title, "", record.action, proxy));
            }
        }
        return selected;
    }

    static synchronized Record resolve(Context context, String action) {
        Record record = actions.get(action);
        if (record != null) return record;
        read(context, HomeCatalog.settings(context).server);
        return actions.get(action);
    }

    static Uri coverUri(Context context, Record record) {
        if (!HomeCatalog.coverFile(context, record.action).isFile()) return null;
        return new Uri.Builder().scheme("content").authority(context.getPackageName() + ".homeimages")
                .appendPath("cover").appendPath(record.action).build();
    }
}
