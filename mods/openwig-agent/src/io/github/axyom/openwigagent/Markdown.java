package io.github.axyom.openwigagent;

import java.util.ArrayList;
import java.util.List;
import org.commonmark.ext.autolink.AutolinkExtension;
import org.commonmark.ext.gfm.tables.TableBlock;
import org.commonmark.ext.gfm.tables.TableCell;
import org.commonmark.ext.gfm.tables.TableHead;
import org.commonmark.ext.gfm.tables.TableRow;
import org.commonmark.ext.gfm.tables.TablesExtension;
import org.commonmark.node.BlockQuote;
import org.commonmark.node.Code;
import org.commonmark.node.Emphasis;
import org.commonmark.node.FencedCodeBlock;
import org.commonmark.node.HardLineBreak;
import org.commonmark.node.Heading;
import org.commonmark.node.HtmlBlock;
import org.commonmark.node.HtmlInline;
import org.commonmark.node.Image;
import org.commonmark.node.IndentedCodeBlock;
import org.commonmark.node.Link;
import org.commonmark.node.ListBlock;
import org.commonmark.node.ListItem;
import org.commonmark.node.Node;
import org.commonmark.node.OrderedList;
import org.commonmark.node.Paragraph;
import org.commonmark.node.SoftLineBreak;
import org.commonmark.node.StrongEmphasis;
import org.commonmark.node.Text;
import org.commonmark.node.ThematicBreak;
import org.commonmark.parser.Parser;

/**
 * The agent's replies read with commonmark-java (CommonMark, plus GitHub's tables and bare-URL links), turned into
 * the blocks the transcript lays out: paragraphs, headings, bullet and numbered lists (nested), quotes, code blocks,
 * rules and tables; bold, italic, inline code and links inside them. A single newline is a line break, as in chat.
 * Markup that isn't closed yet (a reply still streaming) stays literal, as CommonMark has it.
 */
final class Markdown {
    static final int BOLD = 1, ITALIC = 2, CODE = 4, LINK = 8;

    enum Kind { PARAGRAPH, HEADING, BULLET, NUMBER, QUOTE, CODE, RULE, TABLE }

    /** Column alignments of a table. */
    static final int LEFT = 0, CENTER = 1, RIGHT = 2;

    /** Text in one inline style; {@code url} is where a link goes (null for other text). */
    record Span(String text, int style, String url) {
        Span(String text, int style) { this(text, style, null); }
    }

    /** A table: each column's alignment, its rows (the first {@code head} are the header), each cell's lines. */
    record Table(int[] align, int head, List<List<List<List<Span>>>> rows) { }

    /**
     * One block: its kind, heading level or list depth, list marker, and its lines (each a list of spans);
     * {@code table} for a TABLE.
     */
    record Block(Kind kind, int level, String marker, List<List<Span>> lines, Table table) {
        Block(Kind kind, int level, String marker, List<List<Span>> lines) { this(kind, level, marker, lines, null); }
    }

    private static final Parser PARSER = Parser.builder()
            .extensions(List.of(TablesExtension.create(), AutolinkExtension.create()))
            .build(); // immutable, so shared

    private Markdown() { }

    /** Plain text as one paragraph per line group, with no markup read (the user's own messages). */
    static List<Block> plain(String text) {
        List<List<Span>> lines = new ArrayList<>();
        for (String line : text.split("\n", -1)) lines.add(List.of(new Span(line, 0)));
        return List.of(new Block(Kind.PARAGRAPH, 0, "", lines));
    }

    static List<Block> parse(String text) {
        List<Block> out = new ArrayList<>();
        blocks(PARSER.parse(text.replace("\r", "")), 0, out);
        return out;
    }

    // ---- blocks -----------------------------------------------------------------------------------------------------

    private static void blocks(Node parent, int depth, List<Block> out) {
        for (Node n = parent.getFirstChild(); n != null; n = n.getNext()) block(n, depth, out);
    }

    private static void block(Node n, int depth, List<Block> out) {
        if (n instanceof Paragraph) {
            out.add(new Block(Kind.PARAGRAPH, 0, "", inlines(n)));
        } else if (n instanceof Heading h) {
            out.add(new Block(Kind.HEADING, h.getLevel(), "", inlines(n)));
        } else if (n instanceof ListBlock list) {
            list(list, depth, out);
        } else if (n instanceof BlockQuote) {
            List<Block> inside = new ArrayList<>();
            blocks(n, 0, inside);
            out.add(new Block(Kind.QUOTE, 0, "", quoted(inside)));
        } else if (n instanceof FencedCodeBlock code) {
            out.add(code(code.getLiteral(), depth));
        } else if (n instanceof IndentedCodeBlock code) {
            out.add(code(code.getLiteral(), depth));
        } else if (n instanceof ThematicBreak) {
            out.add(new Block(Kind.RULE, 0, "", List.of()));
        } else if (n instanceof HtmlBlock html) { // shown as typed
            List<List<Span>> lines = new ArrayList<>();
            for (String line : trimEnd(html.getLiteral()).split("\n", -1)) lines.add(List.of(new Span(line, 0)));
            out.add(new Block(Kind.PARAGRAPH, 0, "", lines));
        } else if (n instanceof TableBlock table) {
            out.add(table(table));
        } else {
            blocks(n, depth, out);
        }
    }

