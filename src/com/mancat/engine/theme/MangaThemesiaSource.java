package com.mancat.engine.theme;

import com.mancat.engine.html.Element;
import com.mancat.engine.net.Http;
import com.mancat.engine.net.Json;
import com.mancat.engine.source.Chapter;
import com.mancat.engine.source.Manga;
import com.mancat.engine.source.SourceInfo;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MangaThemesiaSource extends BaseSource {
    private static final Pattern SCRIPT_IMAGES =
        Pattern.compile("\"images\"\\s*:\\s*(\\[.*?\\])", Pattern.DOTALL);

    private static final Locale TR = new Locale("tr", "TR");

    public MangaThemesiaSource(SourceInfo info) {
        super(info);
    }

    protected String dir() {
        return info.cfg("mangaUrlDirectory", "/manga");
    }

    @Override
    public MangaPage popular(int page) throws IOException {
        return listing(listUrl(page, "", "popular"));
    }

    @Override
    public MangaPage latest(int page) throws IOException {
        return listing(listUrl(page, "", "update"));
    }

    @Override
    public MangaPage search(String query, int page) throws IOException {
        return listing(listUrl(page, query, ""));
    }

    @Override
    public MangaPage updates() throws IOException {
        Element doc = fetchDoc(info.baseUrl + "/");
        List<Manga> out = new ArrayList<Manga>();
        Set<String> seen = new LinkedHashSet<String>();
        for (Element el : doc.select("div.listupd div.bsx")) {
            Element newest = el.selectFirst("ul.chfiv li a, ul li a");
            Element a = el.selectFirst("div.tt a[href], a[href]");
            if (a == null || newest == null) continue;
            Manga m = newManga();
            m.url = a.absUrl("href");
            m.title = a.attr("title").trim();
            if (m.title.isEmpty()) m.title = a.text();
            if (m.url.isEmpty() || m.title.isEmpty() || !seen.add(m.url)) continue;
            m.thumbnailUrl = imageFrom(el.selectFirst("img"));

            m.latestChapter = textOf(newest.selectFirst("span.fivchap, span.eggchap"));
            m.updatedAt = Dates.parse(textOf(newest.selectFirst("span.fivtime, span.eggtime")),
                info.cfg("dateFormat", ""), info.cfg("dateLocale", ""));
            out.add(m);
        }
        return out.isEmpty() ? latest(1) : new MangaPage(out, false);
    }

    private String listUrl(int page, String title, String order) {
        StringBuilder sb = new StringBuilder(info.baseUrl).append(dir()).append('/');
        sb.append("?title=").append(Http.urlEncode(title));
        sb.append("&page=").append(page);
        if (!order.isEmpty()) sb.append("&order=").append(order);
        return sb.toString();
    }

    private MangaPage listing(String url) throws IOException {
        Element doc = fetchDoc(url);
        List<Manga> out = new ArrayList<Manga>();
        Set<String> seen = new LinkedHashSet<String>();
        String selector = info.cfg("searchMangaSelector",
            ".utao .uta .imgu, .listupd .bs .bsx, .listo .bs .bsx");
        for (Element el : doc.select(selector)) {
            Element a = el.selectFirst("a[href]");
            if (a == null) continue;
            Manga m = newManga();
            m.url = a.absUrl("href");
            m.title = a.attr("title").trim();
            if (m.title.isEmpty()) {
                Element t = el.selectFirst(".tt, .bigor .tt, h2, h4");
                m.title = t != null ? t.text() : a.text();
            }
            if (m.url.isEmpty() || m.title.isEmpty() || !seen.add(m.url)) continue;
            m.thumbnailUrl = imageFrom(el.selectFirst("img"));
            out.add(m);
        }
        boolean hasNext = doc.selectFirst(
            info.cfg("nextPageSelector", "div.pagination .next, div.hpage .r")) != null;
        return new MangaPage(out, hasNext);
    }

    @Override
    public Manga details(Manga manga) throws IOException {
        Element doc = fetchDoc(manga.url);
        Element box = doc.selectFirst(info.cfg("seriesDetailsSelector",
            "div.bigcontent, div.animefull, div.main-info, div.postbody"));
        if (box == null) box = doc;

        Manga m = newManga();
        m.url = manga.url;
        m.title = textOf(box.selectFirst(info.cfg("seriesTitleSelector",
            "h1.entry-title, .ts-breadcrumb li:last-child span")));
        m.author = placeholder(ownTextOf(box.selectFirst(labelSelector(
            info.cfg("authorLabels", "Yazar|Author|Mangaka|Pengarang|autor")))));
        m.artist = placeholder(ownTextOf(box.selectFirst(labelSelector(
            info.cfg("artistLabels", "Çizer|İllüstratör|Sanatçı|Artist|Artista")))));

        StringBuilder desc = new StringBuilder();
        for (Element d : box.select(info.cfg("seriesDescriptionSelector",
            ".desc, .entry-content[itemprop=description]"))) {
            String t = d.wholeText().trim();
            if (t.isEmpty()) continue;
            if (desc.length() > 0) desc.append('\n');
            desc.append(t);
        }
        m.description = desc.toString().trim();

        Element alt = box.selectFirst(info.cfg("seriesAltNameSelector",
            ".alternative, .wd-full:contains(Alternatif) span, .alter, .seriestualt, "
          + ".infotable tr:contains(Alternatif) td:last-child"));
        if (alt != null && !alt.ownText().trim().isEmpty()) {
            String a = alt.ownText().trim();
            m.altTitle = a;
        }

        Set<String> genres = new LinkedHashSet<String>();
        for (Element g : box.select(info.cfg("seriesGenreSelector",
            "div.gnr a, .mgen a, .seriestugenre a"))) {
            String t = titleCase(g.text().trim());
            if (!t.isEmpty()) genres.add(t);
        }
        Element type = box.selectFirst(info.cfg("seriesTypeSelector",
            labelSelector("Tür|Türü|Type|tipe") + ", a[href*=type=]"));
        if (type != null) {
            String t = titleCase(type.ownText().trim());
            if (!t.isEmpty()) genres.add(t);
        }
        m.genres.addAll(genres);

        Element status = box.selectFirst(info.cfg("seriesStatusSelector",
            labelSelector("Durum|Statü|Statüsü|Status|Estado")));
        if (status != null) m.status = Manga.Status.fromTurkish(status.text());

        m.thumbnailUrl = imageFrom(box.selectFirst(info.cfg("seriesThumbnailSelector",
            ".infomanga > div[itemprop=image] img, .thumb img")));
        return m;
    }

    @Override
    public List<Manga> related(Manga manga) throws IOException {
        Element doc = fetchDoc(manga.url);
        Element genre = doc.selectFirst(info.cfg("seriesGenreSelector",
            "div.gnr a, .mgen a, .seriestugenre a"));
        String url = genre == null ? "" : genre.absUrl("href");
        if (url.isEmpty()) return new ArrayList<Manga>();
        return excluding(listing(url).items, manga.url, 12);
    }

    private static String labelSelector(String labels) {
        StringBuilder sb = new StringBuilder();
        for (String label : labels.split("\\|")) {
            if (sb.length() > 0) sb.append(", ");
            sb.append(".infotable tr:contains(").append(label).append(") td:last-child, ")
              .append(".tsinfo .imptdt:contains(").append(label).append(") i, ")
              .append(".fmed b:contains(").append(label).append(")+span, ")
              .append("span:contains(").append(label).append(')');
        }
        return sb.toString();
    }

    private static String placeholder(String s) {
        if (s == null) return "";
        String t = s.trim();
        if (t.equals("-") || t.equalsIgnoreCase("n/a") || t.equalsIgnoreCase("unknown")) return "";
        return t;
    }

    private static String titleCase(String s) {
        if (s.isEmpty()) return s;
        String lower = s.toLowerCase(TR);
        return lower.substring(0, 1).toUpperCase(TR) + lower.substring(1);
    }

    @Override
    public List<Chapter> chapters(Manga manga) throws IOException {
        Element doc = fetchDoc(manga.url);
        String datePattern = info.cfg("dateFormat", "");
        String dateLocale = info.cfg("dateLocale", "");

        List<Chapter> out = new ArrayList<Chapter>();
        Set<String> seen = new LinkedHashSet<String>();
        for (Element el : doc.select(info.cfg("chapterListSelector",
            "div.bxcl li, div.cl li, #chapterlist li, ul li:has(div.chbox):has(div.eph-num)"))) {
            Element a = el.selectFirst("a[href]");
            if (a == null) continue;
            String href = a.absUrl("href");
            if (href.isEmpty() || !seen.add(href)) continue;

            Chapter c = new Chapter();
            c.url = href;
            Element nameEl = el.selectFirst(".lch a, .chapternum");
            c.name = nameEl != null && !nameEl.text().isEmpty() ? nameEl.text() : a.text();
            Element dateEl = el.selectFirst(".chapterdate");
            c.dateUploaded = dateEl == null ? 0 : Dates.parse(dateEl.text(), datePattern, dateLocale);
            c.number = Chapter.parseNumber(c.name, href);
            out.add(c);
        }

        if (!out.isEmpty() && out.get(0).dateUploaded == 0) {
            Element t = doc.selectFirst(".listinfo time[itemprop=dateModified], "
                + ".fmed:contains(Güncelleme) time, span:contains(Güncelleme) time, span:contains(update) time");
            if (t != null) out.get(0).dateUploaded = Dates.parse(t.attr("datetime"), "yyyy-MM-dd", "");
        }
        return out;
    }

    @Override
    public List<String> pages(Manga manga, Chapter chapter) throws IOException {
        String html = fetchString(chapter.url);
        Element doc = parse(html, chapter.url);

        List<String> out = new ArrayList<String>();
        for (Element img : doc.select(info.cfg("pageSelector", "div#readerarea img"))) {
            String url = imageFrom(img);
            if (!url.isEmpty()) out.add(url);
        }
        if (!out.isEmpty()) return out;

        Matcher m = SCRIPT_IMAGES.matcher(html);
        if (m.find()) {
            Json array = Json.parse(m.group(1).replace("\\/", "/"));
            for (Json item : array.array()) {
                String u = item.str().trim();
                if (!u.isEmpty()) out.add(u);
            }
        }
        return out;
    }
}
