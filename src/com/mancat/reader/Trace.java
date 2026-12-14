package com.mancat.reader;

import android.graphics.Rect;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;

public final class Trace {

    public static volatile boolean on;
    private static final int BOOKS = 160;
    private static final int LINES = 600;
    private static final Map<String, Book> ALL = new LinkedHashMap<String, Book>(32, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Book> e) {
            return size() > BOOKS;
        }
    };
    private static final ThreadLocal<Book> CUR = new ThreadLocal<>();

    private Trace() {
    }

    public static final class Book {
        final String key;
        final List<String> lines = new ArrayList<>();
        long start = SystemClock.elapsedRealtime();
        int runs;

        Book(String key) {
            this.key = key;
        }

        synchronized void add(String s) {
            if (lines.size() > LINES) return;
            if (lines.size() == LINES) {
                lines.add("... (log limit reached)");
                return;
            }
            lines.add(String.format(Locale.ROOT, "%6dms %s", SystemClock.elapsedRealtime() - start, s));
        }

        synchronized void raw(String s) {
            if (lines.size() < LINES) lines.add(s);
        }

        synchronized String text() {
            StringBuilder b = new StringBuilder();
            for (String l : lines) b.append(l).append('\n');
            return b.toString();
        }
    }

    public static Book open(String key) {
        if (!on || key == null) return null;
        Book b;
        synchronized (ALL) {
            b = ALL.get(key);
            if (b == null) ALL.put(key, b = new Book(key));
        }
        synchronized (b) {
            b.runs++;
            b.start = SystemClock.elapsedRealtime();
            if (b.runs > 1) b.lines.add("------ attempt " + b.runs + " ------");
        }
        return b;
    }

    public static Book find(String key) {
        synchronized (ALL) {
            return key == null ? null : ALL.get(key);
        }
    }

    public static void attach(Book b) {
        if (b == null) CUR.remove();
        else CUR.set(b);
    }

    public static Book current() {
        return on ? CUR.get() : null;
    }

    public static boolean active() {
        return on && CUR.get() != null;
    }

    public static void log(String s) {
        Book b = current();
        if (b != null) b.add(s);
    }

    public static void log(String fmt, Object... args) {
        Book b = current();
        if (b != null) b.add(String.format(Locale.ROOT, fmt, args));
    }

    public static void at(String key, String s) {
        if (!on) return;
        Book b = find(key);
        if (b == null) {
            synchronized (ALL) {
                b = ALL.get(key);
                if (b == null) ALL.put(key, b = new Book(key));
            }
        }
        b.add(s);
    }

    public static void paste(String key, String saved) {
        Book b = find(key);
        if (b == null || saved == null || saved.isEmpty()) return;
        b.raw("  >> first log of the cached translation:");
        for (String l : saved.split("\n")) b.raw("  | " + l);
    }

    public static String text(String key) {
        Book b = find(key);
        return b == null ? null : b.text();
    }

    public static <T> Callable<T> wrap(Callable<T> c) {
        Book b = current();
        if (b == null) return c;
        return () -> {
            Book was = CUR.get();
            CUR.set(b);
            try {
                return c.call();
            } finally {
                if (was == null) CUR.remove();
                else CUR.set(was);
            }
        };
    }

    public static void clear() {
        synchronized (ALL) {
            ALL.clear();
        }
    }

    public static List<String> keys() {
        synchronized (ALL) {
            return new ArrayList<>(ALL.keySet());
        }
    }

    public static String q(String s) {
        if (s == null) return "null";
        String v = s.replace('\n', '⏎').replace('\r', ' ');
        if (v.length() > 220) v = v.substring(0, 220) + "…(" + s.length() + ")";
        return "\"" + v + "\"";
    }

    public static String r(Rect r) {
        if (r == null) return "[-]";
        return "[" + r.left + "," + r.top + " " + r.width() + "x" + r.height() + "]";
    }

    public static String err(Throwable e) {
        if (e == null) return "-";
        String m = String.valueOf(e.getMessage()).replace('\n', ' ');
        if (m.length() > 300) m = m.substring(0, 300) + "…";
        String head = e.getClass().getSimpleName();
        if (e instanceof BubbleTranslator.Failure) head = "Failure(" + ((BubbleTranslator.Failure) e).code + ")";
        return head + ": " + m;
    }

    public static String spots(Collection<BubbleTranslator.Spot> list) {
        StringBuilder b = new StringBuilder();
        int i = 0;
        for (BubbleTranslator.Spot s : list) {
            b.append("\n           #").append(++i).append(' ').append(r(s.box)).append(' ').append(q(s.source));
            if (s.text != null && !s.text.isEmpty()) b.append(" => ").append(q(s.text));
            if (s.keep) b.append(" keep");
            if (s.whole) b.append(" whole");
            if (s.parts.size() >= 2) b.append(" parts=").append(s.parts.size());
            if (s.font != null && !s.font.isEmpty()) b.append(" font=").append(s.font);
        }
        return b.toString();
    }
}
