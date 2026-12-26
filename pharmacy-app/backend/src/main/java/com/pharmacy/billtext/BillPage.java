package com.pharmacy.billtext;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Work on the picture of a cleaned bill page: flattens curved paper, finds the ruled column lines and removes all ruled lines. */
final class BillPage {
    private static final int STRIP = 64, DARK = 150;
    final int w, h;
    /** Brightness of every point, row by row: 0 black, 255 white. */
    final int[] px;

    BillPage(int w, int h, int[] px) {
        this.w = w;
        this.h = h;
        this.px = px;
    }

    static BillPage of(BufferedImage gray) {
        int w = gray.getWidth(), h = gray.getHeight();
        return new BillPage(w, h, gray.getRaster().getSamples(0, 0, w, h, 0, (int[]) null));
    }

    BufferedImage image() {
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_GRAY);
        out.getRaster().setSamples(0, 0, w, h, 0, px);
        return out;
    }

    /**
     * A photographed page is never flat, so its rows run in a curve. Neighbouring vertical strips are compared to see
     * how much the print moves up or down from one to the next, and the page is redrawn with straight rows.
     */
    BillPage flat() {
        int strips = w / STRIP, step = 160, blocks = Math.max(1, h / step), reach = 8;
        double[][] ink = new double[strips][h];
        for (int s = 0; s < strips; s++) {
            double[] raw = new double[h];
            for (int y = 0; y < h; y++) for (int x = s * STRIP; x < (s + 1) * STRIP; x++) raw[y] += 255 - px[y * w + x];
            for (int y = 2; y < h - 2; y++) ink[s][y] = (raw[y - 2] + 2 * raw[y - 1] + 3 * raw[y] + 2 * raw[y + 1] + raw[y + 2]) / 9;
        }
        double[][] slope = new double[blocks][strips], sure = new double[blocks][strips];
        for (int b = 0; b < blocks; b++)
            for (int s = 0; s + 1 < strips; s++) {
                int from = Math.max(reach, b * step - 160), to = Math.min(h - reach, (b + 1) * step + 160);
                double[] match = new double[2 * reach + 1];
                int best = 0;
                for (int d = -reach; d <= reach; d++) {
                    match[d + reach] = likeness(ink[s], ink[s + 1], from, to, d);
                    if (match[d + reach] > match[best]) best = d + reach;
                }
                if (match[best] < 0.35 || best == 0 || best == 2 * reach) continue;
                double l = match[best - 1], m = match[best], r = match[best + 1], bend = l - 2 * m + r;
                slope[b][s] = best - reach + (bend == 0 ? 0 : 0.5 * (l - r) / bend);
                sure[b][s] = match[best] * match[best];
            }
        double[][] shift = new double[blocks][strips];
        for (int b = 0; b < blocks; b++) {
            double sum = 0;
            for (int s = 0; s < strips; s++) {
                shift[b][s] = sum;
                double total = 0, weight = 1e-9;
                for (int j = Math.max(0, b - 2); j <= Math.min(blocks - 1, b + 2); j++)
                    for (int i = Math.max(0, s - 3); i <= Math.min(strips - 1, s + 3); i++) {
                        double near = sure[j][i] / (1 + Math.abs(j - b) + 0.5 * Math.abs(i - s));
                        total += near * slope[j][i];
                        weight += near;
                    }
                sum += total / weight;
            }
            double middle = shift[b][strips / 2];
            for (int s = 0; s < strips; s++) shift[b][s] -= middle;
        }
        int[] out = new int[w * h];
        for (int y = 0; y < h; y++) {
            double fb = clamp((y - step / 2.0) / step, blocks - 1);
            int b0 = (int) fb, b1 = Math.min(blocks - 1, b0 + 1);
            for (int x = 0; x < w; x++) {
                double fs = clamp((x - STRIP / 2.0) / STRIP, strips - 1);
                int s0 = (int) fs, s1 = Math.min(strips - 1, s0 + 1);
                double up = mix(shift[b0][s0], shift[b0][s1], fs - s0), down = mix(shift[b1][s0], shift[b1][s1], fs - s0);
                double from = y + mix(up, down, fb - b0);
                int y0 = (int) Math.floor(from);
                out[y * w + x] = y0 < 0 || y0 + 1 >= h ? 255 : (int) Math.round(mix(px[y0 * w + x], px[(y0 + 1) * w + x], from - y0));
            }
        }
        return new BillPage(w, h, out);
    }

    private static double likeness(double[] a, double[] b, int from, int to, int d) {
        double ab = 0, aa = 0, bb = 0, ma = 0, mb = 0;
        int n = Math.max(1, to - from);
        for (int y = from; y < to; y++) {
            ma += a[y];
            mb += b[y + d];
        }
        ma /= n;
        mb /= n;
        for (int y = from; y < to; y++) {
            double p = a[y] - ma, q = b[y + d] - mb;
            ab += p * q;
            aa += p * p;
            bb += q * q;
        }
        return ab / Math.sqrt(aa * bb + 1);
    }

    private static double clamp(double v, int max) {
        return Math.max(0, Math.min(max, v));
    }

    private static double mix(double a, double b, double part) {
        return a + (b - a) * part;
    }

    /** A straight, nearly upright line through the table: its x at the top and at the bottom of the rows. */
    record Line(double top, double bottom, double strength, double[] bend) {
        Line(double top, double bottom, double strength) {
            this(top, bottom, strength, new double[]{0, 0});
        }

        /** Its x at a part (0 to 1) of the height; the paper may be bent, so it is not perfectly straight. */
        double at(double part) {
            double k = clamp(part * (bend.length - 1), bend.length - 1);
            int i = Math.min(bend.length - 2, (int) k);
            return top + (bottom - top) * part + mix(bend[i], bend[i + 1], k - i);
        }
    }

    /** Everything that could be a ruled upright line. */
    List<Line> columnLines(int y0, int y1) {
        int k = 2, hh = (y1 - y0) / k, ww = w / k, lean = Math.max(4, hh * 16 / 100);
        boolean[][] dark = new boolean[hh][ww];
        // Only thin strokes: a letter has white close to it on both sides less often than a ruled line has.
        for (int y = 0; y < hh; y++)
            for (int x = 4; x < ww - 4; x++) {
                int here = Math.min(px[(y0 + y * k) * w + x * k], px[(y0 + y * k) * w + x * k + 1]);
                int left = px[(y0 + y * k) * w + (x - 4) * k], right = px[(y0 + y * k) * w + (x + 4) * k];
                dark[y][x] = here < 205 && here < Math.max(left, right) - 25;
            }
        List<Line> all = new ArrayList<>();
        for (int top = 4; top < ww - 4; top++) {
            Line best = null;
            for (int d = -lean; d <= lean; d++) {
                if (top + d < 4 || top + d >= ww - 4) continue;
                int hit = 0, miss = 0, empty = 0;
                for (int y = 0; y < hh; y++) {
                    int x = top + d * y / hh;
                    if (dark[y][x] || dark[y][x + 1] || dark[y][x - 1]) {
                        hit++;
                        if (miss >= 9) empty += miss;
                        miss = 0;
                    } else miss++;
                }
                // letters standing above each other leave a space between the rows; a ruled line, even a faint one, does not
                double part = (double) hit / hh;
                if (part < 0.85 && empty + (miss >= 9 ? miss : 0) > hh * 0.3) continue;
                if (best == null || part > best.strength()) best = new Line(top * k, (top + d) * k, part);
            }
            if (best != null && best.strength() > 0.42) all.add(best);
        }
        return all;
    }

    /**
     * The ruled lines of one table lean evenly: on a photo taken at an angle the left ones lean one way and the right ones the
     * other. That pattern is found first; whatever does not follow it (a column of letters, the edge of the paper) is not a line.
     */
    record Lean(double base, double grow) {
        double at(double top) {
            return base + grow * top;
        }

        static Lean of(List<Line> lines) {
            List<Line> sure = lines.stream().filter(l -> l.strength() > 0.66).toList();
            Lean best = new Lean(0, 0);
            double most = -1;
            for (Line a : sure)
                for (Line b : sure) {
                    if (b.top() - a.top() < 500) continue;
                    double grow = (b.bottom() - b.top() - a.bottom() + a.top()) / (b.top() - a.top());
                    if (Math.abs(grow) > 0.25) continue;
                    Lean lean = new Lean(a.bottom() - a.top() - grow * a.top(), grow);
                    double score = 0;
                    for (Line l : sure) {
                        double off = Math.abs(l.bottom() - l.top() - lean.at(l.top()));
                        if (off < 14) score += l.strength() * (1 - off / 20);
                    }
                    if (score > most) {
                        most = score;
                        best = lean;
                    }
                }
            return best;
        }
    }

    /** The lines that follow the pattern, strongest first, never two for the same line. */
    static List<Line> following(List<Line> all, Lean lean) {
        List<Line> lines = new ArrayList<>();
        all.stream().filter(l -> Math.abs(l.bottom() - l.top() - lean.at(l.top())) < 22)
                .sorted((a, b) -> Double.compare(b.strength(), a.strength())).forEach(line -> {
            if (lines.stream().noneMatch(o -> Math.abs(o.top() - line.top()) < 34 || Math.abs(o.bottom() - line.bottom()) < 34)) lines.add(line);
        });
        lines.sort((a, b) -> Double.compare(a.top(), b.top()));
        return lines;
    }

    /** Follows a ruled line down the page and notes where it bends away from straight. */
    Line traced(Line line, int y0, int y1) {
        int knots = Math.max(2, Math.min(14, (y1 - y0) / 70)), reach = 18;
        double[][] seen = new double[knots][2 * reach + 1];
        for (int k = 0; k < knots; k++) {
            int middle = y0 + (y1 - y0) * k / (knots - 1), from = Math.max(y0, middle - 45), to = Math.min(y1, middle + 45);
            for (int off = -reach; off <= reach; off++) {
                int hit = 0;
                for (int y = from; y < to; y++) {
                    int x = (int) Math.round(line.at((double) (y - y0) / (y1 - y0))) + off;
                    if (x < 8 || x >= w - 8) continue;
                    int here = Math.min(px[y * w + x], Math.min(px[y * w + x - 1], px[y * w + x + 1]));
                    if (here < 215 && here < Math.max(px[y * w + x - 8], px[y * w + x + 8]) - 20) hit++;
                }
                seen[k][off + reach] = (double) hit / Math.max(1, to - from) - Math.abs(off) * 0.004;
            }
        }
        // the best smooth way from top to bottom
        int[][] came = new int[knots][2 * reach + 1];
        for (int k = 1; k < knots; k++)
            for (int o = 0; o <= 2 * reach; o++) {
                double best = -9;
                for (int p = Math.max(0, o - 7); p <= Math.min(2 * reach, o + 7); p++) {
                    double v = seen[k - 1][p] - 0.03 * Math.abs(o - p);
                    if (v > best) {
                        best = v;
                        came[k][o] = p;
                    }
                }
                seen[k][o] += best;
            }
        int o = 0;
        for (int i = 1; i <= 2 * reach; i++) if (seen[knots - 1][i] > seen[knots - 1][o]) o = i;
        double[] bend = new double[knots];
        if (seen[knots - 1][o] < 0.5 * knots) return line; // no ruled line here, only a gap
        for (int k = knots - 1; k >= 0; k--) {
            bend[k] = o - reach;
            o = came[k][o];
        }
        return new Line(line.top(), line.bottom(), line.strength(), bend);
    }

    /** Whitens long level strokes (the lines between rows); letters are much shorter. */
    void eraseRowLines(int y0, int y1, int length) {
        boolean[] wipe = new boolean[w * h];
        for (int y = Math.max(2, y0); y < Math.min(h - 2, y1); y++) {
            int start = -1, gap = 0;
            for (int x = 0; x <= w; x++) {
                boolean dark = x < w && Math.min(px[y * w + x], Math.min(px[(y - 1) * w + x], px[(y + 1) * w + x])) < 190;
                if (dark) {
                    if (start < 0) start = x;
                    gap = 0;
                } else if (start >= 0 && ++gap > 3) {
                    if (x - gap - start >= length)
                        for (int i = start; i <= x - gap && i < w; i++) wipe[y * w + i] = true;
                    start = -1;
                    gap = 0;
                }
            }
        }
        for (int y = Math.max(2, y0); y < Math.min(h - 2, y1); y++)
            for (int x = 0; x < w; x++)
                if (wipe[y * w + x]) {
                    // a letter standing on the line keeps its stroke
                    int up = y, down = y;
                    while (up > y - 7 && up > 0 && px[(up - 1) * w + x] < DARK) up--;
                    while (down < y + 7 && down < h - 1 && px[(down + 1) * w + x] < DARK) down++;
                    if (down - up < 7) px[y * w + x] = 255;
                }
    }

    /** The straight path between two headings that cuts through the least print: the gap between two columns without a ruled line. */
    Line gap(int y0, int y1, int from, int to, Lean slope) {
        Line best = null;
        double least = Double.MAX_VALUE;
        for (int top = from; top <= to; top += 3)
            for (int off = -24; off <= 24; off += 3) {
                int d = (int) slope.at(top) + off;
                if (top + d < 3 || top + d > w - 4) continue;
                int changes = 0;
                boolean was = false;
                for (int y = y0; y < y1; y++) {
                    int x = top + d * (y - y0) / Math.max(1, y1 - y0);
                    boolean dark = px[y * w + x] < 170 || px[y * w + x - 2] < 170 || px[y * w + x + 2] < 170;
                    if (dark != was) changes++;
                    was = dark;
                }
                double cost = changes + Math.abs(top - (from + to) / 2.0) / (to - from + 1) + Math.abs(off) / 25.0;
                if (cost < least) {
                    least = cost;
                    best = new Line(top, top + d, 0);
                }
            }
        return best;
    }

    private static final int SPACE = 70;

    /** A picture of some columns only: upright, without the lines, and with a wide white space between them. */
    record Columns(BufferedImage image, int[] start, int[] number, double scale) {
        /** The column that a place in this picture belongs to, or -1. */
        int at(double x) {
            for (int i = 0; i < number.length; i++) if (x >= start[i] - SPACE / 2.0 * scale && x < start[i + 1] - SPACE / 2.0 * scale) return number[i];
            return -1;
        }

        int startOf(int column) {
            for (int i = 0; i < number.length; i++) if (number[i] == column) return start[i];
            return 0;
        }
    }



    Columns columns(List<Line> lines, int y0, int y1, List<Integer> wanted, double scale, boolean strong, boolean soft) {
        int[] start = new int[wanted.size() + 1], number = new int[wanted.size()];
        int x = SPACE;
        for (int i = 0; i < wanted.size(); i++) {
            int c = wanted.get(i);
            Line a = lines.get(c), b = lines.get(c + 1);
            number[i] = c;
            start[i] = x;
            x += (int) Math.max(b.top() - a.top(), b.bottom() - a.bottom()) + SPACE;
        }
        start[wanted.size()] = x;
        int high = y1 - y0 + 40;
        int[] out = new int[x * high];
        Arrays.fill(out, 255);
        for (int i = 0; i < number.length; i++) {
            Line a = lines.get(number[i]), b = lines.get(number[i] + 1);
            int after = thick(a, y0, y1, 1), before = thick(b, y0, y1, -1);
            for (int y = 0; y < y1 - y0; y++) {
                double part = (double) y / (y1 - y0);
                int left = (int) Math.round(a.at(part)) + after, right = (int) Math.round(b.at(part)) - before;
                int base = (int) Math.round(a.at(part));
                for (int from = left; from <= right; from++) {
                    int to = start[i] + from - base + 10;
                    if (from >= 0 && from < w && to >= 0 && to < x) out[(y + 20) * x + to] = px[(y0 + y) * w + from];
                }
            }
        }
        eraseBlots(out, x, high);
        if (strong) for (int i = 0; i < number.length; i++) darken(out, x, high, start[i] - SPACE / 2, start[i + 1] - SPACE / 2);
        BufferedImage image = new BillPage(x, high, out).image();
        if (soft) image = softened(image);
        if (scale != 1) {
            BufferedImage big = new BufferedImage((int) (x * scale), (int) (high * scale), BufferedImage.TYPE_BYTE_GRAY);
            java.awt.Graphics2D g = big.createGraphics();
            g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.drawImage(image, 0, 0, big.getWidth(), big.getHeight(), null);
            g.dispose();
            image = big;
            for (int i = 0; i < start.length; i++) start[i] = (int) (start[i] * scale);
        }
        return new Columns(image, start, number, scale);
    }

    /** Whitens solid dark patches (what lies behind a torn edge); no letter is that thick. */
    private static void eraseBlots(int[] px, int w, int h) {
        int size = 20, more = 10;
        int[][] dark = new int[h + 1][w + 1];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++)
            dark[y + 1][x + 1] = dark[y][x + 1] + dark[y + 1][x] - dark[y][x] + (px[y * w + x] < 170 ? 1 : 0);
        for (int y = 0; y + size <= h; y += 3) for (int x = 0; x + size <= w; x += 3)
            if (dark[y + size][x + size] - dark[y][x + size] - dark[y + size][x] + dark[y][x] > size * size * 95 / 100)
                for (int j = Math.max(0, y - more); j < Math.min(h, y + size + more); j++)
                    for (int i = Math.max(0, x - more); i < Math.min(w, x + size + more); i++) px[j * w + i] = 255;
    }

    /** Evens out the grain of a photo taken in poor light. */
    private static BufferedImage softened(BufferedImage in) {
        float a = 1 / 16f, b = 2 / 16f, c = 4 / 16f;
        java.awt.image.ConvolveOp op = new java.awt.image.ConvolveOp(new java.awt.image.Kernel(3, 3, new float[]{a, b, a, b, c, b, a, b, a}), java.awt.image.ConvolveOp.EDGE_NO_OP, null);
        return op.filter(op.filter(in, null), null);
    }

    /** Makes the print of one column black and everything clearly lighter than it (a watermark, a shadow) white. */
    private static void darken(int[] px, int w, int h, int from, int to) {
        int[] count = new int[256];
        int ink = 0;
        for (int y = 0; y < h; y++) for (int x = from; x < to; x++) if (px[y * w + x] < 190) {
            count[px[y * w + x]]++;
            ink++;
        }
        int black = 0;
        for (int seen = 0; black < 170 && (seen += count[black]) < ink / 6; ) black++;
        int white = black + (248 - black) * 62 / 100;
        for (int y = 0; y < h; y++) for (int x = from; x < to; x++)
            px[y * w + x] = Math.max(0, Math.min(255, (px[y * w + x] - black) * 255 / (white - black)));
    }

    /** How far the stroke of a line reaches to one side, as at most of its heights. */
    private int thick(Line line, int y0, int y1, int way) {
        int[] reach = new int[y1 - y0];
        for (int y = y0; y < y1; y++) {
            int x = (int) Math.round(line.at((double) (y - y0) / (y1 - y0))), dark = -1;
            for (int i = -3; i <= 6; i++) {
                int at = x + i * way;
                if (at >= 0 && at < w && px[y * w + at] < 215) dark = i;
                else if (dark >= 0) break;
            }
            reach[y - y0] = Math.max(dark, 0) + 2;
        }
        Arrays.sort(reach);
        return reach[reach.length * 6 / 10];
    }
}
