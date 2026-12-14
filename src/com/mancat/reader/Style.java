package com.mancat.reader;

import java.util.List;

public final class Style {
    public static final Style MANGA = new Style("manga", 1.6f, 0.25f);
    public static final Style WEBTOON = new Style("webtoon", 1.6f, 0.45f);

    public final String id;
    public final float span;
    public final float overlap;

    private Style(String id, float span, float overlap) {
        this.id = id;
        this.span = span;
        this.overlap = overlap;
    }

    public static Style of(String country, int width, int height) {
        if (width > 0 && height > width * 2.2f) return WEBTOON;
        if ("JP".equals(country)) return MANGA;
        if ("KR".equals(country) || "CN".equals(country) || "TW".equals(country) || "HK".equals(country)) return WEBTOON;
        return MANGA;
    }

    public static Style named(String id) {
        return WEBTOON.id.equals(id) ? WEBTOON : MANGA;
    }

    public boolean webtoon() {
        return this == WEBTOON;
    }

    static String raw(String from) {
        if (from == null) return null;
        if (from.startsWith("ja")) return "Japanese";
        if (from.startsWith("ko")) return "Korean";
        if (from.startsWith("zh")) return "Chinese";
        return null;
    }

    static String name(String lang) {
        return "en".equals(lang) ? "English" : "Turkish";
    }

    public String prompt(String lang, String from, List<String> names, boolean rtl, List<String> story, int images) {
        StringBuilder b = new StringBuilder();
        if (webtoon()) {
            b.append(images > 1
                    ? "The images are consecutive parts of one vertical scrolling webtoon strip (Korean manhwa or Chinese manhua), from top to bottom, and they overlap a little. "
                    : "The image is part of one vertical scrolling webtoon strip (Korean manhwa or Chinese manhua). ");
            b.append("Panels are stacked from top to bottom with empty space between them, and text often floats in that space. ");
            b.append("Find each piece of text a reader needs: speech bubbles, thought bubbles, narration boxes, narration written straight on a dark or plain background, text beside characters, "
                    + "and game style system or status windows, quest and skill messages. ");
            b.append("Also include jagged, spiky, cloud or burst-shaped bubbles and bubbles with rough or hand-drawn outlines; the words inside any bubble are shouted or tense dialogue, never sound effects. ");
        } else {
            b.append(images > 1 ? "The images are consecutive parts of one manga page, from top to bottom. " : "The image is one manga page. ");
            b.append("Find each piece of text a reader needs: speech bubbles, thought bubbles, narration boxes and text written beside characters, including handwritten and sideways text. ");
            b.append("Also include jagged, spiky, cloud or burst-shaped bubbles and bubbles with rough or hand-drawn outlines; the words inside any bubble are shouted or tense dialogue, never sound effects. ");
        }
        String raw = raw(from);
        if (raw != null) {
            b.append("The text is ").append(raw);
            b.append(webtoon() ? ", written horizontally. " : ", written horizontally or vertically; read vertical columns from right to left. ");
            b.append("Skip sound effects drawn as part of the art, scanlation credits or notes, website names, the series title and chapter titles. ");
        } else {
            b.append("Skip only sound-effect lettering drawn into the artwork outside any bubble (like STARE, YOINK, STRETCH), and skip Japanese, Korean or Chinese text, scanlation credits, staff lists, repost warnings, website names, the series title and chapter titles. ");
        }
        b.append("Also skip breathing, panting, sighs, gasps and laughter sounds like \"Haah\", \"Huff\", \"Pant\" or \"Hehe\". ");
        b.append("Also skip any scanlation watermark, even faint, semi-transparent or stretched across the whole artwork, such as \"read at ... to support us\" or a scan group or site name. ");

        b.append("Translate every readable word of dialogue, narration or inner monologue, whether it sits inside a bubble or floats free on the plain or textured background. The only thing you skip is stylized sound-effect lettering that is drawn as part of the art, like SMACK, EEK, POKE, STARE, SLIDE, STRETCH, TREMBLE or YOINK. ");
        b.append("Keep the text of one bubble or box as one item, and never join two separate bubbles. ");
        b.append("Each bubble or box with its own outline is a separate item, even when bubbles touch, overlap or are joined by a small tail or neck, and even when they continue one sentence. ");
        b.append("One bubble is always ONE item, even when its text is written on several lines; never split a single bubble into pieces. Only when TWO clearly separate bubble shapes are joined by a neck or tail, give one item per bubble and split the translation across them in order, so each bubble is filled and together they read as one sentence. ");
        if (webtoon()) {
            b.append("When a bubble is cut by the top or bottom edge of an image, list it only from the image that shows all of it. ");
        }
        b.append("When a bubble holds only a stutter or the cut-off start of the next bubble's first word, like \"S...\" before \"SUCH A BIG HOUSE\", translate it as the start of that next translation, like \"N...\" before \"NE KADAR BÜYÜK EV\". ");
        b.append("Keep stutters inside a bubble the same way, like \"I-I KNOW\" as \"B-BİLİYORUM\". ");
        if (webtoon()) {
            b.append(rtl ? "List the items in reading order: from top to bottom, and right to left when side by side. "
                    : "List the items in reading order: from top to bottom, and left to right when side by side. ");
        } else {
            b.append(rtl ? "List the items in reading order: panels from right to left, rows from top to bottom, and inside a panel from right to left. "
                    : "List the items in reading order: from top to bottom, and left to right when side by side. ");
        }
        b.append("For each item give \"image\": the image number, \"box\": [ymin, xmin, ymax, xmax] in that image scaled 0 to 1000, covering all of the item's text, ");
        b.append("If the text sits on a tilted or angled surface shown in perspective (a phone or computer screen, a sign, a slanted sheet of paper or book), also give \"quad\": its four corners [[y,x],[y,x],[y,x],[y,x]] in order top-left, top-right, bottom-right, bottom-left, scaled 0 to 1000, so the translation can follow the same angle; omit quad for normal upright text. ");
        if (webtoon()) b.append("\"font\": the lettering of the original text, one of \"serif\" (letters have small feet and hairline ends like a book or movie title font, even when narrow), "
                + "\"condensed\" (tall narrow heavy letters with plain ends and no feet, like a poster headline), \"comic\" (hand lettered comic capitals), "
                + "\"rounded\" (rounded sans with lowercase letters) or \"hand\" (thin handwriting), ");
        b.append(webtoon() ? "\"text\": the original text exactly as written, with its own capitals, and \"tr\": a natural, casual " : "\"text\": the original text, and \"tr\": a natural, casual ").append(name(lang));
        b.append(" translation with correct spelling that keeps the tone and follows the conversation. Keep names as they are");
        if (names != null && !names.isEmpty()) {
            b.append(" (the series is called");
            for (int i = 0; i < Math.min(3, names.size()); i++) b.append(i == 0 ? " " : " / ").append(names.get(i));
            b.append(")");
        }
        b.append(". Translate every other word into ").append(name(lang)).append("; never leave a common English word such as \"faction\", \"sect\" or \"elder\" untranslated inside the translation. ");
        b.append(webtoon() ? terms() : honorifics());
        b.append(webtoon() ? talk(lang) + "Write \"tr\" in normal sentence case even when the original is in capitals; the app sets the capitals itself. " : register(lang));
        if (!story.isEmpty()) {
            b.append("The lines right before this part, for context only, do not list them: ");
            for (String s : story) b.append("\n").append(s);
            b.append("\n");
        }
        b.append("Reply with only a JSON array of these objects.");
        return b.toString();
    }

