package io.github.axyom.openwigagent;

import io.github.axyom.openwigagent.Markdown.Block;
import io.github.axyom.openwigagent.Markdown.Kind;
import io.github.axyom.openwigagent.Markdown.Span;
import io.github.axyom.openwigagent.Markdown.Table;
import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.List;

/**
 * Markdown blocks laid out at a width: lines of styled runs (line breaks where java.text.BreakIterator allows them,
 * code wrapped by character, hanging list indents, tables with columns sized to their content), the backgrounds of
 * code blocks, quotes, rules and tables, and the plain text a selection copies. Positions are pixels from the
 * layout's top left. Fonts are measured through {@link Metrics} (Bitwig's own fonts), so this runs without Bitwig.
 */
final class RichLayout {
    /** Font roles: what a run is drawn with. */
    static final int BODY = 0, BOLD = 1, ITALIC = 2, CODE = 3, H1 = 4, H2 = 5, H3 = 6, SMALL = 7, ROLES = 8;
    /** Background kinds. */
    static final int CODE_BOX = 0, QUOTE_BAR = 1, RULE = 2, TABLE_HEAD = 3, GRID = 4;
    /** A run's style bit (beside Markdown's): it is part of a fenced code block, which has its own background. */
    static final int CODE_BLOCK = 16;

    interface Metrics {
        double advance(int role, String text);
        double ascent(int role);
        double height(int role);
        double unit(); // pixels per layout unit
    }

    /** Text in one role and inline style, at x on its line; {@code url} when it is (part of) a link. */
    record Run(int role, int style, String text, double x, double w, String url) { }

    record Box(int kind, double x, double y, double w, double h) { }

    static final class Line {
        final List<Run> runs = new ArrayList<>();
        double y, h, ascent;  // top, height, baseline offset
        double left, right;   // text extent (a list marker included)
        double textStart;     // where the line's wrapped text starts (after a list marker)
        int start;            // offset of the line's text in the plain text
        String text = "";     // what the line shows
        String joiner = "";   // what follows it in the plain text
        double[] stops;       // x of every character boundary, measured on demand
        final StringBuilder sb = new StringBuilder();
    }

    final List<Line> lines = new ArrayList<>();
    final List<Box> boxes = new ArrayList<>();
    String plain = "";
    double width, height;

    private final Metrics m;
    private final double max;
    private double limit; // the right edge text wraps at: max, or a table cell's
    private final StringBuilder plainText = new StringBuilder();
    private Line line;
    private double y;

    private RichLayout(Metrics m, double max) {
        this.m = m;
        this.max = Math.max(1, max);
        this.limit = this.max;
    }

    /** Lays out {@code blocks} within {@code maxWidth}; {@code base} is the role of plain text (BODY or SMALL). */
    static RichLayout of(List<Block> blocks, double maxWidth, int base, Metrics m) {
        RichLayout l = new RichLayout(m, maxWidth);
        double u = m.unit();
        for (int b = 0; b < blocks.size(); b++) {
            Block block = blocks.get(b);
            boolean listItem = block.kind() == Kind.BULLET || block.kind() == Kind.NUMBER;
            if (b > 0) {
                Block prev = blocks.get(b - 1);
                boolean sameList = listItem && (prev.kind() == Kind.BULLET || prev.kind() == Kind.NUMBER);
                l.y += sameList ? 2 * u : 0.55 * m.height(base);
                l.joinLast(sameList ? "\n" : "\n\n");
            }
            l.block(block, base, u);
        }
        l.finishLine();
        l.plain = l.plainText.toString();
        l.height = l.y;
        return l;
    }

