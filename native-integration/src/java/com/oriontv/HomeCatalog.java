package com.oriontv;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;

import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

final class HomeCatalog {
    static final class Settings {
        final String server;
        final boolean hasLive;

        Settings(String server, boolean hasLive) {
            this.server = server;
            this.hasLive = hasLive;
        }
    }

    static final class Film {
        final String title;
        final String rating;
        final String action;
        final HttpUrl poster;

        Film(String title, String rating, String action, HttpUrl poster) {
            this.title = title;
            this.rating = rating;
            this.action = action;
            this.poster = poster;
        }
    }

    private static final ExecutorService REFRESH = Executors.newSingleThreadExecutor();
    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .callTimeout(5, TimeUnit.SECONDS)
            .build();
    private static String currentServer = "";
    private static long nextRefresh;
    private static long expires;
    private static boolean refreshing;
    private static List<Film> current = Collections.emptyList();

    static Settings settings(Context context) {
        File storage = context.getDatabasePath("RKStorage");
        if (!storage.isFile()) return new Settings("", false);
        try (SQLiteDatabase db = SQLiteDatabase.openDatabase(storage.getPath(), null, SQLiteDatabase.OPEN_READONLY);
             Cursor data = db.query("catalystLocalStorage", new String[]{"value"}, "key=?",
                     new String[]{"mytv_settings"}, null, null, null)) {
            if (data.moveToFirst()) {
                JSONObject saved = new JSONObject(data.getString(0));
                String server = saved.optString("apiBaseUrl").trim();
                HttpUrl endpoint = HttpUrl.parse(server);
                if (endpoint == null || !endpoint.username().isEmpty() || !endpoint.password().isEmpty()
                        || endpoint.query() != null || endpoint.fragment() != null) server = "";
                return new Settings(server.replaceAll("/+$", ""), !saved.optString("m3uUrl").trim().isEmpty());
            }
        } catch (Exception unavailable) {
            // A fresh installation or a storage migration can lack this row.
        }
        return new Settings("", false);
    }

    static synchronized List<Film> current(Context context, String server) {
        if (!server.equals(currentServer)) {
            currentServer = server;
            current = Collections.emptyList();
            nextRefresh = 0;
            expires = 0;
        }
        long now = SystemClock.elapsedRealtime();
        if (!server.isEmpty() && !refreshing && now >= nextRefresh) {
            refreshing = true;
            Context app = context.getApplicationContext();
            REFRESH.execute(() -> refresh(app, server));
        }
        return now < expires ? current : Collections.emptyList();
    }

    private static void refresh(Context context, String server) {
        ArrayList<Film> films = new ArrayList<>();
        try {
            Set<String> titles = new HashSet<>();
            HttpUrl endpoint = HttpUrl.get(server);
            collect(endpoint, "tv", "热门", films, titles);
            collect(endpoint, "movie", "热门", films, titles);
            collect(endpoint, "movie", "top250", films, titles);
        } catch (Exception unavailable) {
            // Keep working cards when the configured source is unreachable or requires sign-in.
        }
        synchronized (HomeCatalog.class) {
            refreshing = false;
            if (!server.equals(currentServer)) return;
            long now = SystemClock.elapsedRealtime();
            nextRefresh = now + (films.isEmpty() ? 30_000 : 180_000);
            if (!films.isEmpty()) {
                current = Collections.unmodifiableList(films);
                expires = now + 300_000;
            }
        }
        for (Film film : films) {
            synchronized (HomeCatalog.class) {
                if (!server.equals(currentServer)) return;
            }
            saveCover(context, film);
        }
        pruneCovers(context);
    }

    private static void collect(HttpUrl endpoint, String type, String tag, List<Film> films, Set<String> titles) {
        if (films.size() >= 24) return;
        HttpUrl url = endpoint.newBuilder().addPathSegments("api/douban")
                .addQueryParameter("type", type).addQueryParameter("tag", tag)
                .addQueryParameter("pageSize", "12").addQueryParameter("pageStart", "0").build();
        try {
            byte[] body = download(url, 128 * 1024, false);
            JSONArray list = new JSONObject(new String(body, StandardCharsets.UTF_8)).optJSONArray("list");
            if (list == null) return;
            int limit = Math.min(24, films.size() + 8);
            for (int index = 0; index < list.length() && films.size() < limit; index++) {
                JSONObject value = list.optJSONObject(index);
                if (value == null) continue;
                String title = clean(value.optString("title"), 64);
                if (title.isEmpty() || !titles.add(title)) continue;
                HttpUrl poster = HttpUrl.parse(value.optString("poster"));
                if (poster != null && (!poster.username().isEmpty() || !poster.password().isEmpty()
                        || !(poster.isHttps() && poster.host().endsWith(".doubanio.com")
                        || poster.scheme().equals(endpoint.scheme()) && poster.host().equals(endpoint.host())
                        && poster.port() == endpoint.port()))) poster = null;
                String rating = clean(value.optString("rate"), 12);
                films.add(new Film(title, rating, "film-" + digest(endpoint + "\n" + title), poster));
            }
        } catch (Exception unavailable) {
            // Each category can fail independently.
        }
    }