    private String honorifics() {
        return "Keep Japanese honorifics such as -san, -kun, -chan, -sama, senpai and sensei as they are written. ";
    }

    private String terms() {
        return "Keep Korean address words such as hyung, oppa, noona, unnie, sunbae, -nim and -ssi as they are written. "
                + "Keep the same translation for skill, rank, realm, sect, clan, guild and title names every time they appear, and keep square brackets around system messages. ";
    }

    static String register(String lang) {
        if (!"tr".equals(lang)) return "";
        return talk(lang) + "In capital letters keep Turkish dotted İ wherever the word has i: HADİ, GİDELİM, BENİ, never HADI or GIDELIM. ";
    }

    static String talk(String lang) {
        if (!"tr".equals(lang)) return "";
        return "Characters talking to one person use \"sen\" forms: HOLD ON! is DUR!, WAIT is BEKLE, COME HERE is BURAYA GEL. "
                + "Use \"siz\" or plural forms (DURUN!, BEKLEYİN) only when several people are addressed, or when the speaker is clearly being formal with a superior, a customer or a stranger. "
                + "Stock phrases get the Turkish phrase a person would really say, never a word for word version: "
                + "I SEE... is DEMEK ÖYLE... or ANLADIM..., COME ON! is HADİ!, NO WAY! is OLAMAZ! or YOK ARTIK!, SERIOUSLY? is CİDDİ MİSİN?, "
                + "GOT IT is TAMAMDIR, LEAVE IT TO ME is BANA BIRAK, IT CAN'T BE HELPED is YAPACAK BİR ŞEY YOK, GOOD GRIEF is PES DOĞRUSU, "
                + "DAMN IT! is KAHRETSİN!, SHUT UP! is KES SESİNİ!, THAT'S RIGHT is AYNEN or ÖYLE, THANK GOODNESS is OH BE or NEYSE Kİ, "
                + "I'M HOME is BEN GELDİM, WELCOME BACK is HOŞ GELDİN, THANKS FOR THE FOOD is ELİNE SAĞLIK, EXCUSE ME is AFEDERSİN or PARDON, "
                + "WHAT? is NE?, HUH? is HA?, OH... is HA... or AH..., HEY! is HEY! or BAKSANA!. "
                + "Noble titles: COUNT is KONT, COUNTY is KONTLUK, MARQUIS is MARKİ, DUKE is DÜK, BARON is BARON, HIS MAJESTY is MAJESTELERİ, YOUR HIGHNESS is EKSELANSLARI, LORD before a name stays LORD. "
                + "BROTHER, BIG BROTHER, BRO or ONII-SAN said to an older brother or an older boy is ABİ (ABİM, ABİCİM, ABİSİ), never AĞABEY. "
                + "GRANDPA or GRANDFATHER is DEDE, GRANDMA or GRANDMOTHER is NİNE, never BÜYÜKBABA or BÜYÜKANNE. OLD MAN said to or about an old man is İHTİYAR, never YAŞLI ADAM. YOUNG MASTER is GENÇ EFENDİ. "
                + "Never write Japanese honorifics like -SAMA unless the original text has them. Use one spelling for a title on the whole page. ";
    }
}
