package com.pharmacy.billtext;

import com.pharmacy.billtext.BillOcr.Word;
import com.pharmacy.billtext.BillPage.Line;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/** The item table of a bill: its headings as printed, one row per medicine, and for each row whether its sums agree. */
record BillTable(List<String> headings, List<Kind> kinds, List<Row> rows, int top, int bottom) {

    /**
     * {@code correct}: the printed amounts agree with quantity x rate; null when the bill has too few figures to test it.
     * {@code doubtful}: the columns whose value was not read the same way each time.
     */
    record Row(List<String> cells, Boolean correct, List<Integer> doubtful) {}

    enum Kind {
        OLD_MRP("OLD ?MRP", "Old MRP"), FREE("F ?QTY|FREE|SCHEME QTY", "Free"), QTY("QTY|QUANTITY|BILLED", "Qty"),
        PACK("PACK(ING)?", "Pack"), BATCH("BATCH|B ?NO|LOT", "Batch"), EXP("EXP(IRY)?", "Exp"), MRP("MRP", "MRP"),
        HSN("HSN|HSNCODE|SAC", "HSN"), TAXABLE("TAXABLE", "Taxable"), GST_AMOUNT("[GC6S] ?A ?MT|GST ?AMT|GST AMOUNT|TAX AMT", "GST Amt"),
        RATE("S ?RATE|RATE|PRICE|PTR|PTS", "Rate"), SCM("SCM|SCH", "Scm"), DISC2("DIS 2|D2", "Dis% 2"), DISC("DIS|DISC|DIS 1|DISCOUNT|CD", "Dis%"),
        GST("GST|SGST|CGST|IGST|TAX", "GST%"), TOTAL("TOTAL|TOTAL AMT|VALUE|AMOUNT|AMT|NET", "Amount"), RACK("RACK|LOC", "Rack"),
        MFR("MFR|MFD|MFG|MED|COMPANY|CO", "MFR"), ITEM("DESCRIPTION|ITEM|PRODUCT|PARTICULARS|NAME", "Item"), OTHER("$^", "");

        final Pattern name;
        final String label;

        Kind(String name, String label) {
            this.name = Pattern.compile("\\b(" + name + ")\\b");
            this.label = label;
        }

        boolean figure() {
            return switch (this) {
                case OLD_MRP, FREE, QTY, EXP, MRP, HSN, TAXABLE, GST_AMOUNT, RATE, SCM, DISC, DISC2, GST, TOTAL -> true;
                default -> false;
            };
        }

        boolean money() {
            return switch (this) {
                case OLD_MRP, MRP, TAXABLE, GST_AMOUNT, RATE, SCM, DISC, DISC2, TOTAL -> true;
                default -> false;
            };
        }

        static Kind of(String heading) {
            String plain = heading.toUpperCase().replaceAll("[^A-Z0-9]+", " ").trim();
            if (ITEM.name.matcher(plain).find()) return ITEM;
            for (Kind kind : values()) if (kind.name.matcher(plain).find()) return kind;
            for (String word : plain.split(" "))
                for (String[] known : new String[][]{{"QTY", "QTY"}, {"OTY", "QTY"}, {"ARY", "QTY"}, {"MFR", "MFR"}, {"FREE", "FREE"}, {"FQTY", "FREE"}, {"PACK", "PACK"}, {"BATCH", "BATCH"}, {"DESCRIPTION", "ITEM"},
                        {"VALUE", "TOTAL"}, {"TOTAL", "TOTAL"}, {"RATE", "RATE"}, {"PRICE", "RATE"}, {"HSN", "HSN"}, {"HSNCODE", "HSN"}, {"MRP", "MRP"}, {"EXP", "EXP"},
                        {"DISC", "DISC"}, {"RACK", "RACK"}, {"TAXABLE", "TAXABLE"}, {"GST", "GST"}})
                    if (word.length() >= 3 && apart(word, known[0]) <= (known[0].length() > 5 ? 2 : 1)) return valueOf(known[1]);
            return plain.matches("(.* )?.?DIS.*") ? DISC : OTHER;
        }
    }