    private void block(Block block, int base, double u) {
        switch (block.kind()) {
            case HEADING -> {
                int role = block.level() <= 1 ? H1 : block.level() == 2 ? H2 : H3;
                if (base == SMALL) role = BOLD;
                for (List<Span> hard : block.lines()) flow(hard, 0, 0, role, base);
            }
            case BULLET, NUMBER -> {
                double indent = block.level() * 14 * u;
                String marker = block.marker() + " ";
                double markerWidth = Math.max(12 * u, m.advance(base, marker));
                boolean first = true;
                for (List<Span> hard : block.lines()) {
                    if (!first && line != null) joinLast("\n");
                    newLine(first ? indent : indent + markerWidth);
                    if (first) {
                        add(base, 0, marker, indent, m.advance(base, marker), null);
                        line.right = indent + markerWidth;
                    }
                    line.textStart = indent + markerWidth;
                    flowInto(hard, indent + markerWidth, base, base);
                    first = false;
                }
            }
            case QUOTE -> {
                double top = y, indent = 12 * u;
                for (List<Span> hard : block.lines()) flow(hard, indent, indent, ITALIC, base);
                finishLine();
                boxes.add(new Box(QUOTE_BAR, 2 * u, top, 2.5 * u, y - top));
            }
            case CODE -> {
                double indent = block.level() * 14 * u, pad = 6 * u, top = y;
                y += pad;
                for (List<Span> hard : block.lines()) code(hard.isEmpty() ? "" : hard.get(0).text(), indent + pad, pad);
                finishLine();
                y += pad;
                boxes.add(new Box(CODE_BOX, indent, top, max - indent, y - top));
                width = max;
            }
            case RULE -> {
                finishLine();
                double h = 0.8 * m.height(base);
                boxes.add(new Box(RULE, 0, y + h / 2, max, Math.max(1, u)));
                y += h;
            }
            case TABLE -> table(block.table(), base, u);
            default -> {
                for (List<Span> hard : block.lines()) flow(hard, 0, 0, base, base);
            }
        }
    }

    // ---- tables -----------------------------------------------------------------------------------------------------

    /**
     * Columns as wide as their content when it fits; otherwise each gets its longest word and the rest of the room
     * goes by how much more it wants. Cells wrap inside their column; copied, cells are separated by tabs.
     */
    private void table(Table t, int base, double u) {
        finishLine();
        int cols = t.align().length;
        for (List<List<List<Span>>> row : t.rows()) cols = Math.max(cols, row.size());
        if (cols == 0) return;
        double pad = 6 * u, padY = 3 * u, border = Math.max(1, u);
        double[] natural = new double[cols], least = new double[cols];
        for (int r = 0; r < t.rows().size(); r++) {
            int role = r < t.head() ? headRole(base) : base;
            List<List<List<Span>>> row = t.rows().get(r);
            for (int c = 0; c < row.size(); c++) {
                for (List<Span> hard : row.get(c)) {
                    natural[c] = Math.max(natural[c], measure(hard, role, base, false));
                    least[c] = Math.max(least[c], measure(hard, role, base, true));
                }
            }
        }
        double room = max - cols * 2 * pad - (cols + 1) * border;
        double wantAll = 0, leastAll = 0;
        for (int c = 0; c < cols; c++) { wantAll += natural[c]; leastAll += least[c]; }
        double[] w = new double[cols];
        for (int c = 0; c < cols; c++) {
            if (wantAll <= room) w[c] = natural[c];
            else if (leastAll >= room) w[c] = room * (leastAll == 0 ? 1.0 / cols : least[c] / leastAll);
            else w[c] = least[c] + (room - leastAll) * (natural[c] - least[c]) / (wantAll - leastAll);
            w[c] = Math.max(w[c], 8 * u);
        }
        double[] edge = new double[cols + 1]; // x of each column's left border, and the table's right one
        for (int c = 0; c < cols; c++) edge[c + 1] = edge[c] + border + 2 * pad + w[c];
        double tableWidth = edge[cols] + border, top = y;
        boxes.add(new Box(GRID, 0, top, tableWidth, border));
        y += border;
        double saved = limit;
        for (int r = 0; r < t.rows().size(); r++) {
            List<List<List<Span>>> row = t.rows().get(r);
            int role = r < t.head() ? headRole(base) : base;
            double rowTop = y, rowBottom = y;
            for (int c = 0; c < cols; c++) {
                double x = edge[c] + border + pad;
                limit = x + w[c];
                y = rowTop + padY;
                int first = lines.size();
                List<List<Span>> cell = c < row.size() ? row.get(c) : List.of(List.of(new Span("", 0)));
                for (List<Span> hard : cell) flow(hard, x, x, role, base);
                finishLine();
                align(first, w[c], c < t.align().length ? t.align()[c] : Markdown.LEFT);
                rowBottom = Math.max(rowBottom, y);
                boolean lastCell = c == cols - 1, lastRow = r == t.rows().size() - 1;
                if (!(lastCell && lastRow)) joinLast(lastCell ? "\n" : "\t");
            }
            y = rowBottom + padY;
            if (r < t.head()) boxes.add(new Box(TABLE_HEAD, 0, rowTop, tableWidth, y - rowTop));
            boxes.add(new Box(GRID, 0, y, tableWidth, border));
            y += border;
        }
        limit = saved;
        for (double x : edge) boxes.add(new Box(GRID, x, top, border, y - top));
        width = Math.max(width, tableWidth);
    }

