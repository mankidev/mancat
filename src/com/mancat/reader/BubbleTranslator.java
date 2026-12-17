package com.mancat.reader;

import android.graphics.Bitmap;
import android.graphics.Rect;

import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.common.MlKitException;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;
import com.grack.nanojson.JsonArray;
import com.grack.nanojson.JsonObject;
import com.grack.nanojson.JsonParser;
import com.grack.nanojson.JsonWriter;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

public final class BubbleTranslator {

    public static final class Result {
        public final String original;
        public final String translated;

        public Result(String original, String translated) {
            this.original = original;
            this.translated = translated;
        }
    }

    public static final class Failure extends IOException {
        public final int code;

        Failure(int code, String message) {
            super(message);
            this.code = code;
        }
    }

    public static final class Spot {
        public final Rect box;
        public final String source;
        public String text = "";
        public final List<Rect> parts = new ArrayList<>();
        public final List<String> partTexts = new ArrayList<>();
        public final List<byte[]> patches = new ArrayList<>();
        public final List<Rect> patchAts = new ArrayList<>();
        public boolean placed;
        public boolean keep;
        public boolean whole;
        public float[] quad;
        public String font = "";
        public String lang = "";
        public String engine = "";

        Spot(Rect box, String source) {
            this.box = box;
            this.source = source;
        }

        Spot copy() {
            Spot s = new Spot(new Rect(box), source);
            for (Rect r : parts) s.parts.add(new Rect(r));
            s.partTexts.addAll(partTexts);
            s.whole = whole;
            s.quad = quad == null ? null : quad.clone();
            s.font = font;
            return s;
        }
    }