    private static void list(ListBlock list, int depth, List<Block> out) {
        boolean numbered = list instanceof OrderedList;
        int number = list instanceof OrderedList ordered && ordered.getMarkerStartNumber() != null
                ? ordered.getMarkerStartNumber() : 1;
        for (Node item = list.getFirstChild(); item != null; item = item.getNext()) {
            if (!(item instanceof ListItem)) continue;
            String marker = numbered ? (number++) + "." : "•";
            List<List<Span>> lines = new ArrayList<>();
            List<Block> after = new ArrayList<>(); // nested lists and code, below the item
            for (Node child = item.getFirstChild(); child != null; child = child.getNext()) {
                if ((child instanceof Paragraph || child instanceof Heading) && after.isEmpty()) {
                    lines.addAll(inlines(child)); // a later paragraph of the item continues under its text
                } else {
                    block(child, depth + 1, after);
                }
            }
            if (lines.isEmpty()) lines.add(List.of(new Span("", 0)));
            out.add(new Block(numbered ? Kind.NUMBER : Kind.BULLET, Math.min(4, depth), marker, lines));
            out.addAll(after);
        }
    }

    private static Block code(String literal, int depth) {
        List<List<Span>> lines = new ArrayList<>();
        for (String line : trimEnd(literal).split("\n", -1)) lines.add(List.of(new Span(detab(line), CODE)));
        return new Block(Kind.CODE, Math.min(4, depth), "", lines);
    }

    /** What a quote holds, as its lines: list items keep their marker, a table row is its cells side by side. */
    private static List<List<Span>> quoted(List<Block> inside) {
        List<List<Span>> lines = new ArrayList<>();
        for (Block b : inside) {
            if (b.kind() == Kind.TABLE) {
                for (List<List<List<Span>>> row : b.table().rows()) {
                    List<Span> line = new ArrayList<>();
                    for (List<List<Span>> cell : row) {
                        if (!line.isEmpty()) line.add(new Span("  |  ", 0));
                        for (List<Span> l : cell) line.addAll(l);
                    }
                    lines.add(line);
                }
                continue;
            }
            boolean first = true;
            for (List<Span> l : b.lines()) {
                if (first && (b.kind() == Kind.BULLET || b.kind() == Kind.NUMBER)) {
                    List<Span> marked = new ArrayList<>();
                    marked.add(new Span("  ".repeat(b.level()) + b.marker() + " ", 0));
                    marked.addAll(l);
                    l = marked;
                }
                lines.add(l);
                first = false;
            }
        }
        if (lines.isEmpty()) lines.add(List.of(new Span("", 0)));
        return lines;
    }

    private static Block table(TableBlock table) {
        List<List<List<List<Span>>>> rows = new ArrayList<>();
        List<Integer> align = new ArrayList<>();
        int head = 0;
        for (Node section = table.getFirstChild(); section != null; section = section.getNext()) {
            for (Node row = section.getFirstChild(); row != null; row = row.getNext()) {
                if (!(row instanceof TableRow)) continue;
                List<List<List<Span>>> cells = new ArrayList<>();
                for (Node cell = row.getFirstChild(); cell != null; cell = cell.getNext()) {
                    if (!(cell instanceof TableCell c)) continue;
                    if (cells.size() >= align.size()) {
                        align.add(c.getAlignment() == TableCell.Alignment.CENTER ? CENTER
                                : c.getAlignment() == TableCell.Alignment.RIGHT ? RIGHT : LEFT);
                    }
                    cells.add(inlines(cell));
                }
                rows.add(cells);
                if (section instanceof TableHead) head++;
            }
        }
        int[] columns = align.stream().mapToInt(Integer::intValue).toArray();
        return new Block(Kind.TABLE, 0, "", List.of(), new Table(columns, head, rows));
    }

    // ---- inline -----------------------------------------------------------------------------------------------------

    /** A block's inline content as hard lines of spans (a soft line break is a line break too). */
    private static List<List<Span>> inlines(Node parent) {
        List<List<Span>> lines = new ArrayList<>();
        lines.add(new ArrayList<>());
        inline(parent, 0, null, lines);
        for (List<Span> line : lines) if (line.isEmpty()) line.add(new Span("", 0));
        return lines;
    }

    private static void inline(Node parent, int style, String url, List<List<Span>> lines) {
        for (Node n = parent.getFirstChild(); n != null; n = n.getNext()) {
            List<Span> line = lines.get(lines.size() - 1);
            if (n instanceof Text t) {
                line.add(new Span(t.getLiteral(), style, url));
            } else if (n instanceof Code c) {
                line.add(new Span(c.getLiteral(), style | CODE, url));
            } else if (n instanceof Emphasis) {
                inline(n, style | ITALIC, url, lines);
            } else if (n instanceof StrongEmphasis) {
                inline(n, style | BOLD, url, lines);
            } else if (n instanceof Link link) {
                link(n, link.getDestination(), style, lines);
            } else if (n instanceof Image image) { // its description, as a link to the image
                link(n, image.getDestination(), style, lines);
            } else if (n instanceof SoftLineBreak || n instanceof HardLineBreak) {
                lines.add(new ArrayList<>());
            } else if (n instanceof HtmlInline html) {
                line.add(new Span(html.getLiteral(), style, url));
            } else {
                inline(n, style, url, lines);
            }
        }
    }

    /** A link's text (its address when it has none), styled as a link to {@code url}. */
    private static void link(Node n, String url, int style, List<List<Span>> lines) {
        int before = count(lines);
        inline(n, style | LINK, url, lines);
        if (count(lines) == before) lines.get(lines.size() - 1).add(new Span(url, style | LINK, url));
    }

    private static int count(List<List<Span>> lines) {
        int n = 0;
        for (List<Span> l : lines) n += l.size();
        return n;
    }

    private static String trimEnd(String s) {
        int end = s.length();
        while (end > 0 && s.charAt(end - 1) == '\n') end--;
        return s.substring(0, end);
    }

    private static String detab(String s) {
        return s.indexOf('\t') < 0 ? s : s.replace("\t", "    ");
    }
}
