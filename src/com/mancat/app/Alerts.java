package com.mancat.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import com.mancat.R;
import com.mancat.api.Api;
import com.mancat.api.Show;
import com.mancat.ui.MainActivity;
import com.mancat.ui.SeriesActivity;

import java.util.ArrayList;
import java.util.List;

public final class Alerts {

    private static final String CHANNEL = "episodes";
    private static final int JOB = 4201;
    private static final long SOURCE_DELAY_MS = 45 * 60 * 1000L;

    private Alerts() {
    }

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("alerts", Context.MODE_PRIVATE);
    }

    public static boolean enabled(Context c) {
        return sp(c).getBoolean("all", true);
    }

    public static void setEnabled(Context c, boolean on) {
        sp(c).edit().putBoolean("all", on).apply();
        schedule(c);
    }

    public static boolean watching(Context c, int id) {
        return sp(c).getBoolean("s" + id, false);
    }

    public static void setWatching(Context c, Show s, boolean on) {
        SharedPreferences.Editor e = sp(c).edit();
        if (on) e.putBoolean("s" + s.id, true).putInt("seen" + s.id, released(s));
        else e.remove("s" + s.id).remove("seen" + s.id);
        e.apply();
        schedule(c);
    }

    static int released(Show s) {
        int n = s.aired;
        if (s.nextEpisode > 0 && s.nextAiringAt > 0 && System.currentTimeMillis() >= s.nextAiringAt * 1000 + SOURCE_DELAY_MS) n = Math.max(n, s.nextEpisode);
        return n;
    }

    static List<Integer> ids(Context c) {
        List<Integer> out = new ArrayList<>();
        for (String k : sp(c).getAll().keySet()) {
            if (!k.startsWith("s") || k.startsWith("seen")) continue;
            try {
                out.add(Integer.parseInt(k.substring(1)));
            } catch (NumberFormatException ignored) {
            }
        }
        return out;
    }

    public static void schedule(Context c) {
        JobScheduler js = (JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (js == null) return;
        if (!enabled(c) || ids(c).isEmpty()) {
            js.cancel(JOB);
            return;
        }
        if (js.getPendingJob(JOB) != null) return;
        js.schedule(new JobInfo.Builder(JOB, new ComponentName(c, AlertJob.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPeriodic(60 * 60 * 1000L, 20 * 60 * 1000L)
                .setPersisted(true)
                .build());
    }

    static void check(Context c) throws Exception {
        if (!enabled(c)) return;
        List<Integer> ids = ids(c);
        if (ids.isEmpty()) return;
        for (Show s : App.api().shows(ids)) {
            int now = released(s);
            int seen = sp(c).getInt("seen" + s.id, now);
            if (now > seen) post(c, s, now);
            if (now != seen) sp(c).edit().putInt("seen" + s.id, now).apply();
        }
    }

    private static void post(Context c, Show s, int episode) {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(new NotificationChannel(CHANNEL, com.mancat.app.L.t("New episodes"), NotificationManager.IMPORTANCE_DEFAULT));
        }
        Intent home = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        Intent page = new Intent(c, SeriesActivity.class).putExtra("id", s.id);
        PendingIntent pi = PendingIntent.getActivities(c, s.id, new Intent[]{home, page},
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        boolean quiet = s.mature || Library.secret(s.id);
        Notification.Builder b = new Notification.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_bell)
                .setContentTitle(quiet ? c.getString(R.string.app_name) : s.title)
                .setContentText(L.f("Episode %s is out", episode))
                .setAutoCancel(true)
                .setContentIntent(pi);
        if (quiet) {
            b.setVisibility(Notification.VISIBILITY_SECRET);
        } else {
            Bitmap art = poster(s);
            if (art != null) b.setLargeIcon(art);
        }
        nm.notify(s.id, b.build());
    }

    private static Bitmap poster(Show s) {
        try {
            String url = s.poster != null ? Api.img("w185", s.poster) : s.cover;
            if (url == null) return null;
            byte[] data = com.mancat.net.Http.get(url);
            return BitmapFactory.decodeByteArray(data, 0, data.length);
        } catch (Exception e) {
            return null;
        }
    }
}