    private static final ThreadLocal<String> PAGE_URL = new ThreadLocal<>();
    private static final java.util.Map<String, List<Spot>> PRESCAN = new java.util.LinkedHashMap<String, List<Spot>>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(java.util.Map.Entry<String, List<Spot>> e) {
            return size() > 160;
        }
    };
    private static final java.util.Map<String, java.io.File> FILES = new java.util.concurrent.ConcurrentHashMap<>();

    private static List<Spot> prescanned(String url) {
        synchronized (PRESCAN) {
            List<Spot> got = PRESCAN.get(url);
            if (got == null) return null;
            List<Spot> out = new ArrayList<>();
            for (Spot s : got) out.add(s.copy());
            return out;
        }
    }

    private static void keepScan(String url, List<Spot> spots) {
        if (url == null || !Gemini.enabled()) return;
        List<Spot> c = new ArrayList<>();
        for (Spot s : spots) c.add(s.copy());
        synchronized (PRESCAN) {
            PRESCAN.put(url, c);
        }
    }

    private static final java.util.Set<String> STALE = java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<>());

    public static void forgetAll(List<String> urls) {
        for (String u : urls) {
            forget(u);
            STALE.add(u);
            synchronized (PRESCAN) {
                PRESCAN.remove(u);
            }
        }
    }

    public static void forget(String url) {
        java.io.File f = url == null ? null : FILES.get(url);
        if (f == null) return;
        f.delete();
        new java.io.File(f.getPath() + ".log").delete();
    }

    public static void preread(String url, Tiles t, String from, List<String> names, String country) throws IOException {
        if (url == null || t == null || !Gemini.enabled() || Gemini.known(url)) return;
        boolean rtl = "JP".equals(country);
        Trace.Book book = Trace.open(url);
        Trace.Book was = Trace.current();
        Trace.attach(book);
        try {
            List<Spot> spots = prescanned(url);
            if (spots == null) {
                Trace.log("PRESCAN (for Gemini) %s", url);
                spots = ocr(url, t, from, names, rtl);
            }
            Gemini.offer(url, chain(spots, from).src);
        } finally {
            Trace.attach(was);
        }
    }

    public static final int NO_TEXT = -1;
    public static final int NOT_READY = -2;

    private static final java.util.Map<String, String> PHRASES = new java.util.HashMap<>();

    static {
        String[] p = {"i see", "Anlıyorum", "okay", "Tamam", "ok", "Tamam", "welcome back", "Hoş geldin", "welcome home", "Hoş geldin",
                "i'm home", "Ben geldim", "sis", "Abla", "sorry", "Özür dilerim", "thanks", "Sağ ol", "thank you", "Teşekkür ederim",
                "huh", "Ha", "what", "Ne", "really", "Gerçekten mi", "wait", "Bekle", "hey", "Hey", "yeah", "Evet", "yes", "Evet", "no", "Hayır",
                "right", "Değil mi", "i know right", "Aynen öyle", "sure", "Tabii", "got it", "Anladım", "geez", "Of ya", "sigh", "Of",
                "stop", "Dur", "stop it", "Kes şunu", "private", "Er", "miss", "Iska", "missed", "Iskaladı", "good grief", "Hay aksi",
                "run", "Kaç", "look", "Bak", "hurry", "Acele et", "come on", "Hadi", "let's go", "Hadi gidelim", "watch out", "Dikkat et",
                "look out", "Dikkat", "help", "İmdat", "move", "Çekil", "get down", "Eğil", "shut up", "Kapa çeneni", "damn it", "Kahretsin",
                "dammit", "Kahretsin", "damn", "Lanet olsun", "shit", "Kahretsin", "crap", "Hay aksi", "oh no", "Olamaz", "no way", "Olamaz",
                "what the", "Ne oluyor", "what the hell", "Ne oluyor ya", "come here", "Buraya gel", "please", "Lütfen", "calm down", "Sakin ol",
                "listen", "Dinle", "seriously", "Cidden mi", "wow", "Vay", "whoa", "Vay", "ouch", "Ah", "ow", "Ah", "ugh", "Of", "hmm", "Hmm",
                "who", "Kim", "why", "Neden", "where", "Nerede", "how", "Nasıl", "idiot", "Aptal", "you idiot", "Seni aptal", "bastard", "Piç",
                "you bastard", "Seni piç", "why you", "Seni var ya", "thank goodness", "Çok şükür", "thank god", "Çok şükür",
                "bring it on", "Gel bakalım", "here i come", "Geliyorum", "i'm coming", "Geliyorum", "hang on", "Bekle", "now we're talking", "İşte şimdi oldu", "now we're talkin'", "İşte şimdi oldu",
                "talk is cheap", "Laf ucuz", "talk's cheap", "Laf ucuz", "agreed", "Katılıyorum", "i agree", "Katılıyorum", "hold on", "Bekle",
                "hey you", "Hey sen", "nice", "Güzel", "great", "Harika", "perfect", "Mükemmel", "excuse me", "Affedersin", "hello", "Merhaba",
                "hi", "Selam", "bye", "Görüşürüz", "goodbye", "Hoşça kal", "see ya", "Görüşürüz", "careful", "Dikkat et", "be careful", "Dikkatli ol",
                "it's over", "Bitti", "gotcha", "Yakaladım", "got you", "Yakaladım", "not yet", "Henüz değil", "of course", "Tabii ki",
                "exactly", "Aynen", "fine", "Peki", "alright", "Peki", "all right", "Peki", "what's wrong", "Ne oldu", "are you okay", "İyi misin",
                "are you ok", "İyi misin", "are you all right", "İyi misin", "you okay", "İyi misin", "my bad", "Benim hatam", "oops", "Hay aksi",
                "ngah", "Agh", "gah", "Ah", "argh", "Ahh", "agh", "Agh", "nngh", "Ngh", "goddammit", "Kahretsin", "goddamn it", "Kahretsin",
                "jerk", "Pislik", "you jerk", "Seni pislik", "you got this", "Yapabilirsin", "you can do it", "Yapabilirsin",
                "if only just", "Kıl payı da olsa", "talk about an away game", "Tam deplasman havası", "no surprise there", "Şaşırmadım",
                "you run outta gas already", "Şimdiden yoruldun mu", "you ran out of gas already", "Şimdiden yoruldun mu",
                "you out of gas already", "Şimdiden yoruldun mu"};
        for (int i = 0; i < p.length; i += 2) PHRASES.put(p[i], p[i + 1]);
    }
    public static final ThreadLocal<Boolean> BACKGROUND = new ThreadLocal<>();
    private static final java.util.regex.Pattern KANA_ONLY = java.util.regex.Pattern.compile("[\\p{InHiragana}\\p{InKatakana}ー・\\s.:!?！？、。]+");
    private static final java.util.regex.Pattern HAN = java.util.regex.Pattern.compile("\\p{IsHan}");
    private static final java.util.Map<Thread, HttpURLConnection> OPEN = new java.util.concurrent.ConcurrentHashMap<>();
    private static volatile String guessedFrom;

    private static final String GOOGLE = "https://translate.googleapis.com/translate_a/t?client=dict-chrome-ex&sl=auto&tl=";
    private static final String UA = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36";
    private static final java.util.Map<String, TextRecognizer> RECOGNIZERS = new java.util.HashMap<>();

    private BubbleTranslator() {
    }

    private static String script(String from) {
        if (from == null) return "";
        if (from.startsWith("ja")) return "ja";
        if (from.startsWith("ko")) return "ko";
        if (from.startsWith("zh")) return "zh";
        return "";
    }

    private static synchronized TextRecognizer recognizer(String from) {
        String id = script(from);
        TextRecognizer r = RECOGNIZERS.get(id);
        if (r == null) {
            switch (id) {
                case "ja":
                    r = TextRecognition.getClient(new com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions.Builder().build());
                    break;
                case "ko":
                    r = TextRecognition.getClient(new com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions.Builder().build());
                    break;
                case "zh":
                    r = TextRecognition.getClient(new com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions.Builder().build());
                    break;
                default:
                    r = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
            }
            RECOGNIZERS.put(id, r);
        }
        return r;
    }

    public static List<Spot> readPage(Tiles t, String from) throws IOException {
        Bitmap[] soft = new Bitmap[t.parts.size()];
        for (int i = 0; i < soft.length; i++) soft[i] = t.soft(i);
        List<Spot> got = new ArrayList<>();
        for (Spot sp : scan(t, soft, from)) if (!junk(sp.source, null)) got.add(sp);
        return got;
    }

    private static final java.util.Set<String> ASKED = java.util.Collections.synchronizedSet(new java.util.HashSet<>());

    public static void warm(String from) {
        try {
            TextRecognizer r = recognizer(from);
            ensureModule(r, from);
            Bitmap b = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888);
            r.process(InputImage.fromBitmap(b, 0));
        } catch (Throwable ignored) {
        }
    }

    private static void ensureModule(TextRecognizer r, String from) {
        String id = script(from);
        if (!ASKED.add(id)) return;
        try {
            com.google.android.gms.common.moduleinstall.ModuleInstallClient c = com.google.android.gms.common.moduleinstall.ModuleInstall.getClient(com.mancat.app.App.get());
            c.areModulesAvailable(r).addOnSuccessListener(res -> {
                if (res.areModulesAvailable()) return;
                Trace.at("mlkit", "ML Kit model missing (" + (id.isEmpty() ? "latin" : id) + "), asking Play services to download");
                c.installModules(com.google.android.gms.common.moduleinstall.ModuleInstallRequest.newBuilder().addApi(r).build())
                        .addOnSuccessListener(x -> Trace.at("mlkit", "ML Kit model install " + (x.areModulesAlreadyInstalled() ? "already done" : "started")))
                        .addOnFailureListener(e -> {
                            ASKED.remove(id);
                            Trace.at("mlkit", "ML Kit model install failed: " + e);
                        });
            }).addOnFailureListener(e -> ASKED.remove(id));
        } catch (Throwable e) {
            ASKED.remove(id);
        }
    }

    private static final java.util.concurrent.atomic.AtomicInteger TAPS = new java.util.concurrent.atomic.AtomicInteger();

    public static Result translate(BubbleFinder.Region region, String lang, String from, String known, NameGuard guard) throws IOException {
        Trace.Book book = Trace.open("tap " + TAPS.incrementAndGet());
        Trace.Book was = Trace.current();
        Trace.attach(book);
        long t0 = System.currentTimeMillis();
        try {
            Trace.log("TAP TRANSLATION: area x=%d y=%d %dx%d, bubble=%s, target=%s, source language=%s",
                    region.x, region.y, region.crop.getWidth(), region.crop.getHeight(), region.bubble, lang, from);
            Trace.log("text read earlier (page OCR): %s", known == null ? "none" : Trace.q(known));
            Result r = tapOnce(region, lang, from, known, guard);
            Trace.log("RESULT (%d ms): %s => %s", System.currentTimeMillis() - t0, Trace.q(r.original), Trace.q(r.translated));
            return r;
        } catch (IOException | RuntimeException e) {
            Trace.log("ERROR (%d ms): %s", System.currentTimeMillis() - t0, Trace.err(e));
            throw e;
        } finally {
            Trace.attach(was);
        }
    }

    private static Result tapOnce(BubbleFinder.Region region, String lang, String from, String known, NameGuard guard) throws IOException {
        Trace.log("yol: ML Kit + Google");
        String text = known != null ? known : read(region, from);
        if (text.isEmpty()) throw new Failure(NO_TEXT, "no text");
        String clean = tidy(text, from);
        Trace.log("ML Kit text: %s, clean: %s", Trace.q(text), Trace.q(clean));
        String out = guarded(clean, lang, guard);
        if (shouting(text)) out = out.toUpperCase(Locale.forLanguageTag(lang));
        return new Result(text, plain(out, lang));
    }

    private static final java.util.regex.Pattern CREDIT = java.util.regex.Pattern.compile(
            "(?i)(https?://|www\\.|(?<=[\\p{L}\\p{N}])\\.(com|net|org|io|xyz|tr|me|gg|site|online|to|cc)\\b|discord|patreon|ko-?fi|paypal|instagram|twitter|facebook|tiktok"
                    + "|scans?\\b|scanlat|fansub|\\b(tl|pr|ts|qc|cl|rd|clean|redraw|typeset|typesetter|typesetting|proofread|proofreader|editor|raw|raws|l[ae]tt?er(?:ing|er)s?|transl\\p{L}*)\\s*[:/\\-–]|^\\s*(story|art|script|lettered|translated|edited)(\\s+by)?\\s*[:/]"
                    + "|\\braws\\b|\\btls\\b|^\\s*story\\s*[|:·].*\\bart\\b|^\\s*\\S*(?:translations|scans|scanlations)\\s*$|(?-i:^\\s*(?:TL|PR|TS|QC|CL|RD)\\s+\\p{Lu}\\p{Ll}+\\s*$)|글\\s*[|:]|그림\\s*[|:]|original work\\s*:|on ?the ?web\\s*[=:/-]|^\\s*credits?\\b|(?-i:^\\s*by\\s+\\p{Lu}\\p{Ll}[\\p{L}'’]*(?:\\s+\\p{Lu}\\p{Ll}[\\p{L}'’]*){1,2}\\s*$)|\\b(letterer|pencil?ler|colou?rist|inker)\\b|\\bcredits?\\s*[:/]|join us|discover more chapters|read (it )?(at|on)\\b|\\bc\\s?h?\\s?a\\s?p\\s?[t1il]\\s?e\\s?r\\s*[a-z]?\\d|\\bch\\.?\\s*\\d|\\bepisode\\s*\\d|\\bep\\.?\\s*\\d|bölüm\\s*\\d|©)");

    public static volatile java.io.File store;
    private static final long LOG_KEEP = 24L * 3600 * 1000;
    private static final long LIMIT = 150L * 1024 * 1024;
    private static final java.util.concurrent.atomic.AtomicInteger SAVES = new java.util.concurrent.atomic.AtomicInteger();

    public static List<Spot> page(String url, Tiles t, String lang, String from, List<String> names, String country, List<String> before, NameGuard guard) throws IOException {
        Style style = Style.of(country, t.width, t.height);
        Typesetter.strip = style.webtoon();
        boolean rtl = "JP".equals(country);
        Trace.Book book = Trace.open(url);
        Trace.Book was = Trace.current();
        Trace.attach(book);
        try {
            Trace.log("PAGE %s", url);
            Trace.log("input: %dx%d px, %d parts, target=%s, source language=%s, country=%s, style=%s, rtl=%s, background=%s",
                    t.width, t.height, t.parts.size(), lang, from, country, style.id, rtl, Boolean.TRUE.equals(BACKGROUND.get()));
            Trace.log("engine: " + (Gemini.enabled() ? "Gemini+Google" : "Google") + ", names=%d, character name guard=%s",
                    names == null ? 0 : names.size(), guard == null || guard.isEmpty() ? "no" : "yes");
            java.io.File f = url == null ? null : file(url, lang, style, from);
            if (f != null) FILES.put(url, f);
            if (f != null && STALE.remove(url)) {
                f.delete();
                new java.io.File(f.getPath() + ".log").delete();
            }
            List<Spot> raw = f == null ? null : load(f);
            if (raw != null) {
                Trace.log("CACHE: loaded from disk (%s), %d bubbles, age %d min%s", f.getName(), raw.size(),
                        (System.currentTimeMillis() - f.lastModified()) / 60000, Trace.spots(raw));
                if (book != null) Trace.paste(url, readLog(f));
            } else {
                Trace.log("cache: none, translating from scratch");
                List<Object[]> log = new ArrayList<>();
                PREPPED.set(log);
                PAGE_URL.set(url);
                try {
                    raw = fresh(t, style, lang, from, names, rtl, before, guard);
                } catch (IOException | RuntimeException e) {
                    Trace.log("ERROR: translation failed: %s", Trace.err(e));
                    throw e;
                } finally {
                    PREPPED.remove();
                    PAGE_URL.remove();
                }
                try {
                    keepSheet(url, log);
                } catch (RuntimeException | OutOfMemoryError ignored) {
                }
                Trace.log("translation result: %d bubbles, cache %s%s", raw.size(), f != null ? "written" : "not written (no storage)", Trace.spots(raw));
                if (f != null) save(f, raw);
            }
            for (Spot s : raw) s.lang = lang == null ? "" : lang;
            List<Spot> out = raw.isEmpty() ? raw : Typesetter.apply(t, raw);
            Trace.log("DONE: sent to typesetting %d, placed on screen %d", raw.size(), out.size());
            if (book != null && f != null && f.isFile()) writeLog(f, Trace.text(url));
            return out;
        } finally {
            Trace.attach(was);
        }
    }

    private static String readLog(java.io.File f) {
        java.io.File l = new java.io.File(f.getPath() + ".log");
        if (!l.isFile()) return null;
        try {
            return new String(java.nio.file.Files.readAllBytes(l.toPath()), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null;
        }
    }

    private static void writeLog(java.io.File f, String text) {
        if (text == null || text.contains("CACHE: loaded from disk")) return;
        try {
            java.nio.file.Files.write(new java.io.File(f.getPath() + ".log").toPath(), text.getBytes(StandardCharsets.UTF_8));
        } catch (IOException ignored) {
        }
    }

    private static java.io.File file(String url, String lang, Style style, String from) {
        java.io.File dir = store;
        if (dir == null) return null;
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-1");
            byte[] h = md.digest((url + "\n" + lang + "\n" + "g" + "\n" + style.id + (script(from).isEmpty() ? "" : "\n" + script(from)) + "\nv12").getBytes(StandardCharsets.UTF_8));
            StringBuilder b = new StringBuilder();
            for (byte x : h) b.append(String.format("%02x", x));
            return new java.io.File(dir, b + ".json");
        } catch (java.security.NoSuchAlgorithmException e) {
            return null;
        }
    }

    private static List<Spot> load(java.io.File f) {
        if (!f.isFile()) return null;
        try {
            JsonArray a = JsonParser.array().from(new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            List<Spot> out = new ArrayList<>();
            for (int i = 0; i < a.size(); i++) {
                JsonObject o = a.getObject(i);
                Spot s = new Spot(rect(o.getArray("box")), o.getString("source", ""));
                s.text = o.getString("text", "");
                s.keep = o.getBoolean("keep", false);
                s.whole = o.getBoolean("whole", false);
                JsonArray qa = o.getArray("quad");
                if (qa != null && qa.size() == 8) { s.quad = new float[8]; for (int qi = 0; qi < 8; qi++) s.quad[qi] = (float) qa.getDouble(qi); }
                s.font = o.getString("font", "");
                s.engine = o.getString("engine", "");
                JsonArray parts = o.getArray("parts");
                JsonArray texts = o.getArray("partTexts");
                if (parts != null) for (int k = 0; k < parts.size(); k++) s.parts.add(rect(parts.getArray(k)));
                if (texts != null) for (int k = 0; k < texts.size(); k++) s.partTexts.add(texts.getString(k));
                out.add(s);
            }
            f.setLastModified(System.currentTimeMillis());
            return out;
        } catch (Exception e) {
            return null;
        }
    }

    private static void prune(java.io.File dir) {
        java.io.File[] all = dir.listFiles();
        if (all == null) return;
        long now = System.currentTimeMillis();
        List<java.io.File> kept = new ArrayList<>();
        long total = 0;
        for (java.io.File o : all) {
            String n = o.getName();
            if (n.endsWith(".log") && now - o.lastModified() > LOG_KEEP || n.endsWith(".tmp") && now - o.lastModified() > 3600000L) {
                o.delete();
                continue;
            }
            kept.add(o);
            total += o.length();
        }
        if (total <= LIMIT) return;
        kept.sort((a, b) -> Long.compare(a.lastModified(), b.lastModified()));
        for (java.io.File o : kept) {
            if (total <= LIMIT * 4 / 5) break;
            total -= o.length();
            o.delete();
        }
    }

    private static void save(java.io.File f, List<Spot> spots) {
        try {
            JsonArray a = new JsonArray();
            for (Spot s : spots) {
                JsonObject o = new JsonObject();
                o.put("box", rect(s.box));
                o.put("source", s.source);
                o.put("text", s.text);
                o.put("keep", s.keep);
                o.put("whole", s.whole);
                if (s.quad != null) { JsonArray qa = new JsonArray(); for (float v : s.quad) qa.add((double) v); o.put("quad", qa); }
                o.put("font", s.font);
                o.put("engine", s.engine);
                JsonArray parts = new JsonArray();
                for (Rect r : s.parts) parts.add(rect(r));
                JsonArray texts = new JsonArray();
                texts.addAll(s.partTexts);
                o.put("parts", parts);
                o.put("partTexts", texts);
                a.add(o);
            }
            java.io.File dir = f.getParentFile();
            if (dir != null && !dir.isDirectory() && !dir.mkdirs()) return;
            java.io.File tmp = new java.io.File(f.getPath() + ".tmp");
            java.nio.file.Files.write(tmp.toPath(), JsonWriter.string(a).getBytes(StandardCharsets.UTF_8));
            if (!tmp.renameTo(f)) tmp.delete();
            if (SAVES.incrementAndGet() % 40 == 1 && dir != null) {
                prune(dir);
            }
        } catch (IOException ignored) {
        }
    }

    private static JsonArray rect(Rect r) {
        JsonArray a = new JsonArray();
        a.add(r.left);
        a.add(r.top);
        a.add(r.right);
        a.add(r.bottom);
        return a;
    }

    private static Rect rect(JsonArray a) {
        return new Rect(a.getInt(0), a.getInt(1), a.getInt(2), a.getInt(3));
    }

    private static List<Spot> fresh(Tiles t, Style style, String lang, String from, List<String> names, boolean rtl, List<String> before, NameGuard guard) throws IOException {
        List<Spot> spots = ocr(PAGE_URL.get(), t, from, names, rtl);
        if (spots.isEmpty()) return spots;
        google(spots, lang, from, guard);
        return finish(spots, lang);
    }

    private static List<Spot> ocr(String url, Tiles t, String from, List<String> names, boolean rtl) throws IOException {
        List<Spot> pre = url == null ? null : prescanned(url);
        if (pre != null) {
            Trace.log("OCR: taken from prescan, %d bubbles", pre.size());
            return pre;
        }
        Bitmap[] soft = new Bitmap[t.parts.size()];
        for (int i = 0; i < soft.length; i++) soft[i] = t.soft(i);
        java.util.concurrent.Callable<List<Spot>> read = () -> {
            long t0 = System.currentTimeMillis();
            List<Spot> got = new ArrayList<>();
            List<Spot> all = scan(t, soft, from);
            for (Spot s : all) {
                if (!junk(s.source, names)) got.add(s);
                else Trace.log("OCR dropped (junk/name/credit): %s %s", Trace.r(s.box), Trace.q(s.source));
            }
            order(got, rtl);
            Trace.log("OCR done: %d ms, raw %d, clean %d (order %s)%s", System.currentTimeMillis() - t0, all.size(), got.size(), rtl ? "right to left" : "left to right", Trace.spots(got));
            return got;
        };
        read = Trace.wrap(read);
        Trace.log("yol: ML Kit OCR + Google");
        List<Spot> spots;
        try {
            spots = read.call();
        } catch (IOException | RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException(e);
        }
        boolean eastern = Style.raw(from) != null;
        List<Spot> seen = new ArrayList<>(spots);
        for (int k = 0; k < seen.size(); k++) {
            Spot s = seen.get(k);
            if (eastern && repeatedSound(s.source)) {
                Trace.log("OCR leftover skipped (katakana sound effect): %s", Trace.q(s.source));
                spots.remove(s);
                continue;
            }
            if (eastern && cjkCount(s.source) >= 2) continue;
            boolean joined = k + 1 < seen.size() && LEAD_DOTS.matcher(seen.get(k + 1).source).find();
            String bare = s.source.trim().replaceAll("[^A-Za-z]", "");
            String stem = s.source.trim().replaceAll("['’].*$", "").replaceAll("[^A-Za-z]", "");
            boolean word = bare.length() >= 3 && (Words.known(bare) || stem.length() >= 3 && Words.known(stem)) || TINY.contains(bare.toLowerCase(Locale.ROOT));
            boolean said = english(from) && s.box.height() < t.width * 0.04f && word && !s.source.trim().matches("[a-z]+");
            if (!joined && !said && letters(s.source) < 8 && !s.source.trim().matches("(?s).*\\s.*|.*[!?.…,]$")) {
                Trace.log("OCR leftover skipped (short single word, may be a sound effect): %s", Trace.q(s.source));
                spots.remove(s);
            }
        }
        if (spots.isEmpty()) Trace.log("OCR found no text");
        keepScan(url, spots);
        return spots;
    }

    private static final java.util.Set<String> TINY = new java.util.HashSet<>(java.util.Arrays.asList(
            "no", "do", "as", "is", "it", "me", "my", "so", "go", "up", "we", "he", "be", "to", "if", "or", "of", "in", "on", "at", "by", "us", "an", "am", "ok", "i"));

    private static final java.util.Map<String, Bitmap> SHEETS = new java.util.LinkedHashMap<String, Bitmap>(8, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(java.util.Map.Entry<String, Bitmap> e) {
            return size() > 6;
        }
    };
    private static final ThreadLocal<List<Object[]>> PREPPED = new ThreadLocal<>();

    public static Bitmap sheet(String url) {
        synchronized (SHEETS) {
            return SHEETS.get(url);
        }
    }

    private static void keepSheet(String url, List<Object[]> got) {
        if (url == null || got == null || got.isEmpty()) return;
        int cell = 260;
        int cols = 3;
        int rowsN = (got.size() + cols - 1) / cols;
        Bitmap out = Bitmap.createBitmap(cell * cols, rowsN * (cell + 70), Bitmap.Config.ARGB_8888);
        android.graphics.Canvas c = new android.graphics.Canvas(out);
        c.drawColor(0xFFDDDDDD);
        android.text.TextPaint tp = new android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        tp.setColor(0xFFC00000);
        tp.setTextSize(20);
        android.graphics.Paint fp = new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG);
        for (int i = 0; i < got.size(); i++) {
            Bitmap b = (Bitmap) got.get(i)[0];
            String txt = (String) got.get(i)[1];
            int x = (i % cols) * cell;
            int y = (i / cols) * (cell + 70);
            float k = Math.min((cell - 8f) / b.getWidth(), (cell - 8f) / b.getHeight());
            int dw = Math.round(b.getWidth() * k);
            int dh = Math.round(b.getHeight() * k);
            c.drawBitmap(b, null, new Rect(x + 4, y + 4, x + 4 + dw, y + 4 + dh), fp);
            android.text.StaticLayout lay = android.text.StaticLayout.Builder.obtain(txt, 0, txt.length(), tp, cell - 8).setMaxLines(3).build();
            c.save();
            c.translate(x + 4, y + cell);
            lay.draw(c);
            c.restore();
            b.recycle();
        }
        synchronized (SHEETS) {
            SHEETS.put(url, out);
        }
    }


    private static boolean eastern(int c) {
        Character.UnicodeScript s = Character.UnicodeScript.of(c);
        return s == Character.UnicodeScript.HAN || s == Character.UnicodeScript.HIRAGANA || s == Character.UnicodeScript.KATAKANA || s == Character.UnicodeScript.HANGUL;
    }

    static int cjkCount(String s) {
        return s == null ? 0 : (int) s.codePoints().filter(BubbleTranslator::eastern).count();
    }



    private static final java.util.regex.Pattern LEAD_DOTS = java.util.regex.Pattern.compile("^\\s*(\\.{2,}|…)\\s*");
    private static final java.util.regex.Pattern TAIL_DASH = java.util.regex.Pattern.compile("[A-Za-z][-–—]\\s*$");
    private static final java.util.regex.Pattern TAIL_DOTS = java.util.regex.Pattern.compile("\\s*(\\.{2,}|…)\\s*$");

    private static final java.util.Set<String> DANGLING = new java.util.HashSet<>(java.util.Arrays.asList(
            "were", "was", "is", "are", "am", "be", "been", "the", "a", "an", "to", "of", "with", "for", "from",
            "that", "my", "your", "his", "her", "their", "our", "its", "than", "as", "at", "in", "on", "by", "into", "about",
            "because", "if", "when", "will", "would", "can", "could", "should", "have", "has", "had", "do", "does", "did", "not", "very", "really"));

    private static final java.util.regex.Pattern AUX_START = java.util.regex.Pattern.compile(
            "(?i)^[^A-Za-z]*(will|would|can|could|should|must|might|is|are|was|were|has|had)\\s+"
                    + "(?!(you|i|he|she|it|we|they|this|that|there|these|those|the|a|an|my|your|his|her|our|their|not|anyone|anybody|someone|somebody|everyone|everybody|something|anything|nothing|it's|that's)\\b)[a-z]");

    private static final java.util.regex.Pattern FRAGMENT = java.util.regex.Pattern.compile("(?i)^[^A-Za-z]*(?:(?!(?:some|no|any|every)?thing\\b|morning\\b|evening\\b|king\\b|ring\\b|spring\\b|ceiling\\b|building\\b|wedding\\b)[a-z]{2,}ing|with|about|for|to|at|from|like|over|after|before|without)\\b");

    static boolean continues(String a, String b) {
        a = a.trim();
        b = b.trim();
        if (a.isEmpty() || b.isEmpty()) return false;
        if (shouting(a) && !shouting(b) && !b.contains(" ")) return false;
        if (a.endsWith("?") && b.endsWith("?") && FRAGMENT.matcher(b).find() && b.split("\\s+").length <= 5) return true;
        char last = a.charAt(a.length() - 1);
        if (last == ',' || last == '-' || last == '–' || last == '—') return true;
        boolean tail = TAIL_DOTS.matcher(a).find();
        boolean lead = LEAD_DOTS.matcher(b).find();
        if (tail && lead) return true;
        if (tail && AUX_START.matcher(b).find()) return true;
        if (Character.isLetter(last) && shouting(a) && shouting(b)) {
            String[] w = a.split("[^A-Za-z']+");
            if (w.length > 0 && DANGLING.contains(w[w.length - 1].toLowerCase(Locale.ROOT))) return true;
        }
        if (Character.isLetter(last) && a.split("\\s+").length >= 3 && !shouting(b)) {
            char first = 0;
            for (int i = 0; i < b.length(); i++) if (Character.isLetter(b.charAt(i))) {
                first = b.charAt(i);
                break;
            }
            if (first != 0 && Character.isLowerCase(first)) return true;
        }
        return false;
    }

    private static List<Spot> trailing(List<List<Spot>> chains, Spot s) {
        if (!LEAD_DOTS.matcher(s.source.trim()).find()) return null;
        List<Spot> pick = null;
        double best = Double.MAX_VALUE;
        for (int k = chains.size() - 1; k >= Math.max(0, chains.size() - 3); k--) {
            List<Spot> c = chains.get(k);
            Spot e = c.get(c.size() - 1);
            if (c.size() >= 4 || !TAIL_DOTS.matcher(e.source.trim()).find() && !TAIL_DASH.matcher(e.source.trim()).find()) continue;
            int dx = Math.max(0, Math.max(e.box.left - s.box.right, s.box.left - e.box.right));
            int dy = Math.max(0, Math.max(e.box.top - s.box.bottom, s.box.top - e.box.bottom));
            double d = Math.hypot(dx, dy);
            if (d <= 1600 && d < best) {
                best = d;
                pick = c;
            }
        }
        return pick;
    }

    static final class Chains {
        final List<List<Spot>> chains = new ArrayList<>();
        final List<String> src = new ArrayList<>();
        final List<boolean[]> dots = new ArrayList<>();
    }

    static Chains chain(List<Spot> spots, String from) {
        Chains out = new Chains();
        List<List<Spot>> chains = out.chains;
        for (Spot s : spots) {
            List<Spot> last = chains.isEmpty() ? null : chains.get(chains.size() - 1);
            List<Spot> near = trailing(chains, s);
            if (near != null) near.add(s);
            else if (last != null && last.size() < 4 && continues(last.get(last.size() - 1).source, s.source)) last.add(s);
            else {
                List<Spot> c = new ArrayList<>();
                c.add(s);
                chains.add(c);
            }
        }
        List<String> src = out.src;
        List<boolean[]> dots = out.dots;
        for (List<Spot> c : chains) {
            StringBuilder b = new StringBuilder();
            boolean[] joinDots = new boolean[c.size()];
            for (int i = 0; i < c.size(); i++) {
                String t = tidy(c.get(i).source, from);
                if (i + 1 < c.size() && TAIL_DOTS.matcher(c.get(i).source).find() && LEAD_DOTS.matcher(c.get(i + 1).source).find()) {
                    joinDots[i] = true;
                    t = TAIL_DOTS.matcher(t).replaceFirst("");
                }
                if (i > 0 && joinDots[i - 1]) t = LEAD_DOTS.matcher(t).replaceFirst("");
                if (i > 0 && !t.isEmpty() && !shouting(c.get(i).source) && Character.isUpperCase(t.charAt(0)) && Character.isLowerCase(firstLetter(c.get(i).source))) t = t.substring(0, 1).toLowerCase(Locale.ROOT) + t.substring(1);
                if (b.length() > 0) b.append(' ');
                b.append(t);
            }
            src.add(b.toString());
            dots.add(joinDots);
        }
        return out;
    }

    private static void google(List<Spot> spots, String lang, String from, NameGuard guard) throws IOException {
        Chains made = chain(spots, from);
        List<List<Spot>> chains = made.chains;
        List<String> src = made.src;
        List<boolean[]> dots = made.dots;
        List<String> detected = new ArrayList<>();
        Trace.log("text translation: %d bubbles -> %d chains (adjacent sentences joined)", spots.size(), chains.size());
        long t0 = System.currentTimeMillis();
        List<String> out = null;
        String url = PAGE_URL.get();
        String engine = "google";
        if (url != null && Gemini.enabled()) {
            out = Gemini.take(url, src);
            if (out == null && !Gemini.early(url)) {
                out = Gemini.await(url, src, 10000);
                if (out == null && Gemini.known(url)) Trace.log("  Gemini did not arrive within 10 s, using Google");
            }
            if (out != null) {
                engine = "gemini";
                Trace.log("  translator: Gemini (%s)", Gemini.MODEL);
                List<Integer> gaps = new ArrayList<>();
                List<String> ask = new ArrayList<>();
                for (int k = 0; k < out.size(); k++) if (out.get(k) == null) {
                    gaps.add(k);
                    ask.add(src.get(k));
                }
                if (!gaps.isEmpty()) {
                    Trace.log("  asking Google for %d lines missing from Gemini", gaps.size());
                    List<String> got;
                    try {
                        got = translateAll(ask, lang, from, new ArrayList<>(), guard);
                    } catch (IOException e) {
                        got = new ArrayList<>();
                    }
                    for (int k = 0; k < gaps.size(); k++) out.set(gaps.get(k), k < got.size() ? got.get(k) : "");
                }
            }
        }
        if (out == null) {
            try {
                out = translateAll(src, lang, from, detected, guard);
            } catch (IOException e) {
                Trace.log("text translation FAILED (%d ms): %s", System.currentTimeMillis() - t0, Trace.err(e));
                throw e;
            }
            if (url != null && Gemini.enabled()) Gemini.offer(url, src);
        }
        for (Spot sp : spots) sp.engine = engine;
        Trace.log("text translation arrived: %d ms", System.currentTimeMillis() - t0);
        String use = from;
        if (from != null && !from.isEmpty()) {
            java.util.Map<String, Integer> votes = new java.util.HashMap<>();
            for (String d : detected) if (d != null && !d.replace("~", "").isEmpty()) votes.merge(d.replace("~", "").toLowerCase(Locale.ROOT), 1, Integer::sum);
            String top = null;
            int most = 0;
            for (java.util.Map.Entry<String, Integer> e : votes.entrySet()) if (e.getValue() > most) {
                most = e.getValue();
                top = e.getKey();
            }
            if (top != null && !top.startsWith(from) && chains.size() >= 3 && most * 10 >= chains.size() * 6) {
                guessedFrom = top;
                Trace.log("  source language label looks wrong (said %s, %d/%d chains %s): using %s", from, most, chains.size(), top, top);
            }
            String g = guessedFrom;
            if (g != null && !g.startsWith(from)) use = g;
        }
        for (int k = 0; k < chains.size(); k++) {
            List<Spot> c = chains.get(k);
            String v = k < out.size() ? out.get(k) : "";
            String d = k < detected.size() ? detected.get(k) : "";
            boolean shared = d != null && d.startsWith("~");
            if (shared) d = d.substring(1);
            boolean off = from != null && !from.isEmpty() && d != null && !d.isEmpty() && !d.toLowerCase(Locale.ROOT).startsWith(from) && !d.toLowerCase(Locale.ROOT).startsWith(use);
            boolean wrong = off && !shared;
            Trace.log("  chain %d (%d parts, detected language=%s%s): %s => %s%s", k + 1, c.size(), d == null || d.isEmpty() ? "?" : d, shared ? ", batch" : "",
                    Trace.q(src.get(k)), Trace.q(v), wrong ? "  DROPPED: language does not match source (" + from + ")" : off ? "  (batch detection, kept)" : "");
            if (wrong) v = "";
            if (c.size() == 1) {
                c.get(0).text = v;
                continue;
            }
            float[] shares = new float[c.size()];
            for (int i = 0; i < c.size(); i++) shares[i] = Math.max(1, c.get(i).source.length());
            List<String> parts = Typesetter.split(v, shares);
            boolean[] jd = dots.get(k);
            for (int i = 0; i < c.size(); i++) {
                String p = parts.get(i);
                if (!p.isEmpty() && jd[i] && !TAIL_DOTS.matcher(p).find()) p = p.replaceAll("[,;]$", "") + "...";
                if (!p.isEmpty() && i > 0 && jd[i - 1] && !LEAD_DOTS.matcher(p).find()) p = "..." + p;
                c.get(i).text = p;
            }
        }
    }

    private static char firstLetter(String s) {
        for (int i = 0; i < s.length(); i++) if (Character.isLetter(s.charAt(i))) return s.charAt(i);
        return 'A';
    }

    private static final java.util.regex.Pattern RUN = java.util.regex.Pattern.compile("(\\p{L})\\1{2,}");
    private static final java.util.regex.Pattern VOWEL = java.util.regex.Pattern.compile("[aeıioöuüAEIİOÖUÜ](?=[^aeıioöuüAEIİOÖUÜ]*$)");

    private static final java.util.regex.Pattern LAST_WORD = java.util.regex.Pattern.compile("\\p{L}+(?=[^\\p{L}]*$)");

    private static int stretch(String t) {
        java.util.regex.Matcher w = LAST_WORD.matcher(t);
        if (!w.find()) return 0;
        java.util.regex.Matcher m = RUN.matcher(w.group());
        int extra = 0;
        while (m.find()) extra += m.group().length() - 1;
        return extra;
    }

    private static String restretch(String v, int extra) {
        if (v == null || extra <= 0 || RUN.matcher(v).find()) return v;
        java.util.regex.Matcher w = LAST_WORD.matcher(v);
        if (!w.find()) return v;
        String word = w.group();
        java.util.regex.Matcher m = VOWEL.matcher(word);
        if (!m.find()) return v;
        StringBuilder add = new StringBuilder();
        for (int i = 0; i < Math.min(extra, 3); i++) add.append(m.group());
        String grown = word.substring(0, m.end()) + add + word.substring(m.end());
        return v.substring(0, w.start()) + grown + v.substring(w.end());
    }

    private static List<String> translateAll(List<String> texts, String lang, String from, List<String> detected, NameGuard guard) throws IOException {
        int[] extra = new int[texts.size()];
        boolean any = false;
        List<String> plainTexts = new ArrayList<>();
        for (int k = 0; k < texts.size(); k++) {
            extra[k] = stretch(texts.get(k));
            any |= extra[k] > 0;
            plainTexts.add(RUN.matcher(texts.get(k)).replaceAll("$1"));
        }
        List<String> out = translateFlat(plainTexts, lang, from, detected, guard);
        if (any) for (int k = 0; k < out.size() && k < extra.length; k++) {
            if (extra[k] <= 0) continue;
            String v = restretch(out.get(k), extra[k]);
            Trace.log("  stretched word: %s => %s", Trace.q(plainTexts.get(k)), Trace.q(v));
            out.set(k, v);
        }
        return out;
    }

    private static List<String> translateFlat(List<String> texts, String lang, String from, List<String> detected, NameGuard guard) throws IOException {
        Trace.log("  translator: Google");
        if (guard == null || guard.isEmpty()) return googleAll(texts, lang, detected);
        List<NameGuard.Masked> masked = new ArrayList<>();
        List<String> send = new ArrayList<>();
        for (String t : texts) {
            NameGuard.Masked m = guard.mask(t);
            masked.add(m);
            send.add(m.text);
        }
        List<String> out = googleAll(send, lang, detected);
        List<Integer> lost = new ArrayList<>();
        for (int k = 0; k < out.size() && k < masked.size(); k++) {
            NameGuard.Masked m = masked.get(k);
            if (!m.any()) continue;
            if (!m.kept(out.get(k))) {
                lost.add(k);
                continue;
            }
            String v = m.unmask(out.get(k), lang);
            Trace.log("  name guard: %s => %s", Trace.q(out.get(k)), Trace.q(v));
            out.set(k, v);
        }
        if (!lost.isEmpty()) {
            Trace.log("  name guard: placeholder lost on %d lines, retranslating without guard", lost.size());
            List<String> again = new ArrayList<>();
            for (int k : lost) again.add(texts.get(k));
            List<String> got = googleAll(again, lang, new ArrayList<>());
            for (int i = 0; i < lost.size() && i < got.size(); i++) out.set(lost.get(i), got.get(i));
        }
        return out;
    }

    private static String guarded(String text, String lang, NameGuard guard) throws IOException {
        NameGuard.Masked m = guard == null ? null : guard.mask(text);
        if (m == null || !m.any()) return google(text, lang);
        String got = google(m.text, lang);
        if (!m.kept(got)) {
            Trace.log("name guard: placeholder lost, retranslating without guard");
            return google(text, lang);
        }
        String v = m.unmask(got, lang);
        Trace.log("name guard: %s => %s", Trace.q(got), Trace.q(v));
        return v;
    }

    private static String bare(String s) {
        String v = java.text.Normalizer.normalize(s.replace('ı', 'i').replace('İ', 'I').replace('|', 'I'), java.text.Normalizer.Form.NFD).toLowerCase(Locale.ROOT);
        return v.replaceAll("[^\\p{L}\\p{N}]+", "").replaceAll("\\p{M}+", "");
    }

    private static boolean same(String a, String b) {
        String x = bare(a);
        return !x.isEmpty() && x.equals(bare(b));
    }

    private static final java.util.regex.Pattern STUTTER = java.util.regex.Pattern.compile("^\\W*(\\p{L}{1,2})(?:\\s*[-–—.…]+\\s*\\1?)*\\s*[-–—.…]+\\W*$");
    private static final java.util.regex.Pattern LEAD_STUTTER = java.util.regex.Pattern.compile("^(\\W*)(\\p{L})(\\s*[-–—]\\s*\\2)*\\s*[-–—]\\s*(?=\\p{L})", java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.UNICODE_CASE);

    static void stutter(List<Spot> spots) {
        for (int i = 0; i + 1 < spots.size(); i++) {
            Spot s = spots.get(i);
            Spot next = spots.get(i + 1);
            java.util.regex.Matcher m = STUTTER.matcher(s.source.trim());
            if (!m.matches()) continue;
            String head = m.group(1);
            String own = s.text == null ? "" : s.text.replaceAll("[^\\p{L}]", "");
            if (own.length() > 2 && !own.equalsIgnoreCase(s.source.replaceAll("[^\\p{L}]", ""))) continue;
            String nextSrc = next.source.replaceAll("^\\W+", "");
            if (!nextSrc.regionMatches(true, 0, head, 0, head.length())) continue;
            String nextTr = next.text == null ? "" : next.text.replaceAll("^\\W+", "");
            int cut = 0;
            while (cut < nextTr.length() && cut < head.length() && Character.isLetter(nextTr.charAt(cut))) cut++;
            if (cut == 0) continue;
            String lead = nextTr.substring(0, cut);
            StringBuilder b = new StringBuilder();
            String src = s.source.trim();
            int k = 0;
            while (k < src.length()) {
                if (src.regionMatches(true, k, head, 0, head.length())) {
                    b.append(Character.isUpperCase(src.charAt(k)) ? lead : lead.toLowerCase(Locale.ROOT));
                    k += head.length();
                } else b.append(src.charAt(k++));
            }
            s.text = b.toString();
        }
        for (Spot s : spots) {
            java.util.regex.Matcher m = LEAD_STUTTER.matcher(s.source);
            if (!m.find() || s.text == null) continue;
            String rep = s.source.substring(0, m.end());
            int reps = rep.replaceAll("[^-–—]", "").length();
            String t = s.text;
            java.util.regex.Matcher tm = LEAD_STUTTER.matcher(t);
            if (tm.find()) t = t.substring(tm.end());
            t = t.replaceAll("^\\s+", "");
            if (t.isEmpty() || !Character.isLetter(t.charAt(0))) continue;
            String first = t.substring(0, 1);
            StringBuilder b = new StringBuilder();
            for (int r = 0; r < reps; r++) b.append(first).append('-');
            s.text = b + t;
        }
    }

    private static final java.util.regex.Pattern ORDINAL = java.util.regex.Pattern.compile("(\\d)['’]?(?:inci|ıncı|üncü|uncu|nci|ncı|ncü|ncu|İNCİ|INCI|ÜNCÜ|UNCU|NCİ|NCI|NCÜ|NCU)(?!\\p{L})");

    private static String plain(String s, String lang) {
        if (!lang.startsWith("tr")) return s;
        s = ORDINAL.matcher(s).replaceAll("$1.");
        java.util.regex.Matcher m = HATS.matcher(s);
        StringBuilder out = new StringBuilder();
        int at = 0;
        while (m.find()) {
            out.append(flatHats(s.substring(at, m.start()))).append(m.group());
            at = m.end();
        }
        return out.append(flatHats(s.substring(at))).toString();
    }

    private static final java.util.regex.Pattern HATS = java.util.regex.Pattern.compile("(?<!\\p{L})(?:hâlâ|HÂLÂ|Hâlâ)(?!\\p{L})");

    private static String flatHats(String s) {
        return s.replace('â', 'a').replace('Â', 'A').replace('î', 'i').replace('Î', 'İ').replace('û', 'u').replace('Û', 'U');
    }

    private static final java.util.regex.Pattern WORD = java.util.regex.Pattern.compile("\\p{L}+");

    static String upper(String v, String source, String lang) {
        Locale loc = Locale.forLanguageTag(lang);
        java.util.Set<String> src = new java.util.HashSet<>();
        java.util.regex.Matcher sm = WORD.matcher(source);
        while (sm.find()) if (sm.group().length() >= 3) src.add(sm.group().toLowerCase(Locale.ROOT));
        StringBuilder b = new StringBuilder();
        java.util.regex.Matcher m = WORD.matcher(v);
        int last = 0;
        while (m.find()) {
            String w = m.group();
            String lr = w.toLowerCase(Locale.ROOT);
            String lt = w.toLowerCase(loc);
            String up = src.contains(lr) ? lr.toUpperCase(Locale.ROOT) : src.contains(lt) ? lt.toUpperCase(Locale.ROOT) : w.toUpperCase(loc);
            b.append(v, last, m.start()).append(up);
            last = m.end();
        }
        return b.append(v.substring(last)).toString();
    }

    private static List<Spot> finish(List<Spot> spots, String lang) {
        stutter(spots);
        List<Spot> kept = new ArrayList<>();
        for (Spot s : spots) {
            String v = s.text == null ? "" : plain(s.text.trim(), lang);
            if (shouting(s.source)) v = upper(v, s.source, lang);
            s.text = v;
            if (v.isEmpty()) {
                Trace.log("final filter: empty translation, dropped %s %s", Trace.r(s.box), Trace.q(s.source));
                continue;
            }
            if (same(s.source, v)) {
                s.keep = true;
                Trace.log("final filter: translation same as source, original kept (keep) %s", Trace.q(v));
            }
            kept.add(s);
        }
        Trace.log("final filter: %d -> %d", spots.size(), kept.size());
        return kept;
    }

    private static List<Spot> scan(Tiles t, Bitmap[] soft, String from) throws IOException {
        int w = t.width;
        float up = Math.max(1f, Math.min(2f, 1600f / w));
        int span = Math.min(t.height, Math.round(w * (up > 1.2f ? 1.25f : 2f)));
        int overlap = Math.min(span / 2, Math.round(w * 0.3f));
        List<Rect> boxes = new ArrayList<>();
        List<String> texts = new ArrayList<>();
        List<List<Rect>> pieceBoxes = new ArrayList<>();
        List<List<String>> pieceTexts = new ArrayList<>();
        List<Float> sizes = new ArrayList<>();
        List<Boolean> turned = new ArrayList<>();
        List<Integer> rows = new ArrayList<>();
        List<int[]> fences = new ArrayList<>();
        for (int top = 0; ; top += span - overlap) {
            int bottom = Math.min(t.height, top + span);
            Bitmap crop = BubbleFinder.crop(t, soft, new Rect(0, top, w, bottom));
            Bitmap big = crop;
            if (up > 1.05f) {
                big = Bitmap.createScaledBitmap(crop, Math.round(w * up), Math.round((bottom - top) * up), true);
                if (big != crop) crop.recycle();
            }
            Text r;
            long t0 = System.currentTimeMillis();
            int bw = big.getWidth();
            int bh = big.getHeight();
            try {
                r = Tasks.await(recognizer(from).process(InputImage.fromBitmap(big, 0)), 30, TimeUnit.SECONDS);
            } catch (java.util.concurrent.ExecutionException e) {
                big.recycle();
                Throwable c = e.getCause();
                Trace.log("ML Kit slice y=%d-%d ERROR: %s", top, bottom, Trace.err(c));
                if (c instanceof MlKitException && ((MlKitException) c).getErrorCode() == MlKitException.UNAVAILABLE) {
                    ensureModule(recognizer(from), from);
                    throw new Failure(NOT_READY, "model");
                }
                throw new IOException(c);
            } catch (Exception e) {
                big.recycle();
                Trace.log("ML Kit slice y=%d-%d ERROR: %s", top, bottom, Trace.err(e));
                throw new IOException(e);
            }
            Trace.log("ML Kit (%s) slice y=%d-%d, %dx%d px (x%.2f): %d blocks, %d ms", script(from).isEmpty() ? "latin" : script(from), top, bottom, bw, bh, up, r.getTextBlocks().size(), System.currentTimeMillis() - t0);
            int lo = top == 0 ? 0 : top + overlap / 2;
            int hi = bottom >= t.height ? t.height : bottom - overlap / 2;
            int firstOfSlice = boxes.size();
            List<Piece> found = new ArrayList<>();
            try {
                for (Text.TextBlock b : r.getTextBlocks()) found.addAll(pieces(b, big));
            } finally {
                big.recycle();
            }
            for (Piece pc : found) {
                if (pc.fence >= 0) {
                    int reach = Math.round((pc.fenceBottom - pc.fenceTop) / up);
                    fences.add(new int[]{Math.round(pc.fence / up), Math.round(pc.fenceTop / up) + top - reach, Math.round(pc.fenceBottom / up) + top + reach});
                }
                Rect raw = pc.box;
                Rect box = new Rect(Math.round(raw.left / up), Math.round(raw.top / up) + top, Math.round(raw.right / up), Math.round(raw.bottom / up) + top);
                int cy = box.centerY();
                int edge = Math.max(3, Math.round(4 / up));
                boolean cutTop = top > 0 && box.top <= top + edge;
                boolean cutBottom = bottom < t.height && box.bottom >= bottom - edge;
                if (cutTop && box.bottom <= top + overlap - edge || cutBottom && box.top >= bottom - overlap + edge) continue;
                if ((cutTop || cutBottom) && (cy < lo || cy >= hi)) continue;
                if (!cutTop && !cutBottom && top > 0 && box.top < top + overlap) {
                    boolean twice = false;
                    for (int k = firstOfSlice - 1; k >= 0 && !twice; k--) {
                        Rect o = boxes.get(k);
                        if (o.bottom < top) continue;
                        Rect in = new Rect();
                        if (in.setIntersect(o, box) && in.width() * (long) in.height() > Math.min(o.width() * (long) o.height(), box.width() * (long) box.height()) / 2) twice = true;
                    }
                    if (twice) continue;
                }
                String text = pc.text;
                boolean asian = CJK.matcher(text).find();
                if (letters(text) < (asian ? 1 : 2)) {
                    Trace.log("  OCR part skipped (few letters): %s", Trace.q(text));
                    continue;
                }
                float angle = 0f;
                float size = 0f;
                int lines = 0;
                for (int k = 0; k < pc.lines.size(); k++) {
                    Rect lb = pc.lines.get(k);
                    float a = Math.abs(pc.angles.get(k)) % 180f;
                    if (asian && lb.height() > lb.width() * 1.5f) a = 90f;
                    angle += a;
                    lines++;
                    size += (a > 45f && a < 135f ? lb.width() : lb.height()) / up;
                }
                boolean side = lines > 0 && angle / lines > 45f && angle / lines < 135f;
                boxes.add(box);
                texts.add(text);
                pieceBoxes.add(new ArrayList<>(java.util.Collections.singletonList(new Rect(box))));
                pieceTexts.add(new ArrayList<>(java.util.Collections.singletonList(text)));
                sizes.add(lines > 0 ? size / lines : (side ? box.width() : box.height()));
                turned.add(side);
                rows.add(lines);
            }
            if (bottom >= t.height) break;
        }
        for (int i = boxes.size() - 1; i >= 0; i--) {
            String ti = texts.get(i);
            if (!KANA_ONLY.matcher(ti).matches()) continue;
            Rect r = boxes.get(i);
            boolean ruby = false;
            for (int j = 0; j < boxes.size() && !ruby; j++) {
                if (j == i || !HAN.matcher(texts.get(j)).find() || sizes.get(i) > sizes.get(j) * 0.65f) continue;
                Rect m = boxes.get(j);
                int gap = Math.round(sizes.get(j) * 0.8f);
                if (turned.get(i)) {
                    boolean near = r.left >= m.right - gap && r.left <= m.right + gap || r.right >= m.left - gap && r.right <= m.left + gap || r.left >= m.left && r.right <= m.right;
                    ruby = near && Math.min(r.bottom, m.bottom) - Math.max(r.top, m.top) > r.height() / 2;
                } else {
                    boolean near = r.bottom >= m.top - gap && r.bottom <= m.top + gap || r.top >= m.top && r.bottom <= m.bottom;
                    ruby = near && Math.min(r.right, m.right) - Math.max(r.left, m.left) > r.width() / 2;
                }
            }
            if (!ruby) continue;
            Trace.log("  OCR furigana skipped: %s", Trace.q(ti));
            drop(i, boxes, texts, pieceBoxes, pieceTexts, sizes, turned, rows);
        }
        List<Float> vertical = new ArrayList<>();
        for (int i = 0; i < boxes.size(); i++) if (turned.get(i) && CJK.matcher(texts.get(i)).find()) vertical.add(sizes.get(i));
        java.util.Collections.sort(vertical);
        float body = vertical.size() < 3 ? 0f : vertical.get(vertical.size() / 2);
        for (int i = boxes.size() - 1; i >= 0 && body > 0; i--) {
            if (!turned.get(i) || !rubyLike(texts.get(i), sizes.get(i), body)) continue;
            Trace.log("  OCR furigana skipped (thin column): %s", Trace.q(texts.get(i)));
            drop(i, boxes, texts, pieceBoxes, pieceTexts, sizes, turned, rows);
        }
        boolean rightToLeft = from != null && (from.startsWith("ar") || from.startsWith("he") || from.startsWith("fa") || from.startsWith("ur"));
        java.util.Set<String> apart = new java.util.HashSet<>();
        boolean merged = true;
        while (merged) {
            merged = false;
            outer:
            for (int i = 0; i < boxes.size(); i++) {
                Rect a = boxes.get(i);
                for (int j = i + 1; j < boxes.size(); j++) {
                    if (!turned.get(i).equals(turned.get(j))) continue;
                    float sa = sizes.get(i);
                    float sb = sizes.get(j);
                    float most = Math.max(sa, sb);
                    if (most > Math.min(sa, sb) * 1.8f) continue;
                    int pad = Math.round(most * 0.9f);
                    Rect reach = new Rect(a.left - pad, a.top - pad, a.right + pad, a.bottom + pad);
                    Rect b = boxes.get(j);
                    if (!Rect.intersects(reach, b)) continue;
                    boolean fenced = false;
                    for (int[] f : fences) {
                        boolean across = a.right <= f[0] + 3 && b.left >= f[0] - 3 || b.right <= f[0] + 3 && a.left >= f[0] - 3;
                        if (across && Math.min(a.bottom, f[2]) > Math.max(a.top, f[1]) && Math.min(b.bottom, f[2]) > Math.max(b.top, f[1])) {
                            fenced = true;
                            break;
                        }
                    }
                    if (fenced) {
                        if (apart.add(texts.get(i) + "|" + texts.get(j))) Trace.log("  OCR not joined (split line between): %s | %s", Trace.q(texts.get(i)), Trace.q(texts.get(j)));
                        continue;
                    }
                    if (rows.get(i) >= 2 && rows.get(j) >= 2 && (a.right <= b.left || b.right <= a.left) && Math.min(a.bottom, b.bottom) - Math.max(a.top, b.top) > Math.min(a.height(), b.height()) / 2) continue;
                    boolean row = Math.min(a.bottom, b.bottom) - Math.max(a.top, b.top) > Math.min(a.height(), b.height()) * 0.7f;
                    if (!turned.get(i)) {
                        int tol = Math.round(most * 1.2f);
                        boolean lined = Math.abs(a.centerX() - b.centerX()) <= Math.max(tol, Math.min(a.width(), b.width()) / 4)
                                || Math.abs(a.left - b.left) <= tol || Math.abs(a.right - b.right) <= tol;
                        int gapX = Math.max(a.left, b.left) - Math.min(a.right, b.right);
                        if (!lined && !(row && gapX <= most * 0.8f)) {
                            if (apart.add(texts.get(i) + "|" + texts.get(j))) Trace.log("  OCR not joined (different alignment, separate speech): %s | %s", Trace.q(texts.get(i)), Trace.q(texts.get(j)));
                            continue;
                        }
                    }
                    boolean beside = Math.min(a.right, b.right) - Math.max(a.left, b.left) < Math.min(a.width(), b.width()) / 2;
                    boolean aFirst = turned.get(i) && beside ? a.centerX() >= b.centerX() : !turned.get(i) && row && beside ? rightToLeft == (a.centerX() >= b.centerX()) : a.top <= b.top;
                    String ni = flat(texts.get(i));
                    String nj = flat(texts.get(j));
                    int dup = ni.length() >= 12 && nj.contains(ni) || ni.length() >= 6 && ni.length() < nj.length() && (nj.startsWith(ni) || nj.endsWith(ni)) ? 2
                            : nj.length() >= 12 && ni.contains(nj) || nj.length() >= 6 && nj.length() < ni.length() && (ni.startsWith(nj) || ni.endsWith(nj)) ? 1 : 0;
                    String head = aFirst ? texts.get(i) : texts.get(j);
                    String tail = aFirst ? texts.get(j) : texts.get(i);
                    int ov = dup > 0 ? 0 : overlap(head, tail);
                    if (ov > 0 && ov == head.trim().split("\\s+").length) dup = aFirst ? 2 : 1;
                    String rest = ov >= 2 && dup == 0 ? String.join(" ", java.util.Arrays.asList(tail.trim().split("\\s+")).subList(ov, tail.trim().split("\\s+").length)) : tail;
                    String joined = dup == 1 ? texts.get(i) : dup == 2 ? texts.get(j) : head + " " + rest;
                    Trace.log("  OCR join%s: %s + %s", dup > 0 ? " (line read twice, kept the longer)" : "", Trace.q(texts.get(i)), Trace.q(texts.get(j)));
                    a.union(b);
                    texts.set(i, joined);
                    List<Rect> pb;
                    List<String> pt;
                    if (dup > 0) {
                        pb = new ArrayList<>(dup == 1 ? pieceBoxes.get(i) : pieceBoxes.get(j));
                        pt = new ArrayList<>(dup == 1 ? pieceTexts.get(i) : pieceTexts.get(j));
                    } else {
                        pb = new ArrayList<>(aFirst ? pieceBoxes.get(i) : pieceBoxes.get(j));
                        pb.addAll(aFirst ? pieceBoxes.get(j) : pieceBoxes.get(i));
                        pt = new ArrayList<>(aFirst ? pieceTexts.get(i) : pieceTexts.get(j));
                        pt.addAll(aFirst ? pieceTexts.get(j) : pieceTexts.get(i));
                    }
                    pieceBoxes.set(i, pb);
                    pieceTexts.set(i, pt);
                    pieceBoxes.remove(j);
                    pieceTexts.remove(j);
                    sizes.set(i, (sa + sb) / 2f);
                    boxes.remove(j);
                    texts.remove(j);
                    sizes.remove(j);
                    turned.remove(j);
                    rows.set(i, rows.get(i) + rows.get(j));
                    rows.remove(j);
                    merged = true;
                    break outer;
                }
            }
        }
        List<Spot> out = new ArrayList<>();
        for (int i = 0; i < boxes.size(); i++) {
            Spot sp = new Spot(boxes.get(i), texts.get(i).replaceAll("\\s+", " ").trim());
            if (pieceBoxes.get(i).size() >= 2) {
                sp.parts.addAll(pieceBoxes.get(i));
                sp.partTexts.addAll(pieceTexts.get(i));
            }
            out.add(sp);
        }
        return out;
    }

    private static final class Piece {
        Rect box;
        String text;
        int fence = -1;
        int fenceTop;
        int fenceBottom;
        final List<Rect> lines = new ArrayList<>();
        final List<Float> angles = new ArrayList<>();
    }

    static boolean word(String s) {
        int n = letters(s);
        return n >= 2 || (n == 1 && (s.trim().matches("(?i)[ia][.,!?…]*") || CJK.matcher(s).find()));
    }

    private static List<Piece> pieces(Text.TextBlock b, Bitmap img) {
        List<List<Rect>> rows = new ArrayList<>();
        float turn = 0f;
        for (Text.Line l : b.getLines()) {
            List<Rect> row = new ArrayList<>();
            for (Text.Element e : l.getElements()) if (e.getBoundingBox() != null) for (Trim tr : words(e, img)) if (tr.box != null && word(tr.text)) row.add(tr.box);
            rows.add(row);
            turn += Math.abs(l.getAngle()) % 180f;
        }
        int n = b.getLines().size();
        boolean side = n > 0 && turn / n > 45f && turn / n < 135f;
        int x = side ? -1 : BubbleFinder.column(rows);
        if (x < 0 && !side) {
            x = BubbleFinder.gap(rows, (p, q) -> wall(img, p, q));
            if (x >= 0) Trace.log("  OCR block split at wide gap x=%d: %s", x, Trace.q(b.getText()));
        }
        List<Piece> out = new ArrayList<>();
        if (x < 0) {
            Piece p = new Piece();
            p.box = b.getBoundingBox();
            if (p.box == null) return out;
            p.text = joined(java.util.Collections.singletonList(b), img);
            Rect tight = null;
            boolean cut = false;
            for (Text.Line l : b.getLines()) if (l.getBoundingBox() != null) {
                Rect lb = null;
                for (Text.Element e : l.getElements()) for (Trim tr : words(e, img)) {
                    cut |= tr.cut;
                    if (tr.box == null || tr.text.isEmpty()) continue;
                    if (lb == null) lb = new Rect(tr.box);
                    else lb.union(tr.box);
                }
                if (lb == null) lb = l.getBoundingBox();
                p.lines.add(lb);
                p.angles.add(l.getAngle());
                if (tight == null) tight = new Rect(lb);
                else tight.union(lb);
            }
            if (cut && tight != null) p.box = tight;
            out.add(p);
            return out;
        }
        for (int s = 0; s < 2; s++) {
            Piece p = new Piece();
            p.fence = x;
            Rect bb = b.getBoundingBox();
            if (bb != null) {
                p.fenceTop = bb.top;
                p.fenceBottom = bb.bottom;
            }
            StringBuilder t = new StringBuilder();
            for (Text.Line l : b.getLines()) {
                Rect lb = null;
                StringBuilder w = new StringBuilder();
                List<Text.Element> es = l.getElements();
                for (int ei = 0; ei < es.size(); ei++) {
                    Text.Element e = es.get(ei);
                    if (e.getBoundingBox() == null) continue;
                    List<Trim> ws = words(e, img);
                    for (int k = 0; k < ws.size(); k++) {
                        Trim tr = ws.get(k);
                        Rect eb = tr.box;
                        if (eb == null || tr.text.isEmpty() || (eb.centerX() < x) != (s == 0)) continue;
                        if (lb == null) lb = new Rect(eb);
                        else lb.union(eb);
                        if (w.length() > 0) w.append(' ');
                        w.append(tr.text);
                        if (k == ws.size() - 1) w.append(tilde(l, ei, img));
                    }
                }
                if (lb == null) continue;
                p.lines.add(lb);
                p.angles.add(l.getAngle());
                if (p.box == null) p.box = new Rect(lb);
                else p.box.union(lb);
                if (t.length() > 0) {
                    char last = t.charAt(t.length() - 1);
                    if (last == '-') t.setLength(t.length() - 1);
                    else t.append(' ');
                }
                t.append(w);
            }
            if (p.box == null) continue;
            p.text = t.toString().replaceAll("\\s+", " ").trim();
            out.add(p);
        }
        return out;
    }

    static void order(List<Spot> spots, boolean rtl) {
        List<Spot> byTop = new ArrayList<>(spots);
        Collections.sort(byTop, (x, y) -> Integer.compare(x.box.top, y.box.top));
        List<List<Spot>> rows = new ArrayList<>();
        List<Spot> row = null;
        int rowBottom = 0;
        for (Spot s : byTop) {
            if (row == null || s.box.top >= rowBottom - s.box.height() / 4) {
                row = new ArrayList<>();
                rows.add(row);
                rowBottom = s.box.bottom;
            } else rowBottom = Math.max(rowBottom, s.box.bottom);
            row.add(s);
        }
        spots.clear();
        for (List<Spot> r : rows) {
            Collections.sort(r, (x, y) -> rtl ? Integer.compare(y.box.centerX(), x.box.centerX()) : Integer.compare(x.box.centerX(), y.box.centerX()));
            spots.addAll(r);
        }
    }

    static boolean logo(String text) {
        if (text.matches(".*[.!?…].*")) return false;
        String[] w = text.toUpperCase(Locale.ROOT).trim().split("[^\\p{L}]+");
        int n = w.length;
        if (n < 4) return false;
        for (int p = 2; p <= n / 2; p++) {
            boolean same = true;
            for (int i = p; i < n && same; i++) {
                String x = w[i];
                String y = w[i - p];
                int k = Math.min(x.length(), y.length());
                same = k >= 2 && x.regionMatches(0, y, 0, Math.min(k, 3)) && (k >= 3 || x.equals(y));
            }
            if (!same) continue;
            boolean mixed = false;
            int longest = 0;
            for (int i = 0; i < p; i++) {
                if (!w[i].equals(w[0])) mixed = true;
                longest = Math.max(longest, w[i].length());
            }
            if (mixed && longest >= 4) return true;
        }
        return false;
    }

    static boolean junk(String text, List<String> names) {
        if (CREDIT.matcher(text).find()) return true;
        int letters = 0;
        int visible = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isWhitespace(c) || ".…!?,'’\"-~".indexOf(c) >= 0) continue;
            visible++;
            if (Character.isLetter(c)) letters++;
        }
        boolean asian = CJK.matcher(text).find();
        if (visible == 0 || letters < visible * (asian ? 0.3f : 0.6f)) return true;
        int words = 0;
        int bare = 0;
        for (String w : text.toLowerCase(Locale.ROOT).split("[^\\p{L}]+")) {
            if (w.length() < 2) continue;
            words++;
            if (!w.matches(".*[aeiouyıöüâîû].*")) bare++;
        }
        if (words == 0 && !asian) return true;
        if (words > 0 && bare * 2 > words && !CJK.matcher(text).find()) return true;
        if (logo(text)) return true;
        if (text.trim().matches("\\d+\\s?[-–]\\s?\\p{L}+")) return true;
        String flat = flat(text);
        if (names != null && flat.length() >= 6) {
            for (String n : names) {
                String f = flat(n);
                if (f.length() < 6) continue;
                if (flat.contains(f) || f.contains(flat) && flat.length() >= f.length() * 0.6f) return true;
            }
        }
        return false;
    }

    private static boolean english(String from) {
        return from == null || from.isEmpty() || from.startsWith("en");
    }

    private static String flat(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", "");
    }

    private static final java.util.regex.Pattern SENTENCE = java.util.regex.Pattern.compile("(^|[.!?…]\\s+|(?:^|\\s)[\"“«(]\\s*)(\\p{Ll})");
    private static final java.util.regex.Pattern ACRONYM = java.util.regex.Pattern.compile("(?<![A-Za-z'’-])(?:((?:[A-Z]\\.){2,}[A-Z]?)|[A-Z]{2,4})(?![A-Za-z'’])");
    private static final java.util.regex.Pattern DOTTED_S = java.util.regex.Pattern.compile("(?<![A-Za-z])((?:[A-Z]\\.){2,})S(?![A-Za-z])");
    private static final java.util.regex.Pattern LONE_I = java.util.regex.Pattern.compile("\\bi(?=$|[\\s,.!?…'’])");

    private static final String LOOK_FROM = "ΑΒΕΖΗΙΚΜΝΟΡΤΥΧαιονρτυχАВЕКМНОРСТУХаеорсухіјѕІЈЅ";
    private static final String LOOK_TO = "ABEZHIKMNOPTYXaiovptuxABEKMHOPCTYXaeopcyxijsIJS";
    private static final java.util.regex.Pattern HONORIFIC = java.util.regex.Pattern.compile("(?i)(\\p{L})\\s+-\\s*(san|kun|chan|sama|senpai|sensei|dono|nim|ssi)\\b");

    static String latin(String text) {
        int latin = 0;
        int other = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (!Character.isLetter(c)) continue;
            if (c < 0x250) latin++;
            else if (c >= 0x370 && c < 0x530) other++;
        }
        if (other == 0 || latin <= other) return text;
        StringBuilder b = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            int k = LOOK_FROM.indexOf(c);
            b.append(k >= 0 ? LOOK_TO.charAt(k) : c);
        }
        return b.toString();
    }

    private static final java.util.regex.Pattern SOUND = java.util.regex.Pattern.compile("[\\p{InKatakana}ー・·、。.…!！?？~〜\\s]{2,}");
    private static final java.util.regex.Pattern CJK_GAP = java.util.regex.Pattern.compile("(?<=[\\p{IsHan}\\p{InHiragana}\\p{InKatakana}ー〜])\\s+(?=[\\p{IsHan}\\p{InHiragana}\\p{InKatakana}「『])");
    private static final java.util.regex.Pattern STRAY = java.util.regex.Pattern.compile("(?<=\\p{InHiragana})(?:\\s*[A-Za-z0-9]){1,2}\\s*(?=[\\p{InHiragana}!！?？、。…\\s]|$)");
    private static final java.util.regex.Pattern WAVE = java.util.regex.Pattern.compile("(?<=[よなねわさのにか])く+(?=[!！?？、。…\\s]|$)");

    static boolean repeatedSound(String s) {
        if (!SOUND.matcher(s.trim()).matches()) return false;
        java.util.Set<Character> seen = new java.util.HashSet<>();
        int total = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.UnicodeScript.of(c) != Character.UnicodeScript.KATAKANA || "ッーャュョァィゥェォ".indexOf(c) >= 0) continue;
            seen.add(c);
            total++;
        }
        return total >= 3 && seen.size() <= 3 && total >= seen.size() * 2;
    }

    static String japanese(String s) {
        s = STRAY.matcher(s).replaceAll("");
        s = CJK_GAP.matcher(s).replaceAll("");
        s = s.replace("ちや", "ちゃ").replace("じや", "じゃ").replace("ゃつた", "ゃった").replace("ゃつて", "ゃって");
        s = s.replaceAll("きや(?=[っ!！?？、。…ー]|$)", "きゃ");
        s = s.replaceAll("(?<=[\\p{InHiragana}\\p{InKatakana}\\p{IsHan}])つて", "って");
        s = WAVE.matcher(s).replaceAll("〜");
        s = s.replaceAll("([!！?？])[.,。]+", "$1");
        s = s.replaceAll("\\.{2,}", "…").replaceAll("…+", "…");
        return s.trim();
    }

    private static final java.util.regex.Pattern TWO_DOTS = java.util.regex.Pattern.compile("(?<=[\\p{L}\\p{N}!?,])\\s?(?<![.…])\\.\\.(?![.…])|(?<=\\s)(?<![.…])\\.\\.(?![.…])");

    static String tidy(String text, String from) {
        if (from != null && from.startsWith("ja")) return japanese(text);
        text = TWO_DOTS.matcher(text).replaceAll("...");
        if (from == null || !(from.startsWith("el") || from.startsWith("ru") || from.startsWith("uk") || from.startsWith("bg") || from.startsWith("sr"))) text = latin(text);
        text = HONORIFIC.matcher(text).replaceAll("$1-$2");
        StringBuilder b = new StringBuilder();
        boolean english = from == null || from.isEmpty() || from.startsWith("en");
        int capsUp = 0;
        int capsAll = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (!Character.isLetter(c) || c == 'l') continue;
            capsAll++;
            if (Character.isUpperCase(c)) capsUp++;
        }
        boolean shout = capsAll >= 2 && capsUp >= capsAll * 0.8f;
        for (String w : text.split(" ")) {
            if (b.length() > 0) b.append(' ');
            boolean letter = false;
            boolean digit = false;
            for (int i = 0; i < w.length(); i++) {
                char c = w.charAt(i);
                if (Character.isLetter(c)) letter = true;
                else if (Character.isDigit(c)) digit = true;
            }
            if (letter && digit) {
                w = w.replaceAll("(?<=\\p{L}{2})2\\?", "??");
                if (!english) {
                    w = w.replaceAll("(?<=\\p{L}{2})6(?=[^\\p{L}\\p{N}]*$)", "G");
                    w = w.replace('0', 'O').replace('1', 'I').replace('5', 'S').replace('8', 'B');
                }
            }
            if (letter) w = w.replace('|', 'I');
            if (shout && letter && w.indexOf('l') >= 0) {
                int up = 0;
                boolean other = false;
                for (int i = 0; i < w.length(); i++) {
                    char c = w.charAt(i);
                    if (Character.isUpperCase(c)) up++;
                    else if (Character.isLowerCase(c) && c != 'l') other = true;
                }
                if (shout && up >= 1 && !other) w = w.replace('l', 'I');
            }
            b.append(w);
        }
        String s = b.toString();
        if (english) s = Words.fix(s);
        int letters = 0;
        int upper = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!Character.isLetter(c)) continue;
            letters++;
            if (Character.isUpperCase(c)) upper++;
        }
        if (letters < 2 || upper < letters * 0.7f) return s;
        Locale loc = from == null || from.isEmpty() ? Locale.ENGLISH : Locale.forLanguageTag(from);
        String caps = s;
        s = s.toLowerCase(loc);
        java.util.regex.Matcher m = SENTENCE.matcher(s);
        StringBuffer out = new StringBuffer();
        while (m.find()) m.appendReplacement(out, java.util.regex.Matcher.quoteReplacement(m.group(1) + m.group(2).toUpperCase(loc)));
        m.appendTail(out);
        s = out.toString();
        if (!"tr".equals(from)) s = LONE_I.matcher(s).replaceAll("I");
        if (english) {
            s = Words.names(s);
            if (s.length() == caps.length()) {
                StringBuilder kept = new StringBuilder(s);
                java.util.regex.Matcher am = ACRONYM.matcher(caps);
                while (am.find()) if (am.group(1) != null || Words.acronym(am.group())) kept.replace(am.start(), am.end(), am.group());
                s = kept.toString();
            }
            s = DOTTED_S.matcher(s).replaceAll("$1's");
        }
        return s;
    }

    private static int letters(String s) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) if (Character.isLetter(s.charAt(i))) n++;
        return n;
    }

    private static List<Text.Line> columns(Text.TextBlock block) {
        List<Text.Line> lines = new ArrayList<>(block.getLines());
        int tall = 0;
        int known = 0;
        for (Text.Line l : lines) {
            Rect r = l.getBoundingBox();
            if (r == null) continue;
            known++;
            float a = Math.abs(l.getAngle()) % 180f;
            if ((a > 45f && a < 135f) || (CJK.matcher(l.getText()).find() && r.height() > r.width() * 1.5f)) tall++;
        }
        if (lines.size() < 2 || known != lines.size() || tall * 2 <= known) return lines;
        java.util.Collections.sort(lines, (x, y) -> Integer.compare(y.getBoundingBox().centerX(), x.getBoundingBox().centerX()));
        return lines;
    }

    private static void drop(int i, List<?>... lists) {
        for (List<?> l : lists) l.remove(i);
    }

    private static boolean rubyLike(String t, float size, float body) {
        int kana = 0;
        int all = 0;
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (Character.isWhitespace(c)) continue;
            all++;
            Character.UnicodeScript sc = Character.UnicodeScript.of(c);
            if (sc == Character.UnicodeScript.HIRAGANA || sc == Character.UnicodeScript.KATAKANA) kana++;
        }
        return all >= 2 && kana * 4 >= all * 3 && size < body * 0.55f;
    }

    private static String joined(List<Text.TextBlock> blocks, Bitmap img) {
        StringBuilder b = new StringBuilder();
        for (Text.TextBlock block : blocks) {
            for (Text.Line line : columns(block)) {
                String s = lineText(line, img).trim();
                if (s.isEmpty()) continue;
                if (b.length() > 0) {
                    char last = b.charAt(b.length() - 1);
                    if (last == '-') b.setLength(b.length() - 1);
                    else if (!(cjk(last) && cjk(s.charAt(0)))) b.append(' ');
                }
                b.append(s);
            }
        }
        return b.toString().replaceAll("\\s+", " ").trim();
    }

    static int overlap(String head, String tail) {
        String[] h = head.trim().split("\\s+");
        String[] t = tail.trim().split("\\s+");
        for (int n = Math.min(h.length, t.length - 1); n >= 2; n--) {
            int letters = 0;
            boolean same = true;
            for (int k = 0; k < n && same; k++) {
                String x = flat(h[h.length - n + k]);
                same = !x.isEmpty() && x.equals(flat(t[k]));
                letters += x.length();
            }
            if (same && letters >= 6) return n;
        }
        return 0;
    }

    private static String lineText(Text.Line line, Bitmap img) {
        List<Text.Element> es = line.getElements();
        StringBuilder b = new StringBuilder();
        boolean any = false;
        for (int i = 0; i < es.size(); i++) {
            String t = tilde(line, i, img);
            any |= !t.isEmpty();
            List<Trim> ws = words(es.get(i), img);
            for (int k = 0; k < ws.size(); k++) {
                Trim tr = ws.get(k);
                any |= tr.cut;
                if (tr.text.isEmpty()) continue;
                if (b.length() > 0) b.append(' ');
                b.append(tr.text);
                if (k == ws.size() - 1) b.append(t);
            }
        }
        return any ? b.toString() : line.getText();
    }

    static final class Trim {
        String text;
        Rect box;
        boolean cut;
    }

    static boolean wall(Bitmap img, Rect a, Rect b) {
        if (img == null) return false;
        int x0 = Math.max(0, Math.min(a.right, b.right) + 1);
        int x1 = Math.min(img.getWidth() - 1, Math.max(a.left, b.left) - 1);
        if (x1 - x0 < 1) return false;
        int top = Math.min(a.top, b.top);
        int bot = Math.max(a.bottom, b.bottom);
        int reach = Math.max(2, (bot - top) / 2);
        int y0 = Math.max(0, top - reach);
        int y1 = Math.min(img.getHeight() - 1, bot + reach);
        int span = y1 - y0 + 1;
        if (span < 6) return false;
        for (int x = x0; x <= x1; x++) {
            int dark = 0;
            for (int y = y0; y <= y1; y++) {
                int c = img.getPixel(x, y);
                int l = (((c >> 16) & 255) * 3 + ((c >> 8) & 255) * 6 + (c & 255)) / 10;
                if (l < 100) dark++;
            }
            if (dark >= span * 0.85f) return true;
        }
        return false;
    }

    static Rect inked(Bitmap img, Rect r) {
        if (img == null || r == null) return r;
        int x0 = Math.max(0, r.left);
        int x1 = Math.min(img.getWidth() - 1, r.right - 1);
        int y0 = Math.max(0, r.top);
        int y1 = Math.min(img.getHeight() - 1, r.bottom - 1);
        if (x1 <= x0 || y1 <= y0) return r;
        int need = Math.max(1, (x1 - x0 + 1) / 40);
        int first = -1;
        int last = -1;
        for (int y = y0; y <= y1; y++) {
            int dark = 0;
            for (int x = x0; x <= x1 && dark < need; x++) {
                int c = img.getPixel(x, y);
                int l = (((c >> 16) & 255) * 3 + ((c >> 8) & 255) * 6 + (c & 255)) / 10;
                if (l < 110) dark++;
            }
            if (dark >= need) {
                if (first < 0) first = y;
                last = y;
            }
        }
        if (first < 0 || last - first < (y1 - y0) / 4) return r;
        return new Rect(r.left, first, r.right, last + 1);
    }

    static List<Trim> words(Text.Element e, Bitmap img) {
        Trim one = new Trim();
        one.text = e.getText().trim();
        one.box = e.getBoundingBox();
        List<Trim> single = new ArrayList<>(java.util.Collections.singletonList(one));
        List<Text.Symbol> ss;
        try {
            ss = e.getSymbols();
        } catch (RuntimeException x) {
            return single;
        }
        if (ss == null || ss.size() < 2 || one.box == null || ss.size() != one.text.length()) return single;
        for (Text.Symbol y : ss) if (y.getBoundingBox() == null) return single;
        int h = one.box.height();
        int from = 0;
        int to = ss.size();
        if (ss.size() >= 4) {
            for (int k = 1; k <= 2 && k < ss.size() - 2; k++) {
                int g = ss.get(ss.size() - k).getBoundingBox().left - ss.get(ss.size() - k - 1).getBoundingBox().right;
                if (g >= h) {
                    to = ss.size() - k;
                    break;
                }
            }
            for (int k = 1; k <= 2 && k < to - 2; k++) {
                int g = ss.get(k).getBoundingBox().left - ss.get(k - 1).getBoundingBox().right;
                if (g >= h) {
                    from = k;
                    break;
                }
            }
        }
        boolean cut = from > 0 || to < ss.size();
        if (cut) Trace.log("  OCR stray mark cut: %s -> %s", Trace.q(one.text), Trace.q(one.text.substring(from, to)));
        List<Integer> hs = new ArrayList<>();
        for (int k = from; k < to; k++) if (Character.isLetterOrDigit(one.text.charAt(k))) hs.add(ss.get(k).getBoundingBox().height());
        java.util.Collections.sort(hs);
        int hm = hs.isEmpty() ? h : Math.max(1, hs.get(hs.size() / 2));
        List<Trim> out = new ArrayList<>();
        int start = from;
        for (int k = from + 1; k <= to; k++) {
            boolean end = k == to;
            if (!end) {
                Rect pa = ss.get(k - 1).getBoundingBox();
                Rect pb = ss.get(k).getBoundingBox();
                int g = pb.left - pa.right;
                end = g >= hm * 1.5f || g >= 3 && wall(img, pa, pb);
            }
            if (!end) continue;
            Trim t = new Trim();
            t.text = one.text.substring(start, k);
            for (int q = start; q < k; q++) {
                Rect r = ss.get(q).getBoundingBox();
                if (t.box == null) t.box = new Rect(r);
                else t.box.union(r);
            }
            t.cut = cut || out.size() > 0 || k < to;
            t.box = inked(img, t.box);
            out.add(t);
            start = k;
        }
        if (out.size() > 1) Trace.log("  OCR word split at wide gap: %s", Trace.q(one.text));
        if (out.isEmpty()) return single;
        if (out.size() == 1 && !cut) {
            out.get(0).text = one.text;
        }
        return out;
    }

    static String tilde(Text.Line line, int i, Bitmap img) {
        if (img == null || Math.abs(line.getAngle()) > 10f) return "";
        List<Text.Element> es = line.getElements();
        Text.Element e = es.get(i);
        Rect eb = e.getBoundingBox();
        String t = e.getText().trim();
        if (eb == null || t.isEmpty() || !Character.isLetter(t.charAt(t.length() - 1))) return "";
        int h = eb.height();
        if (h < 10) return "";
        int x0 = Math.max(0, eb.left);
        int x1 = Math.min(img.getWidth() - 1, eb.right + Math.round(h * 1.2f));
        if (i + 1 < es.size() && es.get(i + 1).getBoundingBox() != null) x1 = Math.min(x1, es.get(i + 1).getBoundingBox().left - 1);
        int y0 = Math.max(0, eb.top);
        int y1 = Math.min(img.getHeight() - 1, eb.bottom);
        int w = x1 - x0 + 1;
        int hh = y1 - y0 + 1;
        if (w < 4 || hh < 10) return "";
        int[] px = new int[w * hh];
        img.getPixels(px, 0, w, x0, y0, w, hh);
        int band = Math.round(hh * 0.27f);
        int[] kind = new int[w];
        float[] mid = new float[w];
        int[] thick = new int[w];
        for (int x = 0; x < w; x++) {
            int n = 0;
            long sum = 0;
            boolean edge = false;
            for (int y = 0; y < hh; y++) {
                int c = px[y * w + x];
                int l = ((c >> 16 & 255) * 3 + (c >> 8 & 255) * 6 + (c & 255)) / 10;
                if (l >= 100) continue;
                n++;
                sum += y;
                if (y < band || y >= hh - band) edge = true;
            }
            kind[x] = n == 0 ? 0 : edge ? 2 : 1;
            mid[x] = n == 0 ? 0 : (float) sum / n;
            thick[x] = n;
        }
        int r = w - 1;
        while (r >= 0 && kind[r] == 0) r--;
        if (r < 0 || kind[r] != 1) return "";
        int l = r;
        while (l > 0 && kind[l - 1] == 1) l--;
        int gap = 0;
        int k = l - 1;
        while (k >= 0 && kind[k] == 0) {
            gap++;
            k--;
        }
        if (k < 0 || kind[k] != 2 || gap > h * 0.6f) return "";
        int span = r - l + 1;
        if (span < h * 0.4f || span > h * 1.6f) return "";
        float lo = Float.MAX_VALUE;
        float hi = -Float.MAX_VALUE;
        for (int x = l; x <= r; x++) {
            if (thick[x] > hh * 0.4f) return "";
            lo = Math.min(lo, mid[x]);
            hi = Math.max(hi, mid[x]);
        }
        if (hi - lo < hh * 0.1f) return "";
        Trace.log("  OCR tilde after %s", Trace.q(t));
        return "~";
    }

    private static final java.util.regex.Pattern CJK = java.util.regex.Pattern.compile("[\\p{IsHan}\\p{IsHiragana}\\p{IsKatakana}\\p{IsHangul}]");

    private static boolean cjk(char c) {
        Character.UnicodeScript s = Character.UnicodeScript.of(c);
        return s == Character.UnicodeScript.HAN || s == Character.UnicodeScript.HIRAGANA || s == Character.UnicodeScript.KATAKANA || c == 'ー' || c == '、' || c == '。';
    }

    private static List<String> googleAll(List<String> texts, String lang, List<String> detected) throws IOException {
        List<String> out = new ArrayList<>();
        int i = 0;
        while (i < texts.size()) {
            int start = i;
            int size = 0;
            while (i < texts.size() && (i == start || (size + texts.get(i).length()) * 3 < 1800)) {
                size += texts.get(i).length() + 1;
                i++;
            }
            List<String> part = texts.subList(start, i);
            List<String> d = new ArrayList<>();
            List<String> got = part.size() > 1 ? googleJoined(part, lang, d) : null;
            if (got == null) {
                if (part.size() > 1) Trace.log("  Google batch line count mismatch, sending one by one (%d)", part.size());
                d.clear();
                got = googleEach(part, lang, d);
            } else Trace.log("  Google batch: %d lines", part.size());
            out.addAll(got);
            detected.addAll(d);
        }
        if ("tr".equals(lang)) for (int k = 0; k < out.size() && k < texts.size(); k++) {
            String fix = phrased(texts.get(k), out.get(k));
            if (!fix.equals(out.get(k))) {
                Trace.log("  interjection dictionary: %s => %s", Trace.q(out.get(k)), Trace.q(fix));
                out.set(k, fix);
            }
        }
        return out;
    }

    private static final java.util.regex.Pattern AGABEY = java.util.regex.Pattern.compile(
            "(?<![\\p{L}])(ağabey)(ciğim|cim|imden|imin|imle|imi|ime|im|ler\\p{L}*|den|de|le|e)?(?![\\p{L}])",
            java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.UNICODE_CASE);

    public static String abi(String s) {
        if (s == null || s.isEmpty()) return s;
        java.util.regex.Matcher m = AGABEY.matcher(s);
        if (!m.find()) return s;
        java.util.Locale tr = new java.util.Locale("tr");
        StringBuffer b = new StringBuffer();
        do {
            String word = m.group();
            String end = m.group(2) == null ? "" : m.group(2).toLowerCase(tr);
            String tail = end.equals("e") ? "ye" : end.equals("le") ? "yle" : end.equals("de") ? "de" : end.equals("den") ? "den"
                    : end.startsWith("i") ? end.substring(1) : end;
            String out = "abi" + tail;
            if (word.equals(word.toUpperCase(tr))) out = out.toUpperCase(tr);
            else if (Character.isUpperCase(word.charAt(0))) out = "A" + out.substring(1);
            m.appendReplacement(b, java.util.regex.Matcher.quoteReplacement(out));
        } while (m.find());
        m.appendTail(b);
        return b.toString();
    }

    private static final java.util.regex.Pattern CLAUSE = java.util.regex.Pattern.compile("[.!?…]*[^.!?…]+[.!?…]*");

    private static String phraseKey(String s) {
        return s.toLowerCase(java.util.Locale.ROOT).replace('’', '\'').replaceAll("[^a-z' ]", " ").replaceAll("\\s+", " ").trim();
    }

    private static final java.util.regex.Pattern CALLED = java.util.regex.Pattern.compile("^(.*?\\p{L}.*?)[,\\s]+(\\p{Lu}[\\p{L}'-]+)([.!?…]*)$");

    private static String phraseOf(String src) {
        String fix = PHRASES.get(phraseKey(src));
        if (fix == null) {
            java.util.regex.Matcher m = CALLED.matcher(src.trim());
            if (!m.matches() || Words.known(m.group(2).replaceAll("['-].*$", ""))) return null;
            String head = PHRASES.get(phraseKey(m.group(1)));
            if (head == null) return null;
            return m.group(1).trim().replaceAll("^([^\\p{L}\\p{N}]*).*$", "$1") + head + ", " + m.group(2) + m.group(3);
        }
        String t = src.trim();
        return t.replaceAll("^([^\\p{L}\\p{N}]*).*$", "$1") + fix + t.replaceAll("^.*?([^\\p{L}\\p{N}]*)$", "$1");
    }

    private static List<String> sentences(String s) {
        List<String> out = new ArrayList<>();
        java.util.regex.Matcher m = CLAUSE.matcher(s.replace('\n', ' '));
        while (m.find()) if (!m.group().trim().isEmpty()) out.add(m.group().trim());
        return out;
    }

    static String phrased(String src, String tr) {
        String whole = phraseOf(src);
        if (whole != null) return whole;
        List<String> a = sentences(src);
        List<String> b = sentences(tr);
        if (a.size() < 2 || a.size() != b.size()) return tr;
        StringBuilder o = new StringBuilder();
        boolean hit = false;
        for (int i = 0; i < a.size(); i++) {
            String f = phraseOf(a.get(i));
            if (f != null) hit = true;
            String part = f != null ? f : b.get(i);
            if (o.length() > 0 && part.matches(".*[\\p{L}\\p{N}].*")) o.append(' ');
            o.append(part);
        }
        return hit ? o.toString() : tr;
    }

    private static List<String> googleJoined(List<String> texts, String lang, List<String> detected) throws IOException {
        StringBuilder q = new StringBuilder();
        for (String t : texts) {
            if (q.length() > 0) q.append('\n');
            q.append(t.replace('\n', ' ').trim());
        }
        String body = request(GOOGLE + lang + "&q=" + URLEncoder.encode(q.toString(), "UTF-8"));
        Object item;
        String d = "";
        try {
            JsonArray a = JsonParser.array().from(body);
            item = a.isEmpty() ? null : a.get(0);
            if (item instanceof JsonArray) {
                JsonArray pair = (JsonArray) item;
                if (pair.size() > 1) d = String.valueOf(pair.get(1));
                item = pair.isEmpty() ? null : pair.get(0);
            } else if (a.size() > 1 && a.get(1) instanceof String) {
                d = (String) a.get(1);
            }
        } catch (com.grack.nanojson.JsonParserException e) {
            return null;
        }
        if (!(item instanceof String)) return null;
        String[] lines = ((String) item).split("\n", -1);
        if (lines.length != texts.size()) return null;
        List<String> out = new ArrayList<>();
        for (String line : lines) {
            String v = line.trim();
            out.add(CJK.matcher(v).find() ? "" : v);
            detected.add(d.isEmpty() ? "" : "~" + d);
        }
        return out;
    }

    private static List<String> googleEach(List<String> texts, String lang, List<String> detected) throws IOException {
        StringBuilder q = new StringBuilder();
        for (String t : texts) q.append("&q=").append(URLEncoder.encode(t, "UTF-8"));
        String body = request(GOOGLE + lang + q);
        List<String> out = new ArrayList<>();
        try {
            JsonArray a = JsonParser.array().from(body);
            for (int k = 0; k < texts.size(); k++) {
                Object item = k < a.size() ? a.get(k) : null;
                if (item instanceof String) {
                    out.add((String) item);
                    detected.add("");
                    continue;
                }
                String d = "";
                if (item instanceof JsonArray) {
                    JsonArray pair = (JsonArray) item;
                    if (pair.size() > 1) d = String.valueOf(pair.get(1));
                    item = pair.isEmpty() ? null : pair.get(0);
                }
                out.add(item == null ? "" : String.valueOf(item));
                detected.add(d);
            }
        } catch (com.grack.nanojson.JsonParserException e) {
            throw new IOException(e);
        }
        return out;
    }

    private static String read(BubbleFinder.Region region, String from) throws IOException {
        Text t;
        try {
            t = Tasks.await(recognizer(from).process(InputImage.fromBitmap(region.crop, 0)), 20, TimeUnit.SECONDS);
        } catch (java.util.concurrent.ExecutionException e) {
            Throwable c = e.getCause();
            if (c instanceof MlKitException && ((MlKitException) c).getErrorCode() == MlKitException.UNAVAILABLE) {
                ensureModule(recognizer(from), from);
                throw new Failure(NOT_READY, "model");
            }
            throw new IOException(c);
        } catch (Exception e) {
            throw new IOException(e);
        }
        StringBuilder b = new StringBuilder();
        List<Text.TextBlock> chosen = pick(t.getTextBlocks(), region);
        for (Text.TextBlock block : chosen) {
            Rect bb = block.getBoundingBox();
            if (region.text == null) region.text = new Rect(bb);
            else region.text.union(bb);
        }
        if (region.text != null) Trace.log("text box: %s", Trace.r(region.text));
        for (Text.TextBlock block : chosen) {
            for (Text.Line line : block.getLines()) {
                String s = line.getText().trim();
                if (s.isEmpty()) continue;
                if (b.length() > 0) {
                    char last = b.charAt(b.length() - 1);
                    if (last == '-') b.setLength(b.length() - 1);
                    else if (!(cjk(last) && cjk(s.charAt(0)))) b.append(' ');
                }
                b.append(s);
            }
        }
        return b.toString().replaceAll("\\s+", " ").trim();
    }

    private static List<Text.TextBlock> pick(List<Text.TextBlock> blocks, BubbleFinder.Region region) {
        List<Text.TextBlock> out = new ArrayList<>();
        for (Text.TextBlock b : blocks) if (b.getBoundingBox() != null && !b.getText().trim().isEmpty()) out.add(b);
        if (region.bubble || out.isEmpty()) return sorted(out);
        int w = region.crop.getWidth();
        int pad = Math.round(w * 0.035f);
        Text.TextBlock first = null;
        double near = w * 0.14;
        for (Text.TextBlock b : out) {
            Rect r = b.getBoundingBox();
            double dx = Math.max(0, Math.max(r.left - region.x, region.x - r.right));
            double dy = Math.max(0, Math.max(r.top - region.y, region.y - r.bottom));
            double d = Math.hypot(dx, dy);
            if (d < near) {
                near = d;
                first = b;
            }
        }
        List<Text.TextBlock> chosen = new ArrayList<>();
        if (first == null) return chosen;
        chosen.add(first);
        Rect span = new Rect(first.getBoundingBox());
        boolean grew = true;
        while (grew) {
            grew = false;
            Rect reach = new Rect(span.left - pad, span.top - pad, span.right + pad, span.bottom + pad);
            for (Text.TextBlock b : out) {
                if (chosen.contains(b) || !Rect.intersects(reach, b.getBoundingBox())) continue;
                chosen.add(b);
                span.union(b.getBoundingBox());
                grew = true;
            }
        }
        return sorted(chosen);
    }

    private static List<Text.TextBlock> sorted(List<Text.TextBlock> blocks) {
        Collections.sort(blocks, (a, b) -> Integer.compare(a.getBoundingBox().top, b.getBoundingBox().top));
        return blocks;
    }

    private static boolean shouting(String text) {
        int upper = 0;
        int loose = 0;
        int letters = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (!Character.isLetter(c)) continue;
            letters++;
            if (Character.isUpperCase(c)) upper++;
            else if ("ijyuc".indexOf(c) >= 0) loose++;
        }
        return letters >= 2 && (upper >= letters * 0.8f || upper >= letters * 0.5f && upper + loose >= letters * 0.85f);
    }

    private static String google(String text, String lang) throws IOException {
        Trace.log("Google'a gidiyor: %s", Trace.q(text));
        String body = request(GOOGLE + lang + "&q=" + URLEncoder.encode(text, "UTF-8"));
        try {
            JsonArray a = JsonParser.array().from(body);
            Object first = a.isEmpty() ? null : a.get(0);
            if (first instanceof JsonArray) first = ((JsonArray) first).isEmpty() ? null : ((JsonArray) first).get(0);
            if (first == null) throw new IOException("empty");
            return String.valueOf(first).trim();
        } catch (com.grack.nanojson.JsonParserException e) {
            throw new IOException(e);
        }
    }


    private static String request(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(12000);
        c.setReadTimeout(30000);
        c.setRequestProperty("User-Agent", UA);
        Thread me = Thread.currentThread();
        OPEN.put(me, c);
        try {
            int code = c.getResponseCode();
            String text = read(code >= 400 ? c.getErrorStream() : c.getInputStream());
            if (code >= 400) throw new Failure(code, text);
            return text;
        } finally {
            OPEN.remove(me, c);
            c.disconnect();
        }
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
