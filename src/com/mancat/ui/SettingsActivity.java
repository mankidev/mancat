package com.mancat.ui;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.mancat.R;
import com.mancat.app.App;

import java.util.List;

public final class SettingsActivity extends Activity {

    interface Getter {
        boolean get();
    }

    interface Setter {
        void set(boolean on);
    }

    private static boolean refilter;
    private LinearLayout list;

    static void open(Context c) {
        c.startActivity(new Intent(c, SettingsActivity.class));
    }

    static boolean takeRefilter() {
        boolean v = refilter;
        refilter = false;
        return v;
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (!Ui.isTv(this)) setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Ui.BG);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(Ui.dp(this, 16), statusBar() + Ui.dp(this, 16), Ui.dp(this, 16), Ui.dp(this, 48));
        scroll.addView(col);
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        ImageView back = Ui.icon(this, R.drawable.ic_arrow_left, 24, Ui.WHITE);
        back.setScaleType(ImageView.ScaleType.CENTER);
        back.setFocusable(true);
        back.setOnClickListener(v -> finish());
        head.addView(back, new LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44)));
        TextView h = Ui.text(this, 24, 700, Ui.WHITE);
        h.setText(com.mancat.app.L.t("Settings"));
        LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(0, -2, 1);
        hl.setMarginStart(Ui.dp(this, 6));
        head.addView(h, hl);
        col.addView(head);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(-1, -2);
        ll.topMargin = Ui.dp(this, 12);
        col.addView(list, ll);
        setContentView(scroll);
        fill();
    }

    private void fill() {
        list.removeAllViews();
        list.addView(language());
        list.addView(repoRow());
        list.addView(geminiRow());
        list.addView(row(com.mancat.app.L.t("History"),
                () -> App.prefs().history(), on -> {
                    App.prefs().setHistory(on);
                    refilter = true;
                }));
        list.addView(row(com.mancat.app.L.t("18+ content"),
                () -> App.prefs().mature(), on -> {
                    App.prefs().setMature(on);
                    refilter = true;
                }));
        list.addView(row(com.mancat.app.L.t("Save data on mobile"),
                () -> App.prefs().saver(), on -> App.prefs().setSaver(on)));
        if (com.mancat.app.Flavor.DEV) {
            View dev = row(com.mancat.app.L.t("Developer mode"),
                    () -> App.prefs().dev(), on -> {
                        App.prefs().setDev(on);
                        com.mancat.app.AppLog.printer(com.mancat.app.AppLog.on());
                        if (recRow != null) list.removeView(recRow);
                        if (logRow != null) list.removeView(logRow);
                        if (restoreRow != null) list.removeView(restoreRow);
                        if (probeRow != null) list.removeView(probeRow);
                        probeRow = null;
                        recRow = null;
                        logRow = null;
                        restoreRow = null;
                        if (on) {
                            recRow = recordRow();
                            logRow = saveLogRow();
                            restoreRow = restoreRow();
                            list.addView(recRow, list.indexOfChild(devRow) + 1);
                            list.addView(logRow, list.indexOfChild(recRow) + 1);
                            list.addView(restoreRow, list.indexOfChild(logRow) + 1);
                            probeRow = probeRow();
                            list.addView(probeRow, list.indexOfChild(restoreRow) + 1);
                        }
                    });
            devRow = dev;
            list.addView(dev);
            recRow = App.prefs().dev() ? recordRow() : null;
            if (recRow != null) list.addView(recRow);
            logRow = App.prefs().dev() ? saveLogRow() : null;
            if (logRow != null) list.addView(logRow);
            restoreRow = App.prefs().dev() ? restoreRow() : null;
            if (restoreRow != null) list.addView(restoreRow);
            probeRow = App.prefs().dev() ? probeRow() : null;
            if (probeRow != null) list.addView(probeRow);
        }
        list.addView(cacheRow());
        list.addView(wipeRow());
    }

    private View devRow;
    private View recRow;
    private View logRow;

    private View recordRow() {
        return row(com.mancat.app.L.t("Record log"),
                () -> App.prefs().logRec(), on -> {
                    App.prefs().setLogRec(on);
                    com.mancat.app.AppLog.printer(com.mancat.app.AppLog.on());
                });
    }
    private View restoreRow;
    private View probeRow;
    private static final int PICK_BACKUP = 41;

    private View probeRow() {
        TextView t = Ui.text(this, 15, 500, Ui.WHITE);
        t.setText(com.mancat.app.L.t("Test similar series"));
        t.setPadding(Ui.dp(this, 20), Ui.dp(this, 16), Ui.dp(this, 20), Ui.dp(this, 16));
        t.setClickable(true);
        t.setFocusable(true);
        t.setOnClickListener(v -> {
            if (!com.mancat.app.AppLog.on()) {
                android.widget.Toast.makeText(this, com.mancat.app.L.t("Turn on Record log first"), android.widget.Toast.LENGTH_SHORT).show();
                return;
            }
            com.mancat.app.Probe.runSet(getApplicationContext());
            showProbe();
        });
        return t;
    }

    private void showProbe() {
        TextView body = Ui.text(this, 13, 400, Ui.WHITE);
        body.setTextIsSelectable(true);
        body.setPadding(Ui.dp(this, 20), Ui.dp(this, 12), Ui.dp(this, 20), Ui.dp(this, 12));
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.addView(body);
        android.app.AlertDialog d = new android.app.AlertDialog.Builder(this)
                .setTitle(com.mancat.app.L.t("Test similar series"))
                .setView(scroll)
                .setPositiveButton(com.mancat.app.L.t("Close"), null)
                .create();
        android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
        Runnable tick = new Runnable() {
            @Override
            public void run() {
                if (!d.isShowing()) return;
                boolean more = com.mancat.app.Probe.running();
                String now = com.mancat.app.Probe.report();
                if (!now.contentEquals(body.getText())) body.setText(now);
                if (more) h.postDelayed(this, 1000);
            }
        };
        d.setOnShowListener(x -> tick.run());
        d.show();
    }

    private View restoreRow() {
        TextView t = Ui.text(this, 15, 500, Ui.WHITE);
        t.setText(com.mancat.app.L.t("Restore from backup file"));
        t.setPadding(Ui.dp(this, 20), Ui.dp(this, 16), Ui.dp(this, 20), Ui.dp(this, 16));
        t.setClickable(true);
        t.setFocusable(true);
        t.setOnClickListener(v -> {
            Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            pick.addCategory(Intent.CATEGORY_OPENABLE);
            pick.setType("*/*");
            try {
                startActivityForResult(pick, PICK_BACKUP);
            } catch (Exception e) {
                android.widget.Toast.makeText(this, com.mancat.app.L.t("Couldn't restore the backup"), android.widget.Toast.LENGTH_SHORT).show();
            }
        });
        return t;
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code != PICK_BACKUP || result != RESULT_OK || data == null || data.getData() == null) return;
        try (java.io.InputStream in = getContentResolver().openInputStream(data.getData())) {
            com.grack.nanojson.JsonObject root = com.grack.nanojson.JsonParser.object().from(in);
            for (String file : root.keySet()) {
                com.grack.nanojson.JsonObject vals = root.getObject(file);
                android.content.SharedPreferences.Editor e = getSharedPreferences(file, MODE_PRIVATE).edit();
                for (String key : vals.keySet()) {
                    com.grack.nanojson.JsonArray tv = vals.getArray(key);
                    String type = tv.getString(0);
                    if ("s".equals(type)) e.putString(key, tv.getString(1));
                    else if ("i".equals(type)) e.putInt(key, tv.getInt(1));
                    else if ("l".equals(type)) e.putLong(key, tv.getLong(1));
                    else if ("b".equals(type)) e.putBoolean(key, tv.getBoolean(1));
                    else if ("set".equals(type)) {
                        java.util.Set<String> set = new java.util.HashSet<>();
                        com.grack.nanojson.JsonArray items = tv.getArray(1);
                        for (int i = 0; i < items.size(); i++) set.add(items.getString(i));
                        e.putStringSet(key, set);
                    }
                }
                e.commit();
            }
            android.widget.Toast.makeText(this, com.mancat.app.L.t("Backup restored, restarting"), android.widget.Toast.LENGTH_SHORT).show();
            restart();
        } catch (Exception e) {
            android.widget.Toast.makeText(this, com.mancat.app.L.t("Couldn't restore the backup"), android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    private void restart() {
        restart(this);
    }

    static void restart(Activity a) {
        Intent home = a.getPackageManager().getLaunchIntentForPackage(a.getPackageName());
        if (home != null) {
            home.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            android.app.PendingIntent pi = android.app.PendingIntent.getActivity(a, 0, home, android.app.PendingIntent.FLAG_IMMUTABLE | android.app.PendingIntent.FLAG_CANCEL_CURRENT);
            ((android.app.AlarmManager) a.getSystemService(ALARM_SERVICE)).set(android.app.AlarmManager.RTC, System.currentTimeMillis() + 400, pi);
        }
        a.finishAffinity();
        System.exit(0);
    }

    private View wipeRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 12));
        row.setFocusable(true);
        row.setClickable(true);
        TextView t = Ui.text(this, 15, 600, 0xFFFF5A5F);
        t.setText(com.mancat.app.L.t("Clear all data"));
        row.addView(t);
        TextView sub = Ui.text(this, 13, 400, Ui.DIM);
        sub.setText(com.mancat.app.L.t("Library, history, settings and downloads are deleted"));
        row.addView(sub);
        row.setOnClickListener(v -> {
            android.app.AlertDialog d = new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle(com.mancat.app.L.t("Clear all data?"))
                    .setMessage(com.mancat.app.L.t("Library, history, settings and downloads are deleted. This can't be undone."))
                    .setNegativeButton(com.mancat.app.L.t("Cancel"), null)
                    .setPositiveButton(com.mancat.app.L.t("Delete everything"), (dlg, which) ->
                            ((android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE)).clearApplicationUserData())
                    .create();
            d.setOnShowListener(x -> d.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setTextColor(0xFFFF5A5F));
            d.show();
        });
        return row;
    }

    private View saveLogRow() {
        TextView t = Ui.text(this, 15, 500, Ui.WHITE);
        t.setText(com.mancat.app.L.t("Save log"));
        t.setPadding(Ui.dp(this, 20), Ui.dp(this, 16), Ui.dp(this, 20), Ui.dp(this, 16));
        t.setClickable(true);
        t.setFocusable(true);
        t.setOnClickListener(v -> {
            String name = "mancat-log-" + new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.ROOT).format(new java.util.Date()) + ".txt";
            try {
                App.get().save(name, "text/plain", com.mancat.app.AppLog.text().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                android.widget.Toast.makeText(this, com.mancat.app.L.f("Saved to Downloads: %s", name), android.widget.Toast.LENGTH_LONG).show();
            } catch (Exception e) {
                android.widget.Toast.makeText(this, com.mancat.app.L.t("Couldn't save the log"), android.widget.Toast.LENGTH_SHORT).show();
            }
        });
        return t;
    }

    private static long size(java.io.File f) {
        if (f == null || !f.exists()) return 0;
        if (f.isFile()) return f.length();
        long n = 0;
        java.io.File[] kids = f.listFiles();
        if (kids != null) for (java.io.File k : kids) n += size(k);
        return n;
    }

    private static void wipe(java.io.File f) {
        java.io.File[] kids = f.listFiles();
        if (kids != null) for (java.io.File k : kids) {
            if (k.isDirectory()) wipe(k);
            k.delete();
        }
    }

    private View cacheRow() {
        Activity a = this;
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(Ui.dp(a, 12), Ui.dp(a, 12), Ui.dp(a, 12), Ui.dp(a, 12));
        row.setFocusable(true);
        row.setClickable(true);
        TextView t = Ui.text(a, 15, 500, Ui.WHITE);
        t.setText(com.mancat.app.L.t("Clear cache"));
        row.addView(t);
        TextView sub = Ui.text(a, 13, 400, Ui.DIM);
        row.addView(sub);
        Runnable measure = () -> SeriesActivity.FRONT.execute(() -> {
            long n = size(getCacheDir());
            runOnUiThread(() -> sub.setText(com.mancat.app.L.f("%s MB, history and saved items are kept", String.format(java.util.Locale.ROOT, "%.1f", n / 1048576f))));
        });
        measure.run();
        row.setOnClickListener(v -> {
            row.setEnabled(false);
            SeriesActivity.FRONT.execute(() -> {
                long before = size(getCacheDir());
                try {
                    App.api().clearCache();
                } catch (Exception ignored) {
                }
                java.io.File[] kids = getCacheDir().listFiles();
                if (kids != null) for (java.io.File k : kids) {
                    if (k.getName().startsWith("catalog.db")) continue;
                    if (k.isDirectory()) wipe(k);
                    else k.delete();
                }
                long freed = Math.max(0, before - size(getCacheDir()));
                runOnUiThread(() -> {
                    com.mancat.image.Images.clearMemory();
                    com.mancat.source.Finder.clearCache();
                    Gallery.clearCache();
                    refilter = true;
                    row.setEnabled(true);
                    measure.run();
                    android.widget.Toast.makeText(a, com.mancat.app.L.f("Cache cleared (%s MB)", String.format(java.util.Locale.ROOT, "%.1f", freed / 1048576f)), android.widget.Toast.LENGTH_SHORT).show();
                });
            });
        });
        return row;
    }

    private View repoRow() {
        Activity a = this;
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(a, 12), Ui.dp(a, 12), Ui.dp(a, 12), Ui.dp(a, 12));
        TextView t = Ui.text(a, 15, 500, Ui.WHITE);
        t.setText(com.mancat.app.L.t("Source repositories"));
        box.addView(t);
        LinearLayout list = new LinearLayout(a);
        list.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(-1, -2);
        ll.topMargin = Ui.dp(a, 6);
        box.addView(list, ll);
        TextView state = Ui.text(a, 13, 400, 0x99FFFFFF);
        Runnable[] fill = new Runnable[1];
        fill[0] = () -> {
            list.removeAllViews();
            java.util.List<String> repos = com.mancat.app.Sources.repos();
            state.setText(repos.isEmpty() ? com.mancat.app.L.t("Add a repository link to find chapters")
                    : com.mancat.app.L.f("%d sources", com.mancat.app.Sources.count()));
            for (String r : repos) {
                LinearLayout row = new LinearLayout(a);
                row.setGravity(android.view.Gravity.CENTER_VERTICAL);
                row.setPadding(0, Ui.dp(a, 4), 0, Ui.dp(a, 4));
                LinearLayout words = new LinearLayout(a);
                words.setOrientation(LinearLayout.VERTICAL);
                TextView name = Ui.text(a, 14, 400, Ui.WHITE);
                name.setSingleLine(true);
                name.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
                name.setText(r.replaceFirst("^https?://", ""));
                words.addView(name);
                int n = com.mancat.app.Sources.repoCount(r);
                if (n >= 0) {
                    TextView c = Ui.text(a, 12, 400, 0x99FFFFFF);
                    c.setText(com.mancat.app.L.f("%d sources", n));
                    words.addView(c);
                }
                row.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
                TextView x = Ui.text(a, 20, 400, 0x99FFFFFF);
                x.setText("\u00D7");
                x.setGravity(android.view.Gravity.CENTER);
                x.setContentDescription(com.mancat.app.L.t("Remove"));
                x.setOnClickListener(v -> {
                    x.setEnabled(false);
                    com.mancat.app.Sources.removeRepo(r, k -> fill[0].run());
                });
                row.addView(x, new LinearLayout.LayoutParams(Ui.dp(a, 44), Ui.dp(a, 44)));
                list.addView(row);
            }
        };
        fill[0].run();
        android.widget.EditText field = new android.widget.EditText(a);
        field.setSingleLine(true);
        field.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        field.setTextColor(Ui.WHITE);
        field.setHintTextColor(0x66FFFFFF);
        field.setTextSize(14);
        field.setHint(com.mancat.app.L.t("Paste the repository link"));
        field.setBackground(Ui.round(a, 0x1AFFFFFF, 8));
        field.setPadding(Ui.dp(a, 12), Ui.dp(a, 10), Ui.dp(a, 12), Ui.dp(a, 10));
        field.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        Runnable apply = () -> {
            String v = field.getText().toString().trim();
            if (v.isEmpty()) return;
            state.setText(com.mancat.app.L.t("Loading"));
            field.setEnabled(false);
            com.mancat.app.Sources.addRepo(v, n -> {
                field.setEnabled(true);
                if (n < 0) {
                    state.setText(com.mancat.app.L.t("Couldn't load this repository"));
                    return;
                }
                field.setText("");
                fill[0].run();
            });
        };
        field.setOnEditorActionListener((v, id, e) -> {
            apply.run();
            field.clearFocus();
            ((android.view.inputmethod.InputMethodManager) a.getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(field.getWindowToken(), 0);
            return true;
        });
        LinearLayout.LayoutParams fl = new LinearLayout.LayoutParams(-1, -2);
        fl.topMargin = Ui.dp(a, 10);
        box.addView(field, fl);
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-1, -2);
        sl.topMargin = Ui.dp(a, 8);
        box.addView(state, sl);
        return box;
    }

    private View geminiRow() {
        LinearLayout box = (LinearLayout) keyField(com.mancat.app.L.t("Gemini API key"), App.prefs().geminiKey(), v -> App.prefs().setGeminiKey(v));
        TextView note = Ui.text(this, 13, 400, 0x99FFFFFF);
        note.setText(com.mancat.app.L.t("Optional. Makes page translations sound more natural. Get a free key at aistudio.google.com/apikey"));
        LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(-1, -2);
        nl.topMargin = Ui.dp(this, 8);
        box.addView(note, nl);
        return box;
    }

    private View keyField(String title, String value, java.util.function.Consumer<String> save) {
        Activity a = this;
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(a, 12), Ui.dp(a, 12), Ui.dp(a, 12), Ui.dp(a, 12));
        TextView t = Ui.text(a, 15, 500, Ui.WHITE);
        t.setText(title);
        box.addView(t);
        android.widget.EditText field = keyInput(value, save);
        LinearLayout.LayoutParams fl = new LinearLayout.LayoutParams(-1, -2);
        fl.topMargin = Ui.dp(a, 10);
        box.addView(field, fl);
        return box;
    }

    private android.widget.EditText keyInput(String value, java.util.function.Consumer<String> save) {
        Activity a = this;
        android.widget.EditText field = new android.widget.EditText(a);
        field.setSingleLine(true);
        field.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        field.setTextColor(Ui.WHITE);
        field.setHintTextColor(0x66FFFFFF);
        field.setTextSize(14);
        field.setHint(com.mancat.app.L.t("Paste your key"));
        field.setText(value);
        field.setBackground(Ui.round(a, 0x1AFFFFFF, 8));
        field.setPadding(Ui.dp(a, 12), Ui.dp(a, 10), Ui.dp(a, 12), Ui.dp(a, 10));
        field.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        field.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence c, int st, int n, int after) {
            }

            @Override
            public void onTextChanged(CharSequence c, int st, int before, int n) {
            }

            @Override
            public void afterTextChanged(android.text.Editable e) {
                save.accept(e.toString());
            }
        });
        return field;
    }

    private View language() {
        Activity a = this;
        String[] modes = new String[com.mancat.app.L.CODES.length + 1];
        String[] names = new String[modes.length];
        modes[0] = "auto";
        names[0] = com.mancat.app.L.t("Automatic");
        System.arraycopy(com.mancat.app.L.CODES, 0, modes, 1, com.mancat.app.L.CODES.length);
        System.arraycopy(com.mancat.app.L.NAMES, 0, names, 1, com.mancat.app.L.NAMES.length);
        LinearLayout row = new LinearLayout(a);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(a, 12), Ui.dp(a, 12), Ui.dp(a, 12), Ui.dp(a, 12));
        row.setFocusable(true);
        row.setClickable(true);
        LinearLayout text = new LinearLayout(a);
        text.setOrientation(LinearLayout.VERTICAL);
        TextView t = Ui.text(a, 15, 500, Ui.WHITE);
        t.setText(com.mancat.app.L.t("Language"));
        text.addView(t);
        row.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
        TextView value = Ui.text(a, 14, 600, Ui.WHITE);
        value.setPadding(Ui.dp(a, 12), Ui.dp(a, 6), Ui.dp(a, 12), Ui.dp(a, 6));
        value.setBackground(Ui.round(a, 0x26FFFFFF, 6));
        int at = java.util.Arrays.asList(modes).indexOf(App.prefs().uiLang());
        value.setText(names[Math.max(0, at)]);
        LinearLayout.LayoutParams vl = new LinearLayout.LayoutParams(-2, -2);
        vl.setMarginStart(Ui.dp(a, 16));
        row.addView(value, vl);
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.addView(row);
        LinearLayout options = new LinearLayout(a);
        options.setOrientation(LinearLayout.VERTICAL);
        options.setVisibility(View.GONE);
        box.addView(options, new LinearLayout.LayoutParams(-1, -2));
        for (int i = 0; i < modes.length; i++) {
            int idx = i;
            LinearLayout opt = new LinearLayout(a);
            opt.setGravity(Gravity.CENTER_VERTICAL);
            opt.setPadding(Ui.dp(a, 24), 0, Ui.dp(a, 12), 0);
            opt.setFocusable(true);
            opt.setClickable(true);
            boolean on = i == Math.max(0, at);
            TextView ot = Ui.text(a, 15, on ? 600 : 400, on ? Ui.WHITE : Ui.DIM);
            ot.setText(names[i]);
            opt.addView(ot, new LinearLayout.LayoutParams(0, -2, 1));
            if (on) opt.addView(Ui.icon(a, R.drawable.ic_check, 20, Ui.WHITE));
            opt.setOnClickListener(v -> {
                options.setVisibility(View.GONE);
                if (modes[idx].equals(App.prefs().uiLang())) return;
                String was = com.mancat.app.L.code();
                App.prefs().setUiLang(modes[idx]);
                com.mancat.app.L.update();
                if (was.equals(com.mancat.app.L.code())) {
                    fill();
                    return;
                }
                SeriesActivity.CACHE.clear();
                SeriesActivity.PREVIEW.clear();
                com.mancat.source.Finder.languageChanged();
                HomePhone.clearAbout();
                android.content.Intent in = new android.content.Intent(a, MainActivity.class);
                in.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK | android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK);
                startActivity(in);
                overridePendingTransition(0, 0);
            });
            opt.setOnFocusChangeListener((v, f) -> v.setBackground(f ? Ui.round(a, 0x1EFFFFFF, 8) : null));
            options.addView(opt, new LinearLayout.LayoutParams(-1, Ui.dp(a, 48)));
        }
        row.setOnClickListener(v -> options.setVisibility(options.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE));
        row.setOnFocusChangeListener((v, f) -> v.setBackground(f ? Ui.round(a, 0x1EFFFFFF, 8) : null));
        return box;
    }

    private int statusBar() {
        int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
        return id > 0 ? getResources().getDimensionPixelSize(id) : Ui.dp(this, 24);
    }

    private View row(String title, Getter get, Setter set) {
        Activity a = this;
        LinearLayout row = new LinearLayout(a);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(a, 12), Ui.dp(a, 12), Ui.dp(a, 12), Ui.dp(a, 12));
        row.setFocusable(true);
        row.setClickable(true);
        LinearLayout text = new LinearLayout(a);
        text.setOrientation(LinearLayout.VERTICAL);
        TextView t = Ui.text(a, 15, 500, Ui.WHITE);
        t.setText(title);
        text.addView(t);
        row.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
        FrameLayout track = new FrameLayout(a);
        View knob = new View(a);
        knob.setBackground(Ui.round(a, Ui.BG, 4));
        FrameLayout.LayoutParams kl = new FrameLayout.LayoutParams(Ui.dp(a, 18), Ui.dp(a, 18), Gravity.CENTER_VERTICAL);
        kl.leftMargin = Ui.dp(a, 3);
        track.addView(knob, kl);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(Ui.dp(a, 44), Ui.dp(a, 24));
        tl.setMarginStart(Ui.dp(a, 16));
        row.addView(track, tl);
        java.util.function.Consumer<Boolean> paint = move -> {
            boolean on = get.get();
            track.setBackground(Ui.round(a, on ? Ui.WHITE : 0x40FFFFFF, 6));
            float x = on ? Ui.dp(a, 20) : 0;
            if (move) knob.animate().translationX(x).setDuration(160).start();
            else knob.setTranslationX(x);
            knob.setBackground(Ui.round(a, on ? Ui.BG : 0xFFBDBDBD, 4));
        };
        paint.accept(false);
        row.setOnClickListener(v -> {
            set.set(!get.get());
            paint.accept(true);
        });
        row.setOnFocusChangeListener((v, f) -> v.setBackground(f ? Ui.round(a, 0x1EFFFFFF, 8) : null));
        return row;
    }

    @Override
    public boolean dispatchTouchEvent(android.view.MotionEvent e) {
        return Panic.on(this, e) || super.dispatchTouchEvent(e);
    }
}
