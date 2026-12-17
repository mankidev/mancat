package com.mancat.reader;

import com.grack.nanojson.JsonArray;
import com.grack.nanojson.JsonObject;
import com.grack.nanojson.JsonParser;
import com.grack.nanojson.JsonWriter;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

public final class Gemini {
    static final String MODEL = "gemini-flash-lite-latest";
    private static final String ENDPOINT = "https://generativelanguage.googleapis.com/v1beta/models/" + MODEL + ":generateContent";
    private static final int FIRST = 6;
    private static final int MAX_LINES = 600;
    private static final long FIRST_IDLE = 6000;
    private static final long LATER_IDLE = 60000;

    private static final ScheduledExecutorService RUN = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(() -> {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            r.run();
        }, "gemini");
        t.setDaemon(true);
        return t;
    });

    public interface Listener {
        void ready(String url);
    }

    public static volatile Listener listener;

    private static final class Book {
        final String id;
        final List<String> urls;
        final int start;
        final String lang;
        final String from;
        final List<String> names;
        final Map<String, List<String>> src = new HashMap<>();
        final Map<String, List<String>> done = new HashMap<>();
        final Set<String> flying = new HashSet<>();
        final Set<String> failed = new HashSet<>();
        int batches;
        int retries;
        int limit = Integer.MAX_VALUE;
        ScheduledFuture<?> timer;

        Book(String id, List<String> urls, int start, String lang, String from, List<String> names) {
            this.id = id;
            this.urls = new ArrayList<>(urls);
            this.start = start;
            this.lang = lang == null ? "" : lang;
            this.from = from == null ? "" : from;
            this.names = names == null ? new ArrayList<>() : new ArrayList<>(names);
        }
    }

    private static Book book;
    private static volatile long coolUntil;

    private Gemini() {
    }

    public static String key() {
        String k = com.mancat.app.App.prefs().geminiKey();
        return k == null ? "" : k.trim();
    }

    public static boolean enabled() {
        return !key().isEmpty();
    }

    static boolean ready() {
        return enabled() && System.currentTimeMillis() >= coolUntil;
    }

    public static synchronized void chapter(String id, List<String> urls, int start, String lang, String from, List<String> names) {
        if (id == null || urls == null || urls.isEmpty()) return;
        if (book != null && book.id.equals(id) && book.lang.equals(lang == null ? "" : lang)) return;
        if (book != null && book.timer != null) book.timer.cancel(false);
        book = new Book(id, urls, Math.max(0, start), lang, from, names);
        Trace.at(urls.get(0), "Gemini: chapter opened, " + urls.size() + " pages, start " + (start + 1));
    }

    private static final java.util.regex.Pattern TR_WORD = java.util.regex.Pattern.compile("\\p{L}+");
    private static final String TR_VOWELS = "aeıioöuü";
    private static final java.util.Set<String> DOUBLE_OK = new java.util.HashSet<>(java.util.Arrays.asList(
        "saat", "maalesef", "maaş", "vaat", "şiir", "fiil", "zaaf", "itaat", "kanaat", "cemaat", "taahhüt", "matbaa", "teessüf", "müteessir",
        "suiistimal", "kooperatif", "koordin", "saadet", "vaaz", "muaf", "ziraat", "zooloji", "fiilen", "taammüden", "faaliyet", "faal", "inşaat", "taarruz", "kaan"));

    static boolean misspelled(String src, String t) {
        java.util.Locale tr = new java.util.Locale("tr");
        String from = src.toLowerCase(tr) + " " + src.toLowerCase(java.util.Locale.ROOT);
        java.util.regex.Matcher m = TR_WORD.matcher(t.toLowerCase(tr));
        while (m.find()) {
            String w = m.group();
            if (from.contains(w)) continue;
            if (badYor(w) || badDouble(w)) return true;
        }
        return false;
    }

    private static boolean badYor(String w) {
        int y = w.indexOf("yor");
        if (y < 2) return false;
        char v = w.charAt(y - 1);
        if ("ıiuü".indexOf(v) < 0) return false;
        char prev = 0;
        for (int i = y - 2; i >= 0; i--) if (TR_VOWELS.indexOf(w.charAt(i)) >= 0) {
            prev = w.charAt(i);
            break;
        }
        if (prev == 0) return false;
        char want = "ei".indexOf(prev) >= 0 ? 'i' : "aı".indexOf(prev) >= 0 ? 'ı' : "ou".indexOf(prev) >= 0 ? 'u' : 'ü';
        return v != want;
    }

    private static boolean badDouble(String w) {
        for (int i = 1; i < w.length(); i++) {
            char c = w.charAt(i);
            if (TR_VOWELS.indexOf(c) < 0 || c != w.charAt(i - 1) || i < 2 || i + 1 >= w.length()) continue;
            if (i + 1 < w.length() && w.charAt(i + 1) == c) return false;
            if (i >= 2 && w.charAt(i - 2) == c) return false;
            for (String ok : DOUBLE_OK) if (w.startsWith(ok)) return false;
            return true;
        }
        return false;
    }

    private static boolean untouched(String src, String t) {
        String a = src.replaceAll("[^\\p{L}]+", "").toLowerCase(java.util.Locale.ROOT);
        String b = t.replaceAll("[^\\p{L}]+", "").toLowerCase(java.util.Locale.ROOT);
        return a.length() >= 4 && a.equals(b) && a.matches(".*(\\p{L})\\1\\1.*");
    }

    public static synchronized void reset() {
        if (book != null && book.timer != null) book.timer.cancel(false);
        book = null;
    }

    public static synchronized boolean known(String url) {
        Book b = book;
        return b != null && b.src.containsKey(url);
    }

    public static synchronized boolean has(String url) {
        Book b = book;
        return b != null && b.done.containsKey(url);
    }

    static synchronized boolean early(String url) {
        Book b = book;
        if (b == null) return true;
        int at = b.urls.indexOf(url);
        return at < 0 || at >= b.start && at < b.start + 2;
    }

    static synchronized List<String> take(String url, List<String> src) {
        Book b = book;
        if (b == null || url == null) return null;
        List<String> got = b.done.get(url);
        List<String> was = b.src.get(url);
        if (got == null || was == null || !was.equals(src) || got.size() != src.size()) return null;
        return new ArrayList<>(got);
    }

    static List<String> await(String url, List<String> src, long ms) {
        long end = System.currentTimeMillis() + ms;
        synchronized (Gemini.class) {
            Book first = book;
            if (first != null && ready() && pending(first).contains(url)) {
                if (first.timer != null) {
                    first.timer.cancel(false);
                    first.timer = null;
                }
                flush(first);
            }
            while (true) {
                Book b = book;
                if (b == null || !b.flying.contains(url)) break;
                long left = end - System.currentTimeMillis();
                if (left <= 0) break;
                try {
                    Gemini.class.wait(left);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            return take(url, src);
        }
    }

    public static synchronized void offer(String url, List<String> src) {
        Book b = book;
        if (b == null || url == null || src == null || !b.urls.contains(url) || !enabled()) return;
        if (b.flying.contains(url) || b.failed.contains(url)) return;
        List<String> was = b.src.get(url);
        if (was != null && was.equals(src) && b.done.containsKey(url)) return;
        b.src.put(url, new ArrayList<>(src));
        b.done.remove(url);
        if (src.isEmpty()) b.done.put(url, new ArrayList<>());
        schedule(b);
    }

    private static List<String> pending(Book b) {
        List<String> out = new ArrayList<>();
        for (String u : b.urls) if (b.src.containsKey(u) && !b.done.containsKey(u) && !b.flying.contains(u) && !b.failed.contains(u)) out.add(u);
        return out;
    }

    private static void schedule(Book b) {
        if (b.timer != null) {
            b.timer.cancel(false);
            b.timer = null;
        }
        List<String> wait = pending(b);
        if (wait.isEmpty()) return;
        boolean all = true;
        for (String u : b.urls) if (!b.src.containsKey(u)) {
            all = false;
            break;
        }
        long now = System.currentTimeMillis();
        if (now < coolUntil) {
            b.timer = RUN.schedule(() -> flushLater(b), coolUntil - now + 500, TimeUnit.MILLISECONDS);
            return;
        }
        if (all || b.batches == 0 && wait.size() >= FIRST) {
            flush(b);
            return;
        }
        b.timer = RUN.schedule(() -> flushLater(b), b.batches == 0 ? FIRST_IDLE : LATER_IDLE, TimeUnit.MILLISECONDS);
    }

    private static void flushLater(Book b) {
        synchronized (Gemini.class) {
            if (book != b) return;
            b.timer = null;
            if (System.currentTimeMillis() < coolUntil) {
                schedule(b);
                return;
            }
            flush(b);
        }
    }

    private static void flush(Book b) {
        List<String> send = new ArrayList<>();
        int lines = 0;
        for (String u : pending(b)) {
            int n = b.src.get(u).size();
            if (!send.isEmpty() && (lines + n > MAX_LINES || send.size() >= b.limit)) break;
            send.add(u);
            lines += n;
        }
        if (send.isEmpty()) return;
        b.flying.addAll(send);
        b.batches++;
        Map<String, List<String>> texts = new HashMap<>();
        for (String u : send) texts.put(u, new ArrayList<>(b.src.get(u)));
        int count = lines;
        RUN.execute(() -> call(b, send, texts, count));
    }

    private static void call(Book b, List<String> send, Map<String, List<String>> texts, int lines) {
        String first = send.get(0);
        long t0 = System.currentTimeMillis();
        Map<String, List<String>> got = new HashMap<>();
        boolean retry = false;
        int split = 0;
        String why = null;
        try {
            got = request(b, send, texts);
        } catch (Blocked x) {
            why = x.getMessage();
            if (send.size() > 1) {
                split = Math.max(1, send.size() / 2);
                retry = true;
                why += ", splitting into batches of " + split + " pages";
            }
        } catch (Quota q) {
            coolUntil = System.currentTimeMillis() + q.wait;
            retry = q.retry && (q.getMessage().startsWith("429") || b.retries++ < 3);
            why = q.getMessage();
        } catch (IOException | RuntimeException e) {
            coolUntil = System.currentTimeMillis() + 30000;
            why = e.getClass().getSimpleName() + ": " + e.getMessage();
        }
        long ms = System.currentTimeMillis() - t0;
        List<String> ok = new ArrayList<>();
        synchronized (Gemini.class) {
            b.flying.removeAll(send);
            for (String u : send) {
                List<String> v = got.get(u);
                if (v != null) {
                    b.done.put(u, v);
                    ok.add(u);
                } else if (!retry) b.failed.add(u);
            }
            if (split > 0) b.limit = Math.min(b.limit, split);
            if (book == b) {
                if (split > 0) flush(b);
                else schedule(b);
            }
            Gemini.class.notifyAll();
        }
        if (why != null) Trace.at(first, "Gemini: request failed (" + ms + " ms, " + send.size() + " pages, " + lines + " lines): " + why + (retry ? ", will retry" : ", keeping Google"));
        else Trace.at(first, "Gemini: " + ok.size() + "/" + send.size() + " pages translated, " + lines + " lines, " + ms + " ms");
        Listener l = listener;
        if (l != null) for (String u : ok) l.ready(u);
    }

    private static final class Quota extends IOException {
        final long wait;
        final boolean retry;

        Quota(String m, long wait, boolean retry) {
            super(m);
            this.wait = wait;
            this.retry = retry;
        }
    }

    private static final class Blocked extends IOException {
        Blocked(String m) {
            super(m);
        }
    }

    private static final Set<String> BLOCK_FINISH = new HashSet<>(java.util.Arrays.asList("SAFETY", "PROHIBITED_CONTENT", "BLOCKLIST", "SPII", "IMAGE_SAFETY"));
    private static final String[] HARM = {"HARM_CATEGORY_HARASSMENT", "HARM_CATEGORY_HATE_SPEECH", "HARM_CATEGORY_SEXUALLY_EXPLICIT", "HARM_CATEGORY_DANGEROUS_CONTENT"};

    private static String language(String code) {
        if (code == null || code.isEmpty()) return "the source language";
        String n = Locale.forLanguageTag(code).getDisplayLanguage(Locale.ENGLISH);
        return n == null || n.isEmpty() ? code : n;
    }

    private static final java.util.regex.Pattern CJK = java.util.regex.Pattern.compile("[\\u3040-\\u30ff\\u3400-\\u9fff\\uac00-\\ud7af]");

    private static String prompt(Book b) {
        String names = b.names.isEmpty() ? "" : " Character names: " + String.join(", ", b.names.subList(0, Math.min(40, b.names.size()))) + ".";
        String src = language(b.from);
        String dst = language(b.lang);
        return "You translate manga from " + src + " to " + dst + ". "
                + "The input is a JSON list of lines in reading order. Each line has an id like \"3.2\" (page 3, line 2) and the text of one speech bubble, thought or caption, read by OCR. "
                + "For every input line, return an object with the same id and its " + dst + " translation in \"t\". "
                + "Translate everything into " + dst + "; never copy " + src + " text into the output. "
                + "Write natural, spoken " + dst + " the way a good scanlation would: keep the tone, emotion and voice of each character, do not translate word for word. "
                + "Use nearby lines as context, but translate each id on its own: do not move text from one id to another, do not merge or split lines, do not add anything and do not leave out any part. "
                + "If a line is only a fragment that finishes the sentence or question of the line before it, translate the two lines so that, read together, they form one natural " + dst + " sentence in " + dst + " word order, while still returning each id. "
                + "Silently fix obvious OCR mistakes: OCR often drops, doubles or swaps a letter (a lost C, rn read as m, l read as I, 0 read as O), so read every word as the real word that fits the sentence and translate that. Every word you write must be a real, correctly spelled word of the target language; never copy a broken OCR word into the output. "
                + "Keep names and honorifics such as -san, -kun, -chan, -sama as they are." + names + " "
                + "Brand, app, website, game, company, shop and product names stay exactly as written, including made-up ones and names printed on signs, cups, bags or logos; never translate their parts. Only add a suffix after an apostrophe if the grammar needs it. "
                + "Keep the ending punctuation style of each line (..., !, ?) and keep a ~ after the same word: AH~ is AH~, never AH. "
                + "Translate interjections and sound words with short natural " + dst + " equivalents.";
    }

    private static JsonObject type(String t) {
        JsonObject o = new JsonObject();
        o.put("type", t);
        return o;
    }

    private static JsonArray names(String... n) {
        JsonArray a = new JsonArray();
        for (String x : n) a.add(x);
        return a;
    }

    private static Map<String, String> ask(Book b, String text) throws IOException {
        JsonObject itemProps = new JsonObject();
        itemProps.put("id", type("STRING"));
        itemProps.put("t", type("STRING"));
        JsonObject item = type("OBJECT");
        item.put("properties", itemProps);
        item.put("required", names("id", "t"));
        JsonObject arr = type("ARRAY");
        arr.put("items", item);
        JsonObject rootProps = new JsonObject();
        rootProps.put("lines", arr);
        JsonObject schema = type("OBJECT");
        schema.put("properties", rootProps);
        schema.put("required", names("lines"));

        JsonObject gen = new JsonObject();
        gen.put("temperature", 0.2);
        gen.put("responseMimeType", "application/json");
        gen.put("responseSchema", schema);

        JsonObject sysPart = new JsonObject();
        sysPart.put("text", prompt(b));
        JsonArray sysParts = new JsonArray();
        sysParts.add(sysPart);
        JsonObject sys = new JsonObject();
        sys.put("parts", sysParts);

        JsonObject userPart = new JsonObject();
        userPart.put("text", text);
        JsonArray userParts = new JsonArray();
        userParts.add(userPart);
        JsonObject user = new JsonObject();
        user.put("role", "user");
        user.put("parts", userParts);
        JsonArray contents = new JsonArray();
        contents.add(user);

        JsonArray safety = new JsonArray();
        for (String h : HARM) {
            JsonObject s = new JsonObject();
            s.put("category", h);
            s.put("threshold", "BLOCK_NONE");
            safety.add(s);
        }

        JsonObject body = new JsonObject();
        body.put("systemInstruction", sys);
        body.put("contents", contents);
        body.put("generationConfig", gen);
        body.put("safetySettings", safety);

        String reply = post(JsonWriter.string(body));
        JsonObject o;
        try {
            o = JsonParser.object().from(reply);
        } catch (Exception e) {
            throw new IOException("bad reply");
        }
        JsonObject feedback = o.getObject("promptFeedback");
        String blocked = feedback == null ? null : feedback.getString("blockReason", null);
        JsonArray cands = o.getArray("candidates");
        JsonObject c = cands == null || cands.isEmpty() ? null : cands.getObject(0);
        String finish = c == null ? null : c.getString("finishReason", null);
        JsonObject content = c == null ? null : c.getObject("content");
        JsonArray parts = content == null ? null : content.getArray("parts");
        StringBuilder out = new StringBuilder();
        if (parts != null) for (int i = 0; i < parts.size(); i++) {
            JsonObject p = parts.getObject(i);
            if (p != null && !p.getBoolean("thought", false)) out.append(p.getString("text", ""));
        }
        if (out.length() == 0) {
            if (blocked != null) throw new Blocked("blocked by Gemini (" + blocked + ")");
            if (finish != null && BLOCK_FINISH.contains(finish)) throw new Blocked("blocked by Gemini (" + finish + ")");
            throw new IOException("empty reply" + (c == null ? "" : " (" + (finish == null ? "?" : finish) + ")"));
        }
        JsonArray outLines;
        try {
            outLines = JsonParser.object().from(out.toString()).getArray("lines");
        } catch (Exception e) {
            throw new IOException("reply is not JSON");
        }
        Map<String, String> byId = new HashMap<>();
        if (outLines != null) for (int i = 0; i < outLines.size(); i++) {
            JsonObject l = outLines.getObject(i);
            if (l == null) continue;
            String id = l.getString("id", "").trim();
            String t = l.getString("t", "").trim();
            if (!id.isEmpty() && !t.isEmpty() && !byId.containsKey(id)) byId.put(id, t);
        }
        return byId;
    }

    private static String problem(Book b, String src, String t) {
        boolean tr = b.lang.startsWith("tr");
        boolean cjkTarget = b.lang.startsWith("ja") || b.lang.startsWith("zh") || b.lang.startsWith("ko");
        if (!cjkTarget && CJK.matcher(t).find()) return "has CJK letters";
        if (alien(src, t)) return "has letters from another alphabet";
        if (tr && (DIALECT.matcher(t).find() || TITLE_TAIL.matcher(t).find() || SPOKEN.matcher(t).find())) return "has a non-standard Turkish word";
        if (tr && addedHonorific(src, t)) return "added an honorific";
        if (tr && hesitates(src, t)) return "added a hesitation word";
        if (tr && AND_START.matcher(src).find() && !src.trim().endsWith("?") && YA_START.matcher(t).find()) return "turned AND into YA";
        if (tr && misspelled(src, t)) return "has a misspelled Turkish word";
        String left = tr && (b.from.isEmpty() || b.from.startsWith("en")) ? leftover(src, t) : null;
        if (left != null) return "left the English word " + Trace.q(left);
        if (untouched(src, t)) return "came back untranslated";
        if (clipped(src, t)) return "looks cut at the start";
        return null;
    }

    private static final java.util.regex.Pattern EN_WORD = java.util.regex.Pattern.compile("(?<!\\p{L})[A-Za-z]{4,}(?!\\p{L})");
    private static final Set<String> SHARED = new HashSet<>(java.util.Arrays.asList("film", "plan", "robot", "radar", "pizza", "golf", "video", "alarm", "panel", "normal", "final", "global", "metal", "model", "ideal", "internet", "sofa", "tank", "drama", "opera", "total"));

    static String leftover(String src, String t) {
        Set<String> lower = new HashSet<>();
        java.util.regex.Matcher m = EN_WORD.matcher(src);
        while (m.find()) if (m.group().equals(m.group().toLowerCase(Locale.ROOT))) lower.add(m.group());
        if (lower.isEmpty()) return null;
        java.util.regex.Matcher n = EN_WORD.matcher(t);
        while (n.find()) {
            String w = n.group();
            if (w.equals(w.toLowerCase(Locale.ROOT)) && lower.contains(w) && !SHARED.contains(w)) return w;
        }
        return null;
    }

    private static Map<String, List<String>> request(Book b, List<String> send, Map<String, List<String>> texts) throws IOException {
        JsonArray lines = new JsonArray();
        for (int i = 0; i < send.size(); i++) {
            List<String> l = texts.get(send.get(i));
            for (int k = 0; k < l.size(); k++) {
                JsonObject o = new JsonObject();
                o.put("id", (i + 1) + "." + (k + 1));
                o.put("text", l.get(k));
                lines.add(o);
            }
        }
        JsonObject input = new JsonObject();
        input.put("lines", lines);
        Map<String, String> byId = ask(b, JsonWriter.string(input));
        if (b.lang.startsWith("tr")) {
            int letters = 0;
            boolean marked = false;
            for (String t : byId.values()) for (int i = 0; i < t.length(); i++) {
                char ch = t.charAt(i);
                if (Character.isLetter(ch)) letters++;
                if ("çğıöşüÇĞÖŞÜİâîûÂÎÛ".indexOf(ch) >= 0) marked = true;
            }
            if (letters >= 80 && !marked) throw new Quota("reply has no Turkish letters", 2000L, true);
        }
        Map<String, List<String>> got = new HashMap<>();
        for (int i = 0; i < send.size(); i++) {
            String u = send.get(i);
            List<String> want = texts.get(u);
            int absent = 0;
            for (int k = 0; k < want.size(); k++) if (!byId.containsKey((i + 1) + "." + (k + 1))) absent++;
            if (absent > 0) {
                Trace.at(u, "Gemini: " + absent + "/" + want.size() + " lines skipped, order may be shifted, page stays on Google");
                continue;
            }
            List<String> v = new ArrayList<>();
            int ok = 0;
            for (int k = 0; k < want.size(); k++) {
                String t = byId.get((i + 1) + "." + (k + 1));
                String p = problem(b, want.get(k), t);
                if (p != null) {
                    Trace.at(u, "Gemini: line " + (k + 1) + " " + p + ", using Google: " + Trace.q(t));
                    t = null;
                } else {
                    t = dots(want.get(k), t);
                    ok++;
                }
                v.add(t);
            }
            if (ok == 0 && !want.isEmpty()) {
                Trace.at(u, "Gemini: no lines came back for this page, keeping Google");
                continue;
            }
            if (ok < want.size()) Trace.at(u, "Gemini: " + (want.size() - ok) + "/" + want.size() + " lines missing or untranslated, those from Google");
            got.put(u, v);
        }
        return got;
    }

    private static final java.util.regex.Pattern AND_START = java.util.regex.Pattern.compile("(?i)^[^\\p{L}]*and\\s");
    private static final java.util.regex.Pattern YA_START = java.util.regex.Pattern.compile("(?iu)^[^\\p{L}]*ya\\s");
    private static final java.util.regex.Pattern HONOR = java.util.regex.Pattern.compile("(?iu)-(san|kun|chan|sama|senpai|sensei|ssi|nim)(?!\\p{L})");

    private static final java.util.regex.Pattern SPOKEN = java.util.regex.Pattern.compile("(?iu)\\p{L}{2,}[ıiuü]yo(?:m|z|nuz|nüz|sun|sunuz|lar|du|dum|dun|duk|muş)(?!\\p{L})|\\p{L}{3,}[ıiuü]yo(?!\\p{L})");
    private static final java.util.regex.Pattern SEY_START = java.util.regex.Pattern.compile("(?iu)^[^\\p{L}]*ş(?:-ş)?ey(?!\\p{L})");
    private static final java.util.regex.Pattern HESITATION = java.util.regex.Pattern.compile("(?i)^[^A-Za-z]*(?:u+h*|u+m+|e+r+|e+h*|w+e+l+|h+m+|a+h+)(?![A-Za-z])");

    private static final java.util.regex.Pattern EARLY_HESITATION = java.util.regex.Pattern.compile("(?i)^[^A-Za-z]*(?:[A-Za-z']+[^A-Za-z]+){1,2}(?:u+h+|u+m+|e+r+m+|h+m+)(?![A-Za-z])");

    static boolean hesitates(String src, String t) {
        return SEY_START.matcher(t).find() && !HESITATION.matcher(src).find() && !EARLY_HESITATION.matcher(src).find() && !src.trim().matches("(?is)^[^A-Za-z]*(?:[a-z]+-)?(?:thing|stuff|so)\\b.*");
    }

    static boolean addedHonorific(String src, String t) {
        java.util.regex.Matcher m = HONOR.matcher(t);
        while (m.find()) if (!src.toLowerCase(java.util.Locale.ROOT).contains(m.group(1).toLowerCase(java.util.Locale.ROOT))) return true;
        return false;
    }

    private static final java.util.regex.Pattern TITLE_TAIL = java.util.regex.Pattern.compile("(?i)\\p{L}-m+r?s+(?!\\p{L})");
    private static final java.util.regex.Pattern DIALECT = java.util.regex.Pattern.compile("[əƏ]|(?iu:\\p{L}*m[ıiuü]ş[e]m)(?!\\p{L})");

    static boolean alien(String src, String t) {
        java.util.Set<Character.UnicodeScript> have = new java.util.HashSet<>();
        for (int i = 0; i < src.length(); ) {
            int c = src.codePointAt(i);
            have.add(Character.UnicodeScript.of(c));
            i += Character.charCount(c);
        }
        for (int i = 0; i < t.length(); ) {
            int c = t.codePointAt(i);
            i += Character.charCount(c);
            if (!Character.isLetter(c)) continue;
            Character.UnicodeScript sc = Character.UnicodeScript.of(c);
            if (sc != Character.UnicodeScript.LATIN && !have.contains(sc)) return true;
        }
        return false;
    }

    private static final java.util.regex.Pattern LEAD_DOTS = java.util.regex.Pattern.compile("^\\s*(\\.{2,}|…)");
    private static final java.util.regex.Pattern TAIL_DOTS = java.util.regex.Pattern.compile("(\\.{2,}|…)\\s*$");
    private static final java.util.regex.Pattern END_DOTS = java.util.regex.Pattern.compile("(\\.{2,}|…)[^\\p{L}\\p{N}]*$");

    static String dots(String src, String t) {
        if (LEAD_DOTS.matcher(src).find() && !LEAD_DOTS.matcher(t).find()) t = "..." + t;
        if (TAIL_DOTS.matcher(src).find() && !END_DOTS.matcher(t).find()) t = t.replaceAll("[.,;:]?\\s*$", "") + "...";
        return t;
    }

    static boolean clipped(String src, String t) {
        if (LEAD_DOTS.matcher(src).find()) return false;
        int a = first(src);
        int b = first(t);
        return a >= 0 && b >= 0 && Character.isUpperCase(a) && Character.isLowerCase(b);
    }

    private static int first(String s) {
        for (int i = 0; i < s.length(); ) {
            int c = s.codePointAt(i);
            if (Character.isLetter(c)) return c;
            if (Character.isDigit(c)) return -1;
            i += Character.charCount(c);
        }
        return -1;
    }

    private static String post(String json) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(ENDPOINT).openConnection();
        c.setConnectTimeout(12000);
        c.setReadTimeout(60000);
        c.setDoOutput(true);
        c.setRequestMethod("POST");
        c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        c.setRequestProperty("x-goog-api-key", key());
        try {
            try (OutputStream out = c.getOutputStream()) {
                out.write(json.getBytes(StandardCharsets.UTF_8));
            }
            int code = c.getResponseCode();
            String text = read(code >= 400 ? c.getErrorStream() : c.getInputStream());
            if (code == 429) {
                boolean day = text.contains("PerDay");
                long wait = day ? 3600_000L : retryDelay(text);
                throw new Quota("429 quota" + (day ? " (daily)" : ""), wait, true);
            }
            if (code == 400 || code == 401 || code == 403) throw new Quota(code + " invalid key or request", 600_000L, false);
            if (code >= 500) throw new Quota("HTTP " + code, 15000L, true);
            if (code >= 400) throw new IOException("HTTP " + code);
            return text;
        } finally {
            c.disconnect();
        }
    }

    private static long retryDelay(String text) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"retryDelay\"\\s*:\\s*\"(\\d+)(?:\\.\\d+)?s\"").matcher(text);
        if (m.find()) return Math.max(5000L, Long.parseLong(m.group(1)) * 1000L + 1000L);
        return 60000L;
    }

    private static String read(InputStream in) throws IOException {
        if (in == null) return "";
        try (InputStream s = in) {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int n;
            while ((n = s.read(chunk)) > 0) buf.write(chunk, 0, n);
            return new String(buf.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
