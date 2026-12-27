package com.pharmacy.billtext;

import com.pharmacy.billtext.BillOcr.Word;
import com.pharmacy.billtext.BillTable.Kind;
import com.pharmacy.billtext.BillTable.Row;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Chooses the value of every cell from several readings of the same table. Most readings win; for the figures of a row the
 * combination in which quantity x rate gives the printed amounts wins. A value is never calculated, only chosen among what was read.
 */
final class BillCells {
    private BillCells() {}

    /** A word of one of the readings: its column and its height in the table. */
    record Seen(int reading, int column, double y, Word word) {}

    private record Choice(String text, double votes) {}

    private static final Pattern MONEY = Pattern.compile("\\d{0,7}\\.\\d{1,3}|\\d{1,7}"), EXPIRY = Pattern.compile("(0?[1-9]|1[0-2])/(\\d{4}|\\d{2})");

    static BillTable choose(List<String> headings, List<Kind> kinds, List<Double> centres, List<Seen> seen, int top, int bottom) {
        int n = kinds.size();
        double pitch = centres.size() < 2 ? 60 : BillTable.median(pairs(centres));
        double[] lower = new double[n]; // the rows of a column can stand a little higher or lower than the others
        for (int c = 0; c < n; c++) {
            int column = c;
            lower[c] = BillTable.median(seen.stream().filter(s -> s.column() == column).map(s -> s.y() - centres.get(nearest(centres, s.y()))).filter(d -> Math.abs(d) < pitch * 0.4).toList());
        }
        List<List<Map<Integer, List<Word>>>> grid = new ArrayList<>();
        for (int r = 0; r < centres.size(); r++) {
            List<Map<Integer, List<Word>>> row = new ArrayList<>();
            for (int c = 0; c < n; c++) row.add(new TreeMap<>());
            grid.add(row);
        }
        for (Seen s : seen) {
            double y = s.y() - lower[s.column()];
            int r = nearest(centres, y);
            if (Math.abs(centres.get(r) - y) < pitch * 0.48) grid.get(r).get(s.column()).computeIfAbsent(s.reading(), k -> new ArrayList<>()).add(s.word());
        }
        long[] readings = new long[n];
        for (int c = 0; c < n; c++) {
            int column = c;
            readings[c] = grid.stream().flatMap(row -> row.get(column).keySet().stream()).distinct().count();
        }
        List<Row> rows = new ArrayList<>();
        for (List<Map<Integer, List<Word>>> row : grid) {
            List<List<Choice>> choices = new ArrayList<>();
            List<Integer> doubtful = new ArrayList<>();
            for (int c = 0; c < n; c++) {
                Kind kind = kinds.get(c);
                Map<String, Double> votes = new LinkedHashMap<>();
                int read = 0;
                for (List<Word> words : row.get(c).values()) {
                    String text = clean(kind, words.stream().sorted(Comparator.comparingInt(Word::x0)).map(Word::text).collect(Collectors.joining(" ")));
                    if (text.isEmpty()) continue;
                    read++;
                    double sure = words.stream().mapToDouble(Word::sure).average().orElse(0) / 100;
                    votes.merge(text, (fits(kind, text) ? 1 : 0.15) * (0.5 + sure), Double::sum);
                }
                List<Choice> list = votes.entrySet().stream().map(e -> new Choice(e.getKey(), e.getValue())).sorted(Comparator.comparingDouble(Choice::votes).reversed()).toList();
                choices.add(list);
                // seen only now and then: more likely a pen stroke or a speck than print
                if (read > 0 && read * 2 <= readings[c]) doubtful.add(c);
                else if (list.size() > 1 && (list.get(0).votes() < 1.5 * list.get(1).votes() || !fits(kind, list.get(0).text())) || list.size() == 1 && !fits(kind, list.get(0).text()) && !(kind.money() && read > 2)) doubtful.add(c);
            }
            Row best = sums(kinds, choices, doubtful);
            if (best.cells().stream().filter(t -> !t.isEmpty()).count() >= 4) rows.add(best);
        }
        return tidy(headings, kinds, rows, top, bottom);
    }

    /** Tests the sums of a row that a person has checked or corrected. */
    static Boolean check(List<Kind> kinds, List<String> cells) {
        Row row = sums(kinds, cells.stream().map(t -> t.isEmpty() ? List.<Choice>of() : List.of(new Choice(t.replaceAll("(?<=\\d),(?=\\d{3})", ""), 1))).toList(), List.of());
        return row.correct();
    }

    private static List<Double> pairs(List<Double> centres) {
        List<Double> out = new ArrayList<>();
        for (int i = 1; i < centres.size(); i++) out.add(centres.get(i) - centres.get(i - 1));
        return out;
    }

    private static int nearest(List<Double> centres, double y) {
        int best = 0;
        for (int i = 1; i < centres.size(); i++) if (Math.abs(centres.get(i) - y) < Math.abs(centres.get(best) - y)) best = i;
        return best;
    }