    private static int headRole(int base) {
        return base == SMALL ? SMALL : BOLD;
    }

    /** A hard line's width unwrapped, or ({@code word}) the width of its widest piece that can't be broken. */
    private double measure(List<Span> spans, int blockRole, int base, boolean word) {
        if (!word) {
            double w = 0;
            for (Span s : spans) w += m.advance(role(s.style(), blockRole, base), s.text());
            return w;
        }
        Joined j = new Joined(spans);
        BreakIterator breaks = BreakIterator.getLineInstance();
        breaks.setText(j.text);
        double widest = 0;
        for (int a = breaks.first(), b = breaks.next(); b != BreakIterator.DONE; a = b, b = breaks.next()) {
            double w = 0;
            for (Piece p : j.pieces(a, trimEnd(j.text, a, b))) w += m.advance(role(p.style, blockRole, base), p.text);
            widest = Math.max(widest, w);
        }
        return widest;
    }

    /** Moves the lines from {@code first} on (one table cell) for a centred or right-aligned column. */
    private void align(int first, double columnWidth, int align) {
        if (align == Markdown.LEFT) return;
        for (int i = first; i < lines.size(); i++) {
            Line l = lines.get(i);
            double dx = (columnWidth - (l.right - l.left)) * (align == Markdown.CENTER ? 0.5 : 1);
            if (dx <= 0) continue;
            for (int k = 0; k < l.runs.size(); k++) {
                Run r = l.runs.get(k);
                l.runs.set(k, new Run(r.role(), r.style(), r.text(), r.x() + dx, r.w(), r.url()));
            }
            l.left += dx;
            l.right += dx;
            l.textStart += dx;
        }
    }

    // ---- lines ----------------------------------------------------------------------------------------------------

    private void newLine(double x) {
        finishLine();
        line = new Line();
        line.y = y;
        line.left = x;
        line.right = x;
        line.textStart = x;
        line.start = plainText.length();
    }

    /** Closes the open line: its height, its text, and its place in the plain text (its joiner comes later). */
    private void finishLine() {
        if (line == null) return;
        double h = 0, a = 0;
        for (Run r : line.runs) { h = Math.max(h, m.height(r.role())); a = Math.max(a, m.ascent(r.role())); }
        if (line.runs.isEmpty()) { h = m.height(BODY); a = m.ascent(BODY); }
        line.h = h;
        line.ascent = a;
        line.text = line.sb.toString();
        plainText.append(line.text);
        lines.add(line);
        width = Math.max(width, line.right);
        y += h;
        line = null;
    }

    /** The joiner of the last finished line (what separates it from the next one when copied). */
    private void joinLast(String joiner) {
        finishLine();
        if (lines.isEmpty()) return;
        Line last = lines.get(lines.size() - 1);
        if (plainText.length() > last.start + last.text.length()) { // already joined (a rule came between): replace
            plainText.setLength(last.start + last.text.length());
        }
        last.joiner = joiner;
        plainText.append(joiner);
    }

    private void add(int role, int style, String text, double x, double w, String url) {
        List<Run> runs = line.runs;
        Run last = runs.isEmpty() ? null : runs.get(runs.size() - 1);
        if (last != null && last.role() == role && last.style() == style && java.util.Objects.equals(last.url(), url)
                && Math.abs(last.x() + last.w() - x) < 0.01) {
            runs.set(runs.size() - 1, new Run(role, style, last.text() + text, last.x(), last.w() + w, url));
        } else {
            runs.add(new Run(role, style, text, x, w, url));
        }
        line.sb.append(text);
        line.right = Math.max(line.right, x + w);
    }

    /** One hard line of spans on a fresh line, wrapped. */
    private void flow(List<Span> spans, double firstX, double restX, int role, int base) {
        if (line != null) joinLast("\n");
        newLine(firstX);
        flowInto(spans, restX, role, base);
    }

    /** Spans' texts joined into one string, so line breaks are found across style changes ("**bold**," keeps). */
    private static final class Joined {
        final List<Span> spans;
        final int[] starts;
        final String text;

        Joined(List<Span> spans) {
            this.spans = spans;
            starts = new int[spans.size() + 1];
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < spans.size(); i++) { starts[i] = sb.length(); sb.append(spans.get(i).text()); }
            starts[spans.size()] = sb.length();
            text = sb.toString();
        }

