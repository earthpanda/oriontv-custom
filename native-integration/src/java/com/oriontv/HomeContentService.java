package com.oriontv;

import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.res.XmlResourceParser;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.RemoteException;

import org.json.JSONArray;
import org.json.JSONObject;
import org.xmlpull.v1.XmlPullParser;

import java.util.List;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;

public final class HomeContentService extends Service {
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
    private static final Map<Messenger, Integer> PERSONAL_CLIENTS = new HashMap<>();
    private Messenger messenger;

    @Override
    public void onCreate() {
        super.onCreate();
        messenger = new Messenger(new Handler(Looper.getMainLooper(), this::request));
    }

    @Override
    public IBinder onBind(Intent intent) {
        return messenger.getBinder();
    }

    private boolean request(Message request) {
        Messenger reply = request.replyTo;
        if (request.what != 1 || reply == null) return true;
        int token = request.arg1;
        try {
            Bundle options = request.getData();
            ComponentName entry = new ComponentName(this, MainActivity.class);
            if (options.getInt("protocolMajor") != 1
                    || !entry.equals(ComponentName.unflattenFromString(options.getString("component", "")))) {
                return true;
            }
            boolean grid = options.getBoolean("mediaGrid");
            WORKER.execute(() -> respond(reply, token, entry, grid));
        } catch (RuntimeException invalidMessage) {
            return true;
        }
        return true;
    }

    private void respond(Messenger reply, int token, ComponentName entry, boolean grid) {
        HomeCatalog.Settings settings = HomeCatalog.settings(this);
        List<HomeResume.Record> records = HomeResume.read(this, settings.server);
        Set<String> usedTitles = new HashSet<>();
        for (HomeResume.Record record : records) usedTitles.add(record.title.toLowerCase(java.util.Locale.ROOT));
        List<HomeCatalog.Film> films = new ArrayList<>();
        for (HomeCatalog.Film film : HomeCatalog.current(this, settings.server)) {
            if (usedTitles.add(film.title.toLowerCase(java.util.Locale.ROOT))) films.add(film);
        }
        try {
            JSONArray items = new JSONArray();
            int slot = 0;
            try (XmlResourceParser xml = getResources().getXml(R.xml.home_grid)) {
                while (xml.next() != XmlPullParser.END_DOCUMENT && slot < (grid ? 9 : 6)) {
                    if (xml.getEventType() != XmlPullParser.START_TAG || !"item".equals(xml.getName())) continue;
                    int position = slot++;
                    int resumeStart = grid ? 6 : 3;
                    int resumeIndex = position - resumeStart;
                    if (!records.isEmpty() && resumeIndex >= records.size()) continue;
                    JSONObject item = new JSONObject();
                    String id = xml.getAttributeValue(null, "id");
                    String action = xml.getAttributeValue(null, "actionId");
                    String title = xml.getAttributeValue(null, "title");
                    String group = xml.getAttributeValue(null, "group");
                    int resource = xml.getAttributeResourceValue(null, "image", 0);
                    if ("feature".equals(id) && settings.hasLive) action = "live";
                    if ("lead".equals(id) && !settings.server.isEmpty()) {
                        title = "电视剧";
                        action = "series";
                    }
                    if (resource != 0) item.put("image", "android.resource://" + getPackageName() + "/" + resource);
                    boolean background = xml.getAttributeBooleanValue(null, "imageAsBackground", false);
                    HomeCatalog.Film film = resumeIndex >= 0 && !records.isEmpty() ? null : filmFor(position, films);
                    if (film != null) {
                        title = film.title;
                        action = film.action;
                        Uri cover = HomeCatalog.coverUri(this, film);
                        if (cover != null) {
                            item.put("image", cover.toString());
                        }
                        if (!film.rating.isEmpty()) item.put("subtitle", "评分 " + film.rating);
                    }
                    if (!records.isEmpty() && resumeIndex >= 0) {
                        HomeResume.Record record = records.get(resumeIndex);
                        title = record.title;
                        action = record.action;
                        Uri cover = HomeResume.coverUri(this, record);
                        if (cover != null) item.put("image", cover.toString());
                        item.put("subtitle", "第 " + record.episode + " 集");
                        item.put("progress", (double) record.position / record.duration);
                    }
                    if (grid && group != null) {
                        if (!records.isEmpty() && resumeIndex >= 0) group = "接着看";
                        else if (!films.isEmpty()) group = position < 6 ? "热播榜" : "更多推荐";
                        item.put("group", group);
                    }
                    item.put("showCaption", xml.getAttributeBooleanValue(null, "showCaption", false));
                    if (background) item.put("imageAsBackground", true);
                    items.put(item.put("id", id).put("title", title)
                            .put("activity", entry.flattenToShortString()).put("actionId", action));
                }
            }
            JSONObject snapshot = new JSONObject()
                    .put("protocolMajor", 1)
                    .put("snapshotId", (grid ? "grid-" : "row-") + Integer.toHexString(items.toString().hashCode()))
                    .put("template", grid ? "media_grid" : "media_row")
                    .put("title", films.isEmpty() ? "OrionTV" : "今晚看什么")
                    .put("privacy", records.isEmpty() ? "public" : "personal")
                    .put("ttlSeconds", films.isEmpty() ? 10 : 45)
                    .put("items", items);
            Message response = Message.obtain(null, 2);
            response.arg1 = token;
            Bundle data = new Bundle();
            data.putString("snapshot", snapshot.toString());
            response.setData(data);
            synchronized (PERSONAL_CLIENTS) {
                if (!records.isEmpty()) {
                    PERSONAL_CLIENTS.put(reply, token);
                }
                reply.send(response);
            }
        } catch (RemoteException disconnected) {
            // The caller may have switched to another source.
        } catch (Exception error) {
            android.util.Log.w("HomeContent", "Could not prepare content cards");
        }
    }

    static void invalidatePersonal() {
        synchronized (PERSONAL_CLIENTS) {
            HomeResume.clear();
            for (Map.Entry<Messenger, Integer> client : PERSONAL_CLIENTS.entrySet()) {
                try {
                    Message message = Message.obtain(null, 3);
                    message.arg1 = client.getValue();
                    client.getKey().send(message);
                } catch (RemoteException disconnected) {
                    // The host may have already disconnected.
                }
            }
            PERSONAL_CLIENTS.clear();
        }
    }

    private static HomeCatalog.Film filmFor(int slot, List<HomeCatalog.Film> films) {
        int index = slot == 0 ? 0 : slot - 1;
        if (slot == 1 || index >= films.size()) return null;
        return films.get(index);
    }

    static String movieTitle(Context context, String action) {
        return HomeCatalog.titleFor(context, action);
    }
}