    /** Takes away what cannot belong to a value of this kind: bits of lines, stray marks. */
    static String clean(Kind kind, String text) {
        String t = text.replaceAll("[|\\[\\]{}\\\\_~?=<>\u00a6\u00ab\u00bb]+", kind == Kind.ITEM ? " | " : " ").replaceAll("\\s+", " ").trim();
        if (kind.money() || kind == Kind.QTY || kind == Kind.FREE) {
            t = t.replaceAll("(?<=\\d),(?=\\d{3}(\\D|$))", "").replaceAll("(?<=\\d)[,:](?=\\d{1,2}(\\D|$))", ".").replaceAll("(?<=\\.\\d{1}) (?=\\d$)", "");
            if (kind != Kind.QTY && kind != Kind.FREE) t = t.replaceAll("(?<=\\d) (?=\\d{2}$)", ".");
            return longest(MONEY, t);
        }
        if (kind == Kind.EXP) {
            Matcher m = EXPIRY.matcher(t.replace(" ", ""));
            return m.find() ? m.group() : t.replaceAll("[^0-9/]", "");
        }
        if (kind == Kind.HSN) return longest(Pattern.compile("\\d{4,8}"), t.replaceAll("(?<=\\d) (?=\\d)", ""));
        if (kind == Kind.GST) {
            List<String> rates = MONEY.matcher(t.replace(',', '.').replaceAll("(?<=\\d)-(?=\\d)", ".")).results().map(m -> m.group()).toList();
            return String.join(" ", rates);
        }
        if (kind == Kind.PACK || kind == Kind.ITEM || kind == Kind.BATCH) t = t.replaceAll("(?<=\\d)O(?=\\d|MG|ML|GM|\\b)", "0").replaceAll("(?<=\\d)[°`‘’*](?=S\\b)", "'");
        t = t.replaceAll("(?<=\\b\\d) (?=5 ?(GM|ML|MG)\\b)", ".");
        if (kind == Kind.BATCH) return t.toUpperCase().replaceAll("O(?=\\d)", "0").replaceAll("^[^A-Z0-9]+|[^A-Z0-9]+$", "").replace(" ", "");
        if (kind == Kind.ITEM) t = t.replaceAll("(\\| )+", "| ").replaceAll("^[^A-Za-z0-9]+|[^A-Za-z0-9)+%]+$", "").trim();
        return t.replaceAll("^[^A-Za-z0-9*]+|[^A-Za-z0-9)+%]+$", "").trim();
    }

    private static String longest(Pattern pattern, String text) {
        String best = "";
        for (Matcher m = pattern.matcher(text); m.find(); ) if (m.group().length() > best.length()) best = m.group();
        return best;
    }

    /** Whether a value looks the way values of this kind look. */
    static boolean fits(Kind kind, String t) {
        return switch (kind) {
            case EXP -> EXPIRY.matcher(t).matches();
            case HSN -> t.matches("\\d{4}|\\d{6}|\\d{8}");
            case QTY, FREE -> t.matches("\\d{1,5}(\\.\\d{1,2})?");
            case RATE, MRP, OLD_MRP, TAXABLE, GST_AMOUNT, TOTAL -> t.matches("\\d*\\.\\d{1,3}");
            case SCM, DISC, DISC2 -> t.matches("\\d{1,2}(\\.\\d{1,2})?");
            case GST -> t.matches("(5|12|18|28|0|3|40|2\\.50?|6|9|14|20|1\\.50?|5\\.00?|12\\.00?|18\\.00?)( (2\\.50?|6|9|14|1\\.50?|20))?");
            case RACK -> t.matches("[A-Z]{1,3}[-/]?\\d{2,6}");
            case BATCH -> t.matches("[A-Z0-9][A-Z0-9./-]{2,}");
            default -> t.length() > 1 || t.matches("\\d");
        };
    }