        /** The text in [a, b), cut where the span changes. */
        List<Piece> pieces(int a, int b) {
            List<Piece> out = new ArrayList<>();
            for (int i = 0; i < spans.size(); i++) {
                int from = Math.max(a, starts[i]), to = Math.min(b, starts[i + 1]);
                if (from < to) out.add(new Piece(text.substring(from, to), spans.get(i).style(), spans.get(i).url()));
            }
            return out;
        }
    }

    private record Piece(String text, int style, String url) { }

    private static int trimEnd(String s, int a, int b) {
        while (b > a && (s.charAt(b - 1) == ' ' || s.charAt(b - 1) == '\t')) b--;
        return b;
    }

    /** Spans from the open line's end, broken into lines where BreakIterator allows; wrapped lines start at restX. */
    private void flowInto(List<Span> spans, double restX, int blockRole, int base) {
        Joined j = new Joined(spans);
        BreakIterator breaks = BreakIterator.getLineInstance();
        breaks.setText(j.text);
        double x = line.right;
        List<Piece> space = List.of(); // the previous unit's trailing spaces, placed only if no wrap comes between
        for (int a = breaks.first(), b = breaks.next(); b != BreakIterator.DONE; a = b, b = breaks.next()) {
            int e = trimEnd(j.text, a, b);
            if (e == a) { // only spaces (at the start of the text)
                if (x > lineStart()) space = j.pieces(a, b);
                continue;
            }
            List<Piece> word = j.pieces(a, e);
            double w = 0, sw = 0;
            for (Piece p : word) w += m.advance(role(p.style, blockRole, base), p.text);
            for (Piece p : space) sw += m.advance(role(p.style, blockRole, base), p.text);
            if (x > lineStart() && x + sw + w > limit) { // wrap before the word
                wrap(space.isEmpty() ? "" : " ", restX);
                x = restX;
            } else {
                for (Piece p : space) {
                    int role = role(p.style, blockRole, base);
                    double pw = m.advance(role, p.text);
                    add(role, p.style, p.text, x, pw, p.url);
                    x += pw;
                }
            }
            for (Piece p : word) x = place(p, x, restX, role(p.style, blockRole, base));
            space = j.pieces(e, b);
        }
    }

    /** One piece of a word at x; a piece wider than the room left is split between characters. Returns the new x. */
    private double place(Piece p, double x, double restX, int role) {
        String text = p.text;
        double w = m.advance(role, text);
        while (x + w > limit && text.length() > 1) {
            int cut = fit(role, text, limit - x);
            if (cut == 0) {
                if (x > lineStart()) { wrap("", restX); x = restX; continue; }
                cut = firstCharacter(text);
            }
            String piece = text.substring(0, cut);
            add(role, p.style, piece, x, m.advance(role, piece), p.url);
            wrap("", restX);
            x = restX;
            text = text.substring(cut);
            w = m.advance(role, text);
        }
        add(role, p.style, text, x, w, p.url);
        return x + w;
    }

    /** Where the open line's text starts: a position past it means the line already has text. */
    private double lineStart() {
        return line.textStart;
    }

    private void wrap(String joiner, double nextX) {
        Line done = line;
        finishLine();
        done.joiner = joiner;
        plainText.append(joiner);
        newLine(nextX);
    }

    /** A code line: kept as typed, wrapped at any character. */
    private void code(String text, double x, double pad) {
        if (line != null) joinLast("\n");
        newLine(x);
        double room = max - x - pad;
        String rest = text;
        while (true) {
            int cut = rest.isEmpty() ? 0 : fit(CODE, rest, room);
            if (cut == 0 && !rest.isEmpty()) cut = firstCharacter(rest);
            String piece = rest.substring(0, cut);
            add(CODE, Markdown.CODE | CODE_BLOCK, piece, x, m.advance(CODE, piece), null);
            rest = rest.substring(piece.length());
            if (rest.isEmpty()) break;
            wrap("", x);
        }
    }

    /** The longest start of {@code word} that fits in {@code room}, ending between two characters (not inside one). */
    private int fit(int role, String word, double room) {
        int[] ends = characterEnds(word);
        int lo = 0, hi = ends.length; // how many characters
        while (lo < hi) {
            int mid = (lo + hi + 1) / 2;
            if (m.advance(role, word.substring(0, ends[mid - 1])) <= room) lo = mid; else hi = mid - 1;
        }
        return lo == 0 ? 0 : ends[lo - 1];
    }

    private static int firstCharacter(String s) {
        BreakIterator chars = BreakIterator.getCharacterInstance();
        chars.setText(s);
        int end = chars.next();
        return end == BreakIterator.DONE ? s.length() : end;
    }

    /** The end of every user-perceived character (an emoji or a letter with its accents is one). */
    private static int[] characterEnds(String s) {
        BreakIterator chars = BreakIterator.getCharacterInstance();
        chars.setText(s);
        int[] ends = new int[s.length()];
        int n = 0;
        for (int b = chars.next(); b != BreakIterator.DONE; b = chars.next()) ends[n++] = b;
        return java.util.Arrays.copyOf(ends, n);
    }

    /** The role a span is drawn in: code wins, then bold and italic; headings and small text keep their own. */
    private static int role(int style, int blockRole, int base) {
        if ((style & Markdown.CODE) != 0) return CODE;
        if (blockRole == H1 || blockRole == H2 || blockRole == H3 || blockRole == SMALL) return blockRole;
        if ((style & Markdown.BOLD) != 0) return BOLD;
        if ((style & Markdown.ITALIC) != 0) return ITALIC;
        return blockRole == ITALIC || blockRole == BOLD ? blockRole : base;
    }

    // ---- positions --------------------------------------------------------------------------------------------------

    /** The x of every character boundary of {@code line}, measured once. */
    double[] stops(Line line) {
        if (line.stops != null) return line.stops;
        double[] s = new double[line.text.length() + 1];
        s[0] = line.runs.isEmpty() ? line.left : line.runs.get(0).x();
        int k = 0;
        for (Run r : line.runs) {
            for (int j = 1; j <= r.text().length(); j++) s[k + j] = r.x() + m.advance(r.role(), r.text().substring(0, j));
            k += r.text().length();
        }
        line.stops = s;
        return s;
    }

    /**
     * The line at (x, y) (index), or -1 when there are no lines: of the lines across y (table cells side by side),
     * the nearest in x; past the last line, the last one.
     */
    int lineAt(double x, double y) {
        if (lines.isEmpty()) return -1;
        int best = -1;
        double bestDistance = Double.MAX_VALUE;
        for (int i = 0; i < lines.size(); i++) {
            Line l = lines.get(i);
            if (y < l.y || y >= l.y + l.h) continue;
            double d = x < l.left ? l.left - x : x > l.right ? x - l.right : 0;
            if (d < bestDistance) { best = i; bestDistance = d; }
        }
        if (best >= 0) return best;
        for (int i = 0; i < lines.size(); i++) {
            Line l = lines.get(i);
            if (y < l.y + l.h) return i;
        }
        return lines.size() - 1;
    }

    /** The plain-text offset nearest to (x, y). */
    int offsetAt(double x, double y) {
        int i = lineAt(x, y);
        if (i < 0) return 0;
        Line l = lines.get(i);
        double[] s = stops(l);
        int best = 0;
        for (int k = 1; k < s.length; k++) if (Math.abs(s[k] - x) < Math.abs(s[best] - x)) best = k;
        return l.start + best;
    }

    /** Whether (x, y) is over text (for the text cursor). */
    boolean overText(double x, double y) {
        int i = lineAt(x, y);
        if (i < 0) return false;
        Line l = lines.get(i);
        return y >= l.y && y < l.y + l.h && x >= l.left - 2 && x <= Math.max(l.right, l.left + 8) + 2;
    }

    /** Where the link at (x, y) goes, or null when there is none. */
    String linkAt(double x, double y) {
        int i = lineAt(x, y);
        if (i < 0) return null;
        Line l = lines.get(i);
        if (y < l.y || y >= l.y + l.h) return null;
        for (Run r : l.runs) if (r.url() != null && x >= r.x() && x < r.x() + r.w()) return r.url();
        return null;
    }

    /** The plain-text range of the word at {@code offset} (word boundaries from BreakIterator). */
    int[] wordAt(int offset) {
        int n = plain.length();
        if (n == 0) return new int[] {0, 0};
        int at = Math.max(0, Math.min(offset, n - 1));
        if (!Character.isLetterOrDigit(plain.charAt(at)) && at > 0 && Character.isLetterOrDigit(plain.charAt(at - 1))) {
            at--; // just past a word's end: that word
        }
        BreakIterator words = BreakIterator.getWordInstance();
        words.setText(plain);
        int a = words.preceding(at + 1), b = words.following(at);
        return new int[] {a == BreakIterator.DONE ? 0 : a, b == BreakIterator.DONE ? n : b};
    }
}