    /** How many letters differ between two words. */
    static int apart(String a, String b) {
        int[] row = IntStream.rangeClosed(0, b.length()).toArray();
        for (int i = 1; i <= a.length(); i++) {
            int corner = row[0];
            row[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int next = Math.min(Math.min(row[j], row[j - 1]) + 1, corner + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
                corner = row[j];
                row[j] = next;
            }
        }
        return row[b.length()];
    }

    private static final Pattern FIGURE = Pattern.compile("\\d+[.,]\\d{1,2}|\\d{8}|\\d{1,2}/\\d{2}");
    private static final Pattern AFTER = Pattern.compile("SUB ?TOTAL|\\bCLASS\\b|GOODS VALUE|\\bCGST\\b.*\\bSGST\\b|\\bSGST\\b +CGST|TOTAL ITEM|GRAND|MRP PRINTED");

    /** Finds and reads the item table on a flat page; null when the page has none. {@code words} is a first reading of the page. */
    static BillTable read(BillOcr ocr, BillPage page, List<Word> words, boolean exact) {
        List<List<Word>> print = lines(words);
        List<Word> heading = null;
        int most = 3;
        for (List<Word> line : print) {
            int known = (int) line.stream().map(w -> Kind.of(w.text())).filter(k -> k != Kind.OTHER).distinct().count();
            if (known > most && heading == null) heading = line;
        }
        if (heading == null) return null;
        heading = apart(heading);
        List<Word> names = heading.stream().filter(w -> Kind.of(w.text()) != Kind.OTHER).toList();
        int top = (int) median(names.stream().map(w -> (double) w.y0()).toList()) - 14, tall = (int) median(names.stream().map(w -> (double) w.y1() - w.y0()).toList());
        int left = heading.stream().filter(w -> Kind.of(w.text()) != Kind.OTHER).mapToInt(Word::x0).min().orElse(0), right = names.stream().mapToInt(Word::x1).max().orElse(page.w);
        int bottom = top, first = Integer.MAX_VALUE;
        for (List<Word> line : print) {
            double y = median(line.stream().map(Word::middle).toList());
            if (y < top + tall + 14) continue;
            String text = text(line);
            if (AFTER.matcher(text.toUpperCase()).find() || bottom > top && y - bottom > 9 * tall) break;
            if (FIGURE.matcher(text).results().count() >= 3) {
                bottom = (int) Math.max(bottom, median(line.stream().map(w -> (double) w.y1()).toList()) + 10);
                first = Math.min(first, (int) y);
            }
        }
        if (bottom == top) return null;
        bottom = Math.min(page.h - 1, bottom);
        List<Line> lines = separators(page, names, top, bottom, left, right);
        if (lines.size() < 5) return null;
        return cells(ocr, page, lines, top, bottom, first, tall * 7 / 2 + 14, exact ? words : null);
    }

    /** Tesseract joins headings across a thin line ("MRP|HsnCode"); here they become two words again. */
    private static List<Word> apart(List<Word> line) {
        List<Word> out = new ArrayList<>();
        for (Word w : line) {
            String t = w.text();
            double each = (w.x1() - w.x0()) / (double) Math.max(1, t.length());
            for (int from = 0; from < t.length(); ) {
                int to = from;
                while (to < t.length() && "|[]{}()\\/!".indexOf(t.charAt(to)) < 0) to++;
                if (to > from) out.add(new Word(t.substring(from, to), (int) (w.x0() + from * each), w.y0(), (int) (w.x0() + to * each), w.y1(), w.sure(), w.line()));
                from = to + 1;
            }
        }
        return out;
    }

    /** The lines between the columns, completed where two headings have no ruled line between them. */
    private static List<Line> separators(BillPage page, List<Word> names, int top, int bottom, int left, int right) {
        List<Line> all = page.columnLines(top, bottom);
        BillPage.Lean lean = BillPage.Lean.of(all);
        List<Line> found = new ArrayList<>(BillPage.following(all.stream().filter(l -> l.strength() > 0.6
                && names.stream().noneMatch(n -> l.strength() < 0.9 && l.top() > n.x0() + 12 && l.top() < n.x1() - 12)).toList(), lean));
        // outside the headings that were read, only clear lines still belong to the table
        found.removeIf(l -> (l.top() < left - 130 || l.top() > right + 130) && l.strength() < 0.8);
        if (found.isEmpty() || found.get(0).top() > left) found.add(0, edge(left - 40, lean));
        if (found.get(found.size() - 1).top() < right) found.add(edge(right + 40, lean));
        for (int i = 0; i + 1 < names.size(); i++) between(page, all, found, names.get(i), names.get(i + 1), top, bottom, lean);
        found.sort(Comparator.comparingDouble(Line::top));
        found.replaceAll(l -> l.top() == left - 40 || l.top() == right + 40 ? l : page.traced(l, top, bottom));
        return found;
    }

    /** Adds the missing line between two different headings: a faint ruled one, or else the widest gap. */
    private static boolean between(BillPage page, List<Line> all, List<Line> found, Word a, Word b, int top, int bottom, BillPage.Lean lean) {
        Kind ka = Kind.of(a.text()), kb = Kind.of(b.text());
        if (ka == kb || ka == Kind.OTHER || kb == Kind.OTHER || ka == Kind.ITEM && (kb == Kind.MRP || kb == Kind.OLD_MRP) || b.x0() - a.x1() < 8) return false;
        if (found.stream().anyMatch(l -> l.top() > a.x1() - 14 && l.top() < b.x0() + 14)) return false;
        List<Line> faint = BillPage.following(all.stream().filter(l -> l.top() > a.x1() - 6 && l.top() < b.x0() + 6).toList(), lean);
        Line line = faint.stream().max(Comparator.comparingDouble(Line::strength)).orElseGet(() -> page.gap(top, bottom, a.x1(), b.x0(), lean));
        if (line == null) return false;
        found.add(line);
        return true;
    }

    private static Line edge(int x, BillPage.Lean lean) {
        return new Line(x, x + lean.at(x), 0);
    }

    private static List<Kind> kindsOf(Map<Integer, List<Word>> heads, int n) {
        return IntStream.range(0, n).mapToObj(c -> Kind.of(text(heads.getOrDefault(c, List.of())))).toList();
    }

    /** Two amounts side by side in nearly every row of one column: they are two columns, whatever the headings say. */
    private static boolean twoValues(List<Placed> plain, int from, List<Kind> kinds, List<Line> lines, int top, int bottom) {
        List<Placed> body = plain.stream().filter(p -> p.y() >= from).toList();
        List<Double> centres = centres(body);
        if (centres.size() < 2) return false;
        for (int c = 0; c < kinds.size(); c++) {
            if (kinds.get(c) == Kind.ITEM || kinds.get(c) == Kind.GST || kinds.get(c) == Kind.PACK) continue;
            List<double[]> middles = new ArrayList<>();
            for (double y : centres) {
                int column = c;
                List<Word> cell = body.stream().filter(p -> p.column() == column && Math.abs(p.y() - y) < 16 && p.word().text().matches("\\W*\\d*[.,]\\d{1,2}\\W*|\\d{8}"))
                        .map(Placed::word).sorted(Comparator.comparingInt(Word::x0)).toList();
                if (cell.size() == 2 && cell.get(1).x0() - cell.get(0).x1() > 12) middles.add(new double[]{y, (cell.get(0).x1() + cell.get(1).x0()) / 2.0});
            }
            if (middles.size() < 2 || middles.size() < centres.size() * 0.5) continue;
            double my = middles.stream().mapToDouble(m -> m[0]).average().orElse(0), mx = middles.stream().mapToDouble(m -> m[1]).average().orElse(0);
            double lean = middles.stream().mapToDouble(m -> (m[0] - my) * (m[1] - mx)).sum() / middles.stream().mapToDouble(m -> (m[0] - my) * (m[0] - my)).sum();
            lines.add(new Line(mx - my * lean, mx + (bottom - top - my) * lean, 0));
            return true;
        }
        return false;
    }

    /** "G." and "Amt" are one heading. */
    private static List<Word> joined(List<Word> words) {
        List<Word> out = new ArrayList<>();
        for (Word w : words.stream().sorted(Comparator.comparingInt(Word::x0)).toList()) {
            Word last = out.isEmpty() ? null : out.get(out.size() - 1);
            if (last != null && last.text().matches("[GC6S]\\.?") && w.text().matches("(?i)a.?[mn].*")) out.set(out.size() - 1, new Word("G.Amt", last.x0(), last.y0(), w.x1(), w.y1(), w.sure(), w.line()));
            else out.add(w);
        }
        return out;
    }

    /** Where a word belongs: the reading it comes from, its column and its height in the table. */
    private record Placed(int reading, int column, double y, Word word) {}

    private static BillTable cells(BillOcr ocr, BillPage page, List<Line> lines, int top, int bottom, int first, int headHigh, List<Word> exact) {
        BillPage.Lean lean = BillPage.Lean.of(lines);
        List<Placed> plain = List.of();
        Map<Integer, List<Word>> heads = Map.of();
        for (int turn = 0; turn < 5; turn++) {
            plain = placed(ocr, page, lines, top, bottom, exact, 0, IntStream.range(0, lines.size() - 1).boxed().toList(), 1, true, null);
            Map<Integer, List<Word>> now = new TreeMap<>();
            for (Placed p : plain) if (p.y() < Math.min(first - top - 18, headHigh)) now.computeIfAbsent(p.column(), k -> new ArrayList<>()).add(p.word());
            now.replaceAll((c, l) -> joined(l));
            heads = now;
            // two different headings in one column: the line between them was not seen
            boolean more = false;
            for (List<Word> words : now.values()) {
                List<Word> known = words.stream().filter(w -> Kind.of(w.text()) != Kind.OTHER).toList();
                for (int i = 0; i + 1 < known.size(); i++) {
                    if ("OLD".equalsIgnoreCase(known.get(i).text())) continue;
                    if (known.get(i + 1).x0() - known.get(i).x1() > 7) more |= between(page, List.of(), lines, known.get(i), known.get(i + 1), top, bottom, lean);
                }
            }
            // one heading in two columns ("G." and "Amt"): the line between them is not a line
            for (int c = 0; c + 2 < lines.size(); c++)
                if (text(now.getOrDefault(c, List.of())).matches("[GC6S]\\.?") && text(now.getOrDefault(c + 1, List.of())).matches("(?i)a.?[mn].*")) {
                    lines.remove(c + 1);
                    more = true;
                    break;
                }
            more |= twoValues(plain, first - top - 18, kindsOf(now, lines.size() - 1), lines, top, bottom);
            if (!more) break;
            lines.sort(Comparator.comparingDouble(Line::top));
        }
        int n = lines.size() - 1;
        List<Kind> kinds = new ArrayList<>();
        List<String> headings = new ArrayList<>();
        for (int c = 0; c < n; c++) {
            String name = heads.getOrDefault(c, List.of()).stream().sorted(Comparator.comparingDouble((Word w) -> Math.round(w.middle() / 24)).thenComparingInt(Word::x0))
                    .map(Word::text).collect(Collectors.joining(" ")).replaceAll("[^A-Za-z0-9%#./ ]+", " ").replaceAll("\\s+", " ").trim();
            headings.add(name);
            kinds.add(Kind.of(name));
        }
        List<Double> centres = centres(plain.stream().filter(p -> p.y() >= first - top - 18).toList());
        guess(kinds, plain, centres);

        List<Placed> readings = new ArrayList<>(plain);
        if (exact == null) {
            List<Integer> all = IntStream.range(0, n).boxed().toList(), figures = all.stream().filter(c -> kinds.get(c).figure()).toList(),
                    codes = all.stream().filter(c -> kinds.get(c) == Kind.BATCH).toList();
            List<Supplier<List<Placed>>> more = new ArrayList<>(List.of(
                    () -> placed(ocr, page, lines, top, bottom, null, 1, all, 1, false, null),
                    () -> placed(ocr, page, lines, top, bottom, null, 2, all, 1.4, true, null),
                    () -> placed(ocr, page, lines, top, bottom, null, 3, figures, 1, true, "0123456789./"),
                    () -> placed(ocr, page, lines, top, bottom, null, 4, figures, 1.4, false, "0123456789./"),
                    () -> placed(ocr, page, lines, top, bottom, null, 6, all, 1.7, true, null),
                    () -> placed(ocr, page, lines, top, bottom, null, 7, figures, 1.7, true, "0123456789./")));
            if (!codes.isEmpty()) more.add(() -> placed(ocr, page, lines, top, bottom, null, 5, codes, 1.4, true, "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-./"));
            more.parallelStream().map(Supplier::get).toList().forEach(readings::addAll);
        }
        return BillCells.choose(headings, kinds, centres, readings.stream().filter(p -> p.y() >= first - top - 18)
                .map(p -> new BillCells.Seen(p.reading(), p.column(), p.y(), p.word())).toList(), top, bottom);
    }

    /** Reads the columns once and puts every word back to its place on the page. */
    private static List<Placed> placed(BillOcr ocr, BillPage page, List<Line> lines, int top, int bottom, List<Word> exact, int reading,
                                       List<Integer> wanted, double scale, boolean strong, String onlyThese) {
        List<Placed> out = new ArrayList<>();
        if (exact != null) {
            for (Word w : exact) {
                if (w.middle() < top || w.middle() > bottom) continue;
                double part = (w.middle() - top) / (bottom - top), x = (w.x0() + w.x1()) / 2.0;
                for (int c = 0; c + 1 < lines.size(); c++)
                    if (x >= lines.get(c).at(part) && x < lines.get(c + 1).at(part)) out.add(new Placed(reading, c, w.middle() - top, w));
            }
            return out;
        }
        if (wanted.isEmpty()) return out;
        BillPage.Columns picture = page.columns(lines, top, bottom, wanted, scale, strong, reading >= 6);
        for (Word w : ocr.words(picture.image(), 6, onlyThese)) {
            int c = picture.at((w.x0() + w.x1()) / 2.0);
            if (c < 0) continue;
            double back = lines.get(c).top() - picture.startOf(c) / scale - 10;
            Word onPage = new Word(w.text(), (int) (w.x0() / scale + back), (int) (w.y0() / scale) - 20 + top, (int) (w.x1() / scale + back), (int) (w.y1() / scale) - 20 + top, w.sure(), w.line());
            out.add(new Placed(reading, c, onPage.middle() - top, onPage));
        }
        return out;
    }

    /** The height of each row, taken from its figures: every medicine has several, a stray mark or a note has none. */
    private static List<Double> centres(List<Placed> body) {
        List<Placed> figures = body.stream().filter(p -> FIGURE.matcher(p.word().text()).find()).sorted(Comparator.comparingDouble(Placed::y)).toList();
        double tall = median(figures.stream().map(p -> (double) p.word().y1() - p.word().y0()).toList());
        List<List<Double>> rows = new ArrayList<>();
        for (Placed p : figures) {
            if (rows.isEmpty() || p.y() - mean(rows.get(rows.size() - 1)) > 0.75 * tall) rows.add(new ArrayList<>());
            rows.get(rows.size() - 1).add(p.y());
        }
        return rows.stream().filter(r -> r.size() >= 2).map(BillTable::median).toList();
    }

    private static double mean(List<Double> values) {
        return values.stream().mapToDouble(Double::doubleValue).average().orElse(0);
    }

    /** A heading that could not be read is recognised by what stands under it. */
    private static void guess(List<Kind> kinds, List<Placed> body, List<Double> centres) {
        for (int c = 0; c < kinds.size(); c++) {
            int column = c;
            if (kinds.get(c) == Kind.MRP && kinds.subList(c + 1, kinds.size()).contains(Kind.MRP)) kinds.set(c, Kind.OLD_MRP);
            if (kinds.get(c) == Kind.DISC && kinds.subList(0, c).contains(Kind.DISC)) kinds.set(c, Kind.DISC2);
            if (kinds.get(c) != Kind.OTHER) continue;
            List<String> under = body.stream().filter(p -> p.column() == column).map(p -> p.word().text().replaceAll("[^A-Za-z0-9./]", "")).filter(t -> !t.isEmpty()).toList();
            for (Object[] rule : new Object[][]{{"[A-Z]-?[O0-9]{4,5}", Kind.RACK}, {"\\d{8}", Kind.HSN}, {"\\d{1,2}/\\d{2}", Kind.EXP}, {"5|12|18|28|2\\.5", Kind.GST}})
                if (!kinds.contains((Kind) rule[1]) && under.stream().filter(t -> t.matches((String) rule[0])).count() * 2 >= centres.size()) kinds.set(c, (Kind) rule[1]);
            if (kinds.get(c) == Kind.OTHER && !kinds.contains(Kind.QTY) && c < kinds.size() / 2 && under.stream().filter(t -> t.matches("\\d{1,4}")).count() > centres.size() / 2) kinds.set(c, Kind.QTY);
            if (kinds.get(c) == Kind.OTHER && c == kinds.size() - 1 && !kinds.contains(Kind.TOTAL) && under.stream().filter(t -> t.matches("\\d*\\.\\d{2}")).count() > centres.size() / 2) kinds.set(c, Kind.TOTAL);
            if (kinds.get(c) == Kind.OTHER && !kinds.contains(Kind.ITEM) && under.stream().filter(t -> t.matches("[A-Za-z]{3,}")).count() > centres.size()) kinds.set(c, Kind.ITEM);
        }
    }

    private static String text(Collection<Word> words) {
        return words.stream().map(Word::text).collect(Collectors.joining(" "));
    }

    private static List<List<Word>> lines(List<Word> words) {
        Map<Integer, List<Word>> out = new LinkedHashMap<>();
        for (Word w : words) out.computeIfAbsent(w.line(), k -> new ArrayList<>()).add(w);
        return new ArrayList<>(out.values());
    }

    static double median(List<Double> values) {
        List<Double> sorted = values.stream().sorted().toList();
        return sorted.isEmpty() ? 0 : sorted.get(sorted.size() / 2);
    }
}