    /** Tries the readings of quantity, rate, discount and amounts together and keeps those that agree with each other. */
    private static Row sums(List<Kind> kinds, List<List<Choice>> choices, List<Integer> doubtful) {
        int n = kinds.size();
        String[] picked = new String[n];
        for (int c = 0; c < n; c++) picked[c] = choices.get(c).isEmpty() ? "" : choices.get(c).get(0).text();
        int qty = kinds.indexOf(Kind.QTY), rate = kinds.indexOf(Kind.RATE), disc = kinds.indexOf(Kind.DISC), disc2 = kinds.indexOf(Kind.DISC2), scm = kinds.indexOf(Kind.SCM), gst = kinds.indexOf(Kind.GST);
        List<Integer> amounts = new ArrayList<>();
        for (int c = 0; c < n; c++) if ((kinds.get(c) == Kind.TAXABLE || kinds.get(c) == Kind.GST_AMOUNT || kinds.get(c) == Kind.TOTAL) && !picked[c].isEmpty()) amounts.add(c);
        if (qty < 0 || rate < 0 || amounts.isEmpty() || picked[qty].isEmpty() || picked[rate].isEmpty()) return new Row(List.of(picked), null, doubtful);
        double most = -1;
        int agreed = 0;
        String[] best = picked.clone();
        for (Choice q : options(choices, qty, false)) for (Choice r : options(choices, rate, true)) for (Choice d : options(choices, disc, true))
            for (Choice e : options(choices, disc2, true)) for (Choice s : options(choices, scm, true)) for (Choice g : options(choices, gst, false)) {
                double plain = number(q) * number(r), net = plain * (1 - number(d) / 100) * (1 - number(e) / 100) * (1 - number(s) / 100), tax = net * total(g) / 100;
                if (plain <= 0) continue;
                String[] now = picked.clone();
                double score = (q.votes() + r.votes() + d.votes() + e.votes() + s.votes() + g.votes()) / 100;
                int good = 0;
                for (int c : amounts)
                    for (Choice a : options(choices, c, true)) {
                        double v = number(a);
                        boolean same = kinds.get(c) == Kind.GST_AMOUNT ? near(v, tax) : near(v, net) || near(v, net + tax) || near(v, plain);
                        if (!same) continue;
                        now[c] = a.text();
                        score += 1 + a.votes() / 100;
                        good++;
                        break;
                    }
                if (good > 0 && score > most) {
                    most = score;
                    agreed = good;
                    now[qty] = q.text();
                    now[rate] = r.text();
                    if (disc >= 0) now[disc] = d.text();
                    if (disc2 >= 0) now[disc2] = e.text();
                    if (scm >= 0) now[scm] = s.text();
                    if (gst >= 0) now[gst] = g.text();
                    best = now;
                }
            }
        List<Integer> unsure = new ArrayList<>(doubtful);
        // an amount that could not be read at all is a reason to look at the bill too
        for (int c = 0; c < n; c++) if (picked[c].isEmpty() && (kinds.get(c) == Kind.TAXABLE || kinds.get(c) == Kind.GST_AMOUNT || kinds.get(c) == Kind.TOTAL)) unsure.add(c);
        boolean correct = agreed == amounts.size() && unsure.size() == doubtful.size();
        if (correct) {
            unsure.removeAll(amounts);
            for (int c : new int[]{qty, rate, disc, disc2, scm, gst}) unsure.remove((Integer) c);
        }
        int mrp = kinds.indexOf(Kind.MRP);
        if (mrp >= 0 && !best[mrp].isEmpty() && correct && value(best[mrp]) < value(best[rate]) && !unsure.contains(mrp)) unsure.add(mrp);
        return new Row(List.of(best), correct, unsure.stream().sorted().toList());
    }

    /** What a cell may say. A lost decimal point ("4132" for "41.32") is considered too; only a matching sum can confirm it. */
    private static List<Choice> options(List<List<Choice>> choices, int column, boolean point) {
        if (column < 0 || choices.get(column).isEmpty()) return List.of(new Choice("", 0));
        List<Choice> out = new ArrayList<>(choices.get(column).stream().limit(4).toList());
        if (point) for (Choice c : List.copyOf(out))
            if (c.text().matches("\\d{2,}")) out.add(new Choice(c.text().substring(0, c.text().length() - 2) + "." + c.text().substring(c.text().length() - 2), c.votes() / 2));
        return out;
    }

    private static boolean near(double a, double b) {
        return Math.abs(a - b) < 0.016;
    }

    private static double number(Choice c) {
        return value(c.text());
    }

    /** "2.5 2.5" (SGST and CGST) is 5 percent. */
    private static double total(Choice c) {
        double sum = 0;
        for (String part : c.text().split(" ")) sum += value(part);
        return sum;
    }

    private static double value(String text) {
        try {
            return text.isEmpty() ? 0 : Double.parseDouble(text);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** Leaves out columns that are only the edge of the paper, and gives the others their usual names. */
    private static BillTable tidy(List<String> headings, List<Kind> kinds, List<Row> rows, int top, int bottom) {
        List<Integer> keep = new ArrayList<>();
        for (int c = 0; c < kinds.size(); c++) {
            int column = c;
            if (kinds.get(c) != Kind.OTHER || rows.stream().filter(r -> r.cells().get(column).length() > 1).count() > rows.size() * 0.6) keep.add(c);
        }
        List<Row> out = rows.stream().map(r -> new Row(keep.stream().map(r.cells()::get).toList(), r.correct(),
                r.doubtful().stream().map(keep::indexOf).filter(i -> i >= 0).toList())).toList();
        return new BillTable(keep.stream().map(c -> kinds.get(c) == Kind.OTHER ? headings.get(c) : kinds.get(c).label).toList(), keep.stream().map(kinds::get).toList(), out, top, bottom);
    }
}