    private static String clean(String value, int maxChars) {
        String compact = value.replaceAll("[\\p{Cc}\\u202a-\\u202e\\u2066-\\u2069]", "").trim();
        if (compact.length() <= maxChars) return compact;
        if (Character.isHighSurrogate(compact.charAt(maxChars - 1))) maxChars--;
        return compact.substring(0, maxChars);
    }

    static String digest(String value) throws Exception {
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        StringBuilder result = new StringBuilder(32);
        for (int index = 0; index < 16; index++) result.append(String.format(Locale.ROOT, "%02x", hash[index] & 255));
        return result.toString();
    }

    private static byte[] download(HttpUrl url, int limit, boolean image) throws IOException {
        try (Response response = HTTP.newCall(new Request.Builder().url(url).build()).execute()) {
            ResponseBody body = response.body();
            if (!response.isSuccessful() || body == null || body.contentLength() > limit
                    || (image && (body.contentType() == null || !"image".equals(body.contentType().type())))) {
                throw new IOException("Unexpected response");
            }
            try (InputStream input = body.byteStream(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                for (int count; (count = input.read(buffer)) != -1; ) {
                    if (output.size() + count > limit) throw new IOException("Response too large");
                    output.write(buffer, 0, count);
                }
                return output.toByteArray();
            }
        }
    }

    private static void saveCover(Context context, Film film) {
        if (film.poster == null) return;
        File file = coverFile(context, film.action);
        if (file.isFile()) {
            file.setLastModified(System.currentTimeMillis());
            return;
        }
        File temp = new File(file.getParentFile(), file.getName() + ".tmp");
        Bitmap bitmap = null;
        try {
            byte[] data = download(film.poster, 2 * 1024 * 1024, true);
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, options);
            if (options.outWidth <= 0 || options.outHeight <= 0
                    || options.outWidth > 8192 || options.outHeight > 8192) return;
            options.inJustDecodeBounds = false;
            options.inSampleSize = 1;
            while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > 960) options.inSampleSize *= 2;
            bitmap = BitmapFactory.decodeByteArray(data, 0, data.length, options);
            if (bitmap == null) return;
            file.getParentFile().mkdirs();
            try (FileOutputStream output = new FileOutputStream(temp)) {
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 84, output)) return;
            }
            temp.renameTo(file);
        } catch (Exception unavailable) {
            // The card uses its installed artwork until a cover is ready.
        } finally {
            if (bitmap != null) bitmap.recycle();
            temp.delete();
        }
    }

    static void saveCoverAsync(Context context, Film film) {
        Context app = context.getApplicationContext();
        REFRESH.execute(() -> saveCover(app, film));
    }

    private static void pruneCovers(Context context) {
        File[] images = coverFile(context, "unused").getParentFile().listFiles();
        if (images == null || images.length <= 32) return;
        java.util.Arrays.sort(images, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        for (int index = 32; index < images.length; index++) images[index].delete();
    }

    static File coverFile(Context context, String action) {
        return new File(new File(context.getCacheDir(), "home-covers"), action + ".jpg");
    }

    static Uri coverUri(Context context, Film film) {
        if (!coverFile(context, film.action).isFile()) return null;
        return new Uri.Builder().scheme("content").authority(context.getPackageName() + ".homeimages")
                .appendPath("cover").appendPath(film.action).build();
    }

    static String titleFor(Context context, String action) {
        if (action == null || !action.matches("film-[0-9a-f]{32}")) return null;
        Settings settings = settings(context);
        synchronized (HomeCatalog.class) {
            if (settings.server.isEmpty() || !settings.server.equals(currentServer)
                    || SystemClock.elapsedRealtime() >= expires) return null;
            for (Film film : current) if (film.action.equals(action)) return film.title;
        }
        return null;
    }
}
