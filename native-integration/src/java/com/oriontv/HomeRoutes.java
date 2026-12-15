package com.oriontv;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;

final class HomeRoutes {
    private static final String ACTION_ID = "com.gentv.tv.home.ACTION_ID";

    static Intent resolve(Activity activity, Intent original) {
        if (original == null || !Intent.ACTION_VIEW.equals(original.getAction())) return original;
        final String action;
        try {
            action = original.getStringExtra(ACTION_ID);
        } catch (RuntimeException malformed) {
            return original;
        }
        if (action == null) return original;
        Uri.Builder route = new Uri.Builder().scheme("oriontv").authority("");
        switch (action) {
            case "configure":
                route.appendPath("settings").appendQueryParameter("section", "api");
                break;
            case "configure-live":
                route.appendPath("settings").appendQueryParameter("section", "livestream");
                break;
            case "updates":
                route.appendPath("settings").appendQueryParameter("section", "update");
                break;
            case "search":
                route.appendPath("search").appendQueryParameter("entry", "catalog");
                break;
            case "live":
            case "favorites":
                route.appendPath(action);
                break;
            case "series":
            case "films":
            case "popular":
            case "top250":
            case "history":
                route.path("/").appendQueryParameter("category", action);
                break;
            default:
                HomeResume.Record record = HomeResume.resolve(activity, action);
                if (record != null) {
                    route.appendPath("play").appendQueryParameter("source", record.source)
                            .appendQueryParameter("id", record.id).appendQueryParameter("title", record.title)
                            .appendQueryParameter("episodeIndex", Integer.toString(record.episode - 1))
                            .appendQueryParameter("position", Long.toString(record.position * 1000));
                    break;
                }
                String movie = HomeContentService.movieTitle(activity, action);
                if (movie == null) return new Intent(Intent.ACTION_MAIN);
                route.appendPath("detail").appendQueryParameter("q", movie);
                break;
        }
        return new Intent(Intent.ACTION_VIEW, route.appendQueryParameter("launch", Long.toString(System.nanoTime())).build());
    }
}
