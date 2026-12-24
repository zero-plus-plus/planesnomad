package com.planesnomad.gui.ui;

import com.planesnomad.gui.ui.theme.Skin;
import com.planesnomad.run.ActMap;

import javax.swing.JComponent;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.Stroke;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Arc2D;
import java.awt.geom.Ellipse2D;
import java.awt.geom.GeneralPath;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * The act's map, between nodes: floors bottom to top, the boss at the top, scrolled with the
 * mouse wheel (or by dragging). The nodes the player can go to next are lit and clickable;
 * the path taken so far is drawn solid. Fight nodes show the enemy's colours around the node;
 * elites and the boss show their name (and the elite's trait) under it. Hover a node for what
 * it holds.
 *
 * Covers the board (the top bar stays visible). Themable elements: {@code map.backdrop},
 * {@code map} (the panel), {@code map.node}, {@code map.node.reachable}, {@code map.node.hover},
 * {@code map.node.visited}, {@code map.node.current}, {@code map.tooltip}; colors
 * {@code color.mapPath}, {@code color.mapPathTaken}; pictures {@code icon.map.<kind>} for
 * fight, elite, rest, market, event, treasure, boss (replacing the drawn symbols).
 */
public final class MapScreen extends JComponent {

    /** What a node shows about its enemy (null parts are left out). */
    public record NodeLabel(String name, String colors, String trait) {
        public static final NodeLabel NONE = new NodeLabel(null, null, null);
    }

    private static final int PANEL_W = 760;
    private static final int ROW_H = 70;
    private static final int NODE_D = 34;
    private static final int BOSS_D = 64;

    private ActMap map;
    private String current = "";
    private Set<String> visited = Set.of();
    private Set<String> reachable = Set.of();
    private Function<ActMap.Node, NodeLabel> labels = n -> NodeLabel.NONE;
    private Consumer<ActMap.Node> onPick = n -> { };
    private final Map<String, Point> centers = new LinkedHashMap<>();
    private Rectangle panel = new Rectangle();
    private Rectangle viewport = new Rectangle();
    private int scrollUp;
    private boolean scrollPlaced;
    private String hover;
    private int dragFrom = -1;
    private int dragScroll;

    public MapScreen() {
        setOpaque(false);
        setVisible(false);
        MouseAdapter m = new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                String id = nodeAt(e.getPoint());
                if (id != null && reachable.contains(id)) {
                    pick(id);
                    return;
                }
                dragFrom = e.getY();
                dragScroll = scrollUp;
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                dragFrom = -1;
            }

            @Override
            public void mouseDragged(MouseEvent e) {
                if (dragFrom >= 0) {
                    setScroll(dragScroll + (e.getY() - dragFrom));
                }
            }

            @Override
            public void mouseMoved(MouseEvent e) {
                setHover(nodeAt(e.getPoint()));
            }

            @Override
            public void mouseExited(MouseEvent e) {
                setHover(null);
            }
        };
        // The screen takes every click while it's shown, so nothing underneath reacts.
        addMouseListener(m);
        addMouseMotionListener(m);
        addMouseWheelListener(e -> {
            setScroll(scrollUp - (int) Math.round(e.getPreciseWheelRotation() * Theme.px(48)));
            setHover(nodeAt(e.getPoint()));
        });
    }

    /**
     * Shows the map.
     *
     * @param map     the act's map
     * @param current the node the player is on ("" = start of the act)
     * @param visited nodes already passed on this map (the path drawn solid)
     * @param labels  what to show about a node's enemy
     * @param onPick  called with the node the player clicks (one of the lit ones); null = look only
     */
    public void show(ActMap map, String current, List<String> visited, Function<ActMap.Node, NodeLabel> labels,
                     Consumer<ActMap.Node> onPick) {
        this.map = map;
        this.current = current == null ? "" : current;
        this.visited = new HashSet<>(visited == null ? List.of() : visited);
        if (!this.current.isEmpty()) {
            this.visited.add(this.current);
        }
        this.labels = labels == null ? n -> NodeLabel.NONE : labels;
        this.onPick = onPick == null ? n -> { } : onPick;
        Set<String> r = new HashSet<>();
        if (onPick != null) {
            map.choices(this.current).forEach(n -> r.add(n.id()));
        }
        reachable = r;
        hover = null;
        scrollPlaced = false;
        setVisible(true);
        doLayout();
        repaint();
    }

    public ActMap map() {
        return map;
    }

    /** Ids of the nodes that can be picked now. */
    public Set<String> reachable() {
        return Set.copyOf(reachable);
    }

    /** Where a node is drawn (its center), for tests; null if not on the map. */
    public Point center(String id) {
        return centers.get(id);
    }

    /** Picks a lit node, as a click would (tests). */
    public void pick(String id) {
        if (!reachable.contains(id)) {
            return;
        }
        ActMap.Node n = map.node(id);
        setVisible(false);
        onPick.accept(n);
    }

    /** Scrolls so this floor is in view (tests and screenshots). */
    public void scrollToFloor(int floor) {
        setScroll(scrollFor(floor));
    }

    private void setHover(String id) {
        if (id == null ? hover != null : !id.equals(hover)) {
            hover = id;
            repaint();
        }
        setCursor(java.awt.Cursor.getPredefinedCursor(id != null && reachable.contains(id)
            ? java.awt.Cursor.HAND_CURSOR : java.awt.Cursor.DEFAULT_CURSOR));
    }

    private String nodeAt(Point p) {
        if (!viewport.contains(p)) {
            return null;
        }
        String best = null;
        double bestD = Double.MAX_VALUE;
        for (Map.Entry<String, Point> e : centers.entrySet()) {
            double r = diameter(map.node(e.getKey())) / 2.0 + Theme.px(6);
            double d = e.getValue().distance(p);
            if (d <= r && d < bestD) {
                best = e.getKey();
                bestD = d;
            }
        }
        return best;
    }

    // ------------------------------------------------------------------ layout

    private int headerH() {
        return Theme.px(58);
    }

    private int legendH() {
        return Theme.px(30);
    }

    private int bottomMargin() {
        return Theme.px(36);
    }

    private int topMargin() {
        return Theme.px(70);
    }

    private int contentH() {
        return map == null ? 0 : topMargin() + map.floors() * Theme.px(ROW_H) + bottomMargin();
    }

    private int maxScroll() {
        return Math.max(0, contentH() - viewport.height);
    }

    private void setScroll(int s) {
        int v = Math.max(0, Math.min(maxScroll(), s));
        if (v != scrollUp) {
            scrollUp = v;
            placeNodes();
            repaint();
        }
    }

    /** The scroll that puts this floor about two thirds down the view. */
    private int scrollFor(int floor) {
        // Scrolling moves the content down one for one, so this is the distance still to go.
        return viewport.y + viewport.height * 2 / 3 - floorY(floor, 0);
    }

    /** The y of a floor's nodes at this scroll (boss: floors + 1). */
    private int floorY(int floor, int scroll) {
        int contentTop = contentH() <= viewport.height ? viewport.y + (viewport.height - contentH()) / 2
            : viewport.y + viewport.height - contentH() + scroll;
        return contentTop + contentH() - bottomMargin() - (floor - 1) * Theme.px(ROW_H);
    }

    @Override
    public void doLayout() {
        int w = Math.min(getWidth() - 2 * Theme.px(12), Theme.px(PANEL_W));
        panel = new Rectangle((getWidth() - w) / 2, Theme.px(8), w, Math.max(0, getHeight() - Theme.px(16)));
        viewport = new Rectangle(panel.x + Theme.px(4), panel.y + headerH(), panel.width - Theme.px(8),
            Math.max(0, panel.height - headerH() - legendH() - Theme.px(8)));
        if (map == null) {
            return;
        }
        if (!scrollPlaced && viewport.height > 0) {
            List<ActMap.Node> next = map.choices(current);
            ActMap.Node at = map.node(current);
            int floor = !next.isEmpty() ? next.get(0).floor() : at != null ? at.floor() : 1;
            scrollUp = Math.max(0, Math.min(maxScroll(), scrollFor(floor)));
            scrollPlaced = true;
        }
        scrollUp = Math.max(0, Math.min(maxScroll(), scrollUp));
        placeNodes();
    }

    private void placeNodes() {
        centers.clear();
        if (map == null) {
            return;
        }
        int mx = Theme.px(80);
        double sx = map.columns() <= 1 ? 0 : (viewport.width - 2.0 * mx) / (map.columns() - 1);
        for (ActMap.Node n : map.nodes()) {
            int y = floorY(n.floor(), scrollUp);
            int x;
            if (n.kind() == ActMap.Kind.BOSS) {
                x = viewport.x + viewport.width / 2;
                y -= Theme.px(18);
            } else {
                // A little fixed wobble (from the id) so the grid looks drawn, not ruled.
                int h = n.id().hashCode();
                x = (int) Math.round(viewport.x + mx + n.column() * sx) + Theme.px(((h & 0xff) % 21) - 10);
                y += Theme.px((((h >>> 8) & 0xff) % 13) - 6);
            }
            centers.put(n.id(), new Point(x, y));
        }
    }

    private int diameter(ActMap.Node n) {
        return Theme.px(n != null && n.kind() == ActMap.Kind.BOSS ? BOSS_D : NODE_D);
    }

    // ------------------------------------------------------------------ painting

    @Override
    protected void paintComponent(java.awt.Graphics g0) {
        Graphics2D g = (Graphics2D) g0.create();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        Skin.paint(g, "map.backdrop", 0, 0, getWidth(), getHeight());
        Skin.paint(g, "map", panel.x, panel.y, panel.width, panel.height);
        if (map == null) {
            g.dispose();
            return;
        }
        paintHeader(g);
        Graphics2D v = (Graphics2D) g.create();
        v.clip(viewport);
        paintEdges(v);
        for (ActMap.Node n : map.nodes()) {
            paintNode(v, n);
        }
        if (hover != null) {
            paintTooltip(v, map.node(hover));
        }
        v.dispose();
        paintScrollHints(g);
        paintLegend(g);
        g.dispose();
    }

    private void paintHeader(Graphics2D g) {
        String plane = map.plane().isEmpty() ? "" : " · " + Character.toUpperCase(map.plane().charAt(0)) + map.plane().substring(1);
        String title = "Act " + map.act() + plane;
        g.setFont(Theme.font(Theme.FontRole.HEADING, Font.BOLD, 22));
        FontMetrics fm = g.getFontMetrics();
        g.setColor(Skin.text("map", Theme.ACCENT));
        int ty = panel.y + Theme.px(10) + fm.getAscent();
        g.drawString(title, panel.x + (panel.width - fm.stringWidth(title)) / 2, ty);
        String sub = reachable.isEmpty() ? "The act's map" : current.isEmpty()
            ? "Choose where to start - scroll to see the whole act"
            : "Choose where to go next - scroll to see the whole act";
        g.setFont(Theme.font(Font.PLAIN, 12));
        FontMetrics sm = g.getFontMetrics();
        g.setColor(Theme.TEXT_DIM);
        g.drawString(sub, panel.x + (panel.width - sm.stringWidth(sub)) / 2, ty + sm.getHeight());
    }

    private boolean taken(String from, String to) {
        return visited.contains(from) && visited.contains(to);
    }

    private void paintEdges(Graphics2D g) {
        float base = Math.max(1.5f, Theme.px(2));
        Stroke dashed = new BasicStroke(base, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 1f,
            new float[] {Theme.px(2), Theme.px(7)}, 0f);
        Stroke open = new BasicStroke(base * 1.3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 1f,
            new float[] {Theme.px(6), Theme.px(5)}, 0f);
        Stroke solid = new BasicStroke(base * 1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND);
        for (ActMap.Node n : map.nodes()) {
            Point a = centers.get(n.id());
            for (String to : n.next()) {
                Point b = centers.get(to);
                if (a == null || b == null) {
                    continue;
                }
                boolean isTaken = taken(n.id(), to);
                boolean isOpen = n.id().equals(current) && reachable.contains(to);
                g.setColor(isTaken ? Theme.MAP_PATH_TAKEN : isOpen ? Theme.ACCENT : Theme.MAP_PATH);
                g.setStroke(isTaken ? solid : isOpen ? open : dashed);
                // From edge to edge of the two nodes, not center to center.
                double dx = b.x - a.x;
                double dy = b.y - a.y;
                double len = Math.max(1, Math.hypot(dx, dy));
                double ra = diameter(n) / 2.0 + Theme.px(4);
                double rb = diameter(map.node(to)) / 2.0 + Theme.px(4);
                g.drawLine((int) (a.x + dx * ra / len), (int) (a.y + dy * ra / len),
                    (int) (b.x - dx * rb / len), (int) (b.y - dy * rb / len));
            }
        }
    }

    private void paintNode(Graphics2D g, ActMap.Node n) {
        Point c = centers.get(n.id());
        if (c == null) {
            return;
        }
        int d = diameter(n);
        boolean isReachable = reachable.contains(n.id());
        boolean isHover = n.id().equals(hover);
        boolean isCurrent = n.id().equals(current);
        boolean isVisited = visited.contains(n.id());
        // Nodes below the current floor that weren't taken: out of reach for good.
        ActMap.Node at = map.node(current);
        boolean passed = !isVisited && at != null && n.floor() <= at.floor();
        if (isReachable && isHover) {
            d += Theme.px(6);
        }
        String element = isCurrent ? "map.node.current" : isReachable && isHover ? "map.node.hover"
            : isReachable ? "map.node.reachable" : isVisited ? "map.node.visited" : "map.node";
        Graphics2D ng = (Graphics2D) g.create();
        if (passed) {
            ng.setComposite(java.awt.AlphaComposite.SrcOver.derive(0.4f));
        }
        int x = c.x - d / 2;
        int y = c.y - d / 2;
        if (isReachable) {
            // A soft glow around the nodes you can go to.
            ng.setColor(new Color(Theme.ACCENT.getRed(), Theme.ACCENT.getGreen(), Theme.ACCENT.getBlue(), 60));
            int gw = Theme.px(7);
            ng.fill(new Ellipse2D.Double(x - gw, y - gw, d + 2 * gw, d + 2 * gw));
        }
        Skin.paint(ng, element, x, y, d, d);
        NodeLabel label = labels.apply(n);
        if (n.kind().isFight() && label != null && label.colors() != null && !label.colors().isEmpty()) {
            colourRing(ng, label.colors(), x, y, d);
        }
        BufferedImage pic = Skin.icon("map." + n.kind().key());
        int s = (int) (d * 0.66);
        if (pic != null) {
            ng.drawImage(pic, c.x - s / 2, c.y - s / 2, s, s, null);
        } else {
            symbol(ng, n.kind(), c.x, c.y, d * 0.30, Skin.fill(element));
        }
        if (isVisited && !isCurrent) {
            ng.setColor(new Color(0, 0, 0, 80));
            ng.fill(new Ellipse2D.Double(x, y, d, d));
        }
        if (isCurrent) {
            pin(ng, c.x, y - Theme.px(4));
        }
        if ((n.kind() == ActMap.Kind.ELITE || n.kind() == ActMap.Kind.BOSS) && label != null && label.name() != null) {
            ng.setFont(Theme.font(Font.BOLD, n.kind() == ActMap.Kind.BOSS ? 12 : 10));
            FontMetrics fm = ng.getFontMetrics();
            int ty = y + d + Theme.px(4) + fm.getAscent();
            outlined(ng, label.name(), labelX(c.x, fm.stringWidth(label.name())), ty, Theme.TEXT);
            if (label.trait() != null && !label.trait().isEmpty()) {
                ng.setFont(Theme.font(Font.ITALIC, 9));
                FontMetrics tm = ng.getFontMetrics();
                outlined(ng, label.trait(), labelX(c.x, tm.stringWidth(label.trait())), ty + tm.getHeight(), Theme.TEXT_DIM);
            }
        }
        ng.dispose();
    }

    /** Left edge of a label centered under a node, kept inside the map. */
    private int labelX(int cx, int w) {
        int m = Theme.px(6);
        return Math.max(viewport.x + m, Math.min(cx - w / 2, viewport.x + viewport.width - m - w));
    }

    /** Text with a dark edge, readable over paths. */
    private static void outlined(Graphics2D g, String s, int x, int y, Color color) {
        g.setColor(new Color(0, 0, 0, 170));
        g.drawString(s, x + 1, y + 1);
        g.setColor(color);
        g.drawString(s, x, y);
    }

    /** The enemy's colours as a ring around the node, one segment per colour. */
    private static void colourRing(Graphics2D g, String colors, int x, int y, int d) {
        List<Color> cs = new ArrayList<>();
        for (char ch : colors.toUpperCase(Locale.ROOT).toCharArray()) {
            Color c = mana(ch);
            if (c != null) {
                cs.add(c);
            }
        }
        if (cs.isEmpty()) {
            return;
        }
        float w = Math.max(2f, Theme.px(3.5));
        double r = d / 2.0 + w / 2 + Theme.px(1);
        double cx = x + d / 2.0;
        double cy = y + d / 2.0;
        Graphics2D rg = (Graphics2D) g.create();
        rg.setStroke(new BasicStroke(w, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND));
        double each = 360.0 / cs.size();
        for (int i = 0; i < cs.size(); i++) {
            rg.setColor(cs.get(i));
            rg.draw(new Arc2D.Double(cx - r, cy - r, 2 * r, 2 * r, 90 - i * each, -each + (cs.size() > 1 ? 6 : 0), Arc2D.OPEN));
        }
        rg.dispose();
    }

    /** Colour for a mana letter (W U B R G, C = colourless). */
    public static Color mana(char c) {
        return switch (c) {
            case 'W' -> new Color(0xF2E8C4);
            case 'U' -> new Color(0x3D8BD9);
            case 'B' -> new Color(0x8A7A96);
            case 'R' -> new Color(0xD9473A);
            case 'G' -> new Color(0x3C9A5B);
            case 'C' -> new Color(0xA0A4AA);
            default -> null;
        };
    }

    /** A small marker above the node you're on. */
    private static void pin(Graphics2D g, int cx, int bottom) {
        int s = Theme.px(9);
        GeneralPath p = new GeneralPath();
        p.moveTo(cx, bottom);
        p.lineTo(cx - s, bottom - s * 1.4);
        p.lineTo(cx + s, bottom - s * 1.4);
        p.closePath();
        g.setColor(Theme.ACCENT);
        g.fill(p);
        g.setColor(new Color(0, 0, 0, 150));
        g.setStroke(new BasicStroke(1f));
        g.draw(p);
    }

    /** The drawn symbol for a kind of node (used when the theme has no picture). */
    static void symbol(Graphics2D g0, ActMap.Kind kind, int cx, int cy, double s, Color behind) {
        Graphics2D g = (Graphics2D) g0.create();
        Color ink = switch (kind) {
            case FIGHT -> Theme.TEXT;
            case ELITE, BOSS -> Theme.ENEMY;
            case REST -> new Color(0xF0A13A);
            case MARKET -> Theme.GOLD;
            case EVENT -> new Color(0x8FB8E8);
            case TREASURE -> Theme.ACCENT;
        };
        Color hole = behind == null ? Theme.PANEL : new Color(behind.getRGB());
        float w = (float) Math.max(1.5, s * 0.22);
        g.setStroke(new BasicStroke(w, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(ink);
        switch (kind) {
            case FIGHT -> {
                // Crossed swords.
                for (int sign : new int[] {1, -1}) {
                    g.drawLine((int) (cx - s * sign), (int) (cy - s), (int) (cx + s * 0.7 * sign), (int) (cy + s * 0.7));
                    g.drawLine((int) (cx + s * 0.35 * sign), (int) (cy + s * 0.75), (int) (cx + s * 0.95 * sign), (int) (cy + s * 0.15));
                }
            }
            case ELITE -> {
                // Horned skull.
                g.fill(new Ellipse2D.Double(cx - s * 0.7, cy - s * 0.75, s * 1.4, s * 1.25));
                g.fill(new RoundRectangle2D.Double(cx - s * 0.45, cy + s * 0.2, s * 0.9, s * 0.65, s * 0.2, s * 0.2));
                for (int sign : new int[] {1, -1}) {
                    GeneralPath horn = new GeneralPath();
                    horn.moveTo(cx + s * 0.45 * sign, cy - s * 0.55);
                    horn.quadTo(cx + s * 1.15 * sign, cy - s * 0.75, cx + s * 1.05 * sign, cy - s * 1.25);
                    horn.quadTo(cx + s * 0.85 * sign, cy - s * 0.85, cx + s * 0.25 * sign, cy - s * 0.7);
                    horn.closePath();
                    g.fill(horn);
                }
                g.setColor(hole);
                g.fill(new Ellipse2D.Double(cx - s * 0.48, cy - s * 0.3, s * 0.36, s * 0.36));
                g.fill(new Ellipse2D.Double(cx + s * 0.12, cy - s * 0.3, s * 0.36, s * 0.36));
            }
            case REST -> {
                // Campfire: two logs and a flame.
                g.setColor(new Color(0x9A6A3C));
                g.drawLine((int) (cx - s), (int) (cy + s * 0.9), (int) (cx + s), (int) (cy + s * 0.45));
                g.drawLine((int) (cx + s), (int) (cy + s * 0.9), (int) (cx - s), (int) (cy + s * 0.45));
                g.setColor(ink);
                GeneralPath f = new GeneralPath();
                f.moveTo(cx, cy - s * 1.1);
                f.quadTo(cx + s * 0.85, cy - s * 0.1, cx + s * 0.45, cy + s * 0.55);
                f.lineTo(cx - s * 0.45, cy + s * 0.55);
                f.quadTo(cx - s * 0.85, cy - s * 0.1, cx, cy - s * 1.1);
                g.fill(f);
            }
            case MARKET -> {
                // A coin pouch.
                GeneralPath bag = new GeneralPath();
                bag.moveTo(cx - s * 0.35, cy - s * 0.6);
                bag.lineTo(cx + s * 0.35, cy - s * 0.6);
                bag.quadTo(cx + s * 1.1, cy + s * 0.1, cx + s * 0.7, cy + s * 0.95);
                bag.lineTo(cx - s * 0.7, cy + s * 0.95);
                bag.quadTo(cx - s * 1.1, cy + s * 0.1, cx - s * 0.35, cy - s * 0.6);
                g.fill(bag);
                g.drawLine((int) (cx - s * 0.5), (int) (cy - s * 0.95), (int) (cx + s * 0.5), (int) (cy - s * 0.95));
                g.setColor(hole);
                g.setFont(Theme.font(Theme.FontRole.NUMBERS, Font.BOLD, 1).deriveFont((float) (s * 1.1)));
                FontMetrics fm = g.getFontMetrics();
                g.drawString("G", cx - fm.stringWidth("G") / 2, (int) (cy + s * 0.25 + fm.getAscent() / 2.8));
            }
            case EVENT -> {
                g.setFont(Theme.font(Theme.FontRole.HEADING, Font.BOLD, 1).deriveFont((float) (s * 2.4)));
                FontMetrics fm = g.getFontMetrics();
                g.drawString("?", cx - fm.stringWidth("?") / 2, cy + fm.getAscent() / 2 - (int) (s * 0.25));
            }
            case TREASURE -> {
                // A chest.
                Shape lid = new Arc2D.Double(cx - s, cy - s * 0.95, s * 2, s * 1.1, 0, 180, Arc2D.CHORD);
                g.fill(lid);
                g.fill(new Rectangle((int) (cx - s), (int) (cy - s * 0.3), (int) (s * 2), (int) (s * 1.15)));
                g.setColor(hole);
                g.drawLine((int) (cx - s), (int) (cy - s * 0.3), (int) (cx + s), (int) (cy - s * 0.3));
                g.fill(new Rectangle((int) (cx - s * 0.18), (int) (cy - s * 0.45), (int) (s * 0.36), (int) (s * 0.45)));
            }
            case BOSS -> {
                // A crown.
                GeneralPath crown = new GeneralPath();
                crown.moveTo(cx - s, cy + s * 0.6);
                crown.lineTo(cx - s, cy - s * 0.6);
                crown.lineTo(cx - s * 0.5, cy);
                crown.lineTo(cx, cy - s * 0.9);
                crown.lineTo(cx + s * 0.5, cy);
                crown.lineTo(cx + s, cy - s * 0.6);
                crown.lineTo(cx + s, cy + s * 0.6);
                crown.closePath();
                g.fill(crown);
            }
        }
        g.dispose();
    }

    private void paintTooltip(Graphics2D g, ActMap.Node n) {
        Point c = centers.get(n.id());
        if (c == null) {
            return;
        }
        NodeLabel label = labels.apply(n);
        List<String> lines = new ArrayList<>();
        lines.add(n.kind().label() + (n.kind() == ActMap.Kind.BOSS ? "" : " - floor " + n.floor()));
        if (label != null && label.name() != null) {
            lines.add(label.name() + (label.colors() == null || label.colors().isEmpty() ? "" : " (" + colourNames(label.colors()) + ")"));
        }
        if (label != null && label.trait() != null && !label.trait().isEmpty()) {
            lines.add(label.trait());
        }
        if (reachable.contains(n.id())) {
            lines.add("Click to go here");
        }
        Font bold = Theme.font(Font.BOLD, 12);
        Font plain = Theme.font(Font.PLAIN, 11);
        FontMetrics bm = g.getFontMetrics(bold);
        FontMetrics pm = g.getFontMetrics(plain);
        int w = 0;
        for (int i = 0; i < lines.size(); i++) {
            w = Math.max(w, (i == 0 ? bm : pm).stringWidth(lines.get(i)));
        }
        int pad = Theme.px(8);
        int h = bm.getHeight() + (lines.size() - 1) * pm.getHeight() + 2 * pad;
        w += 2 * pad;
        int d = diameter(n);
        int x = c.x + d / 2 + Theme.px(10);
        if (x + w > viewport.x + viewport.width) {
            x = c.x - d / 2 - Theme.px(10) - w;
        }
        int y = Math.max(viewport.y + Theme.px(4), Math.min(c.y - h / 2, viewport.y + viewport.height - h - Theme.px(4)));
        Skin.paint(g, "map.tooltip", x, y, w, h);
        int ty = y + pad + bm.getAscent();
        g.setFont(bold);
        g.setColor(Skin.text("map.tooltip", Theme.TEXT));
        g.drawString(lines.get(0), x + pad, ty);
        g.setFont(plain);
        for (int i = 1; i < lines.size(); i++) {
            ty += pm.getHeight();
            boolean hint = i == lines.size() - 1 && reachable.contains(n.id());
            g.setColor(hint ? Theme.ACCENT : Theme.TEXT_DIM);
            g.drawString(lines.get(i), x + pad, ty);
        }
    }

    private static String colourNames(String colors) {
        List<String> out = new ArrayList<>();
        for (char ch : colors.toUpperCase(Locale.ROOT).toCharArray()) {
            switch (ch) {
                case 'W' -> out.add("white");
                case 'U' -> out.add("blue");
                case 'B' -> out.add("black");
                case 'R' -> out.add("red");
                case 'G' -> out.add("green");
                case 'C' -> out.add("colourless");
                default -> { }
            }
        }
        return String.join(", ", out);
    }

    /** Arrows at the top / bottom edge when there's more map that way. */
    private void paintScrollHints(Graphics2D g) {
        g.setColor(new Color(Theme.TEXT_DIM.getRed(), Theme.TEXT_DIM.getGreen(), Theme.TEXT_DIM.getBlue(), 160));
        int s = Theme.px(7);
        int cx = viewport.x + viewport.width - Theme.px(18);
        if (scrollUp < maxScroll()) {
            int y = viewport.y + Theme.px(6);
            g.fillPolygon(new int[] {cx - s, cx + s, cx}, new int[] {y + s, y + s, y}, 3);
        }
        if (scrollUp > 0) {
            int y = viewport.y + viewport.height - Theme.px(6);
            g.fillPolygon(new int[] {cx - s, cx + s, cx}, new int[] {y - s, y - s, y}, 3);
        }
    }

    private void paintLegend(Graphics2D g) {
        ActMap.Kind[] kinds = {ActMap.Kind.FIGHT, ActMap.Kind.ELITE, ActMap.Kind.EVENT, ActMap.Kind.MARKET,
            ActMap.Kind.REST, ActMap.Kind.TREASURE, ActMap.Kind.BOSS};
        g.setFont(Theme.font(Font.PLAIN, 11));
        FontMetrics fm = g.getFontMetrics();
        int d = Theme.px(20);
        int gap = Theme.px(14);
        int total = 0;
        for (ActMap.Kind k : kinds) {
            total += d + Theme.px(5) + fm.stringWidth(k.label()) + gap;
        }
        total -= gap;
        int x = panel.x + (panel.width - total) / 2;
        int y = panel.y + panel.height - legendH() - Theme.px(2) + (legendH() - d) / 2;
        for (ActMap.Kind k : kinds) {
            Skin.paint(g, "map.node", x, y, d, d);
            BufferedImage pic = Skin.icon("map." + k.key());
            int s = (int) (d * 0.7);
            if (pic != null) {
                g.drawImage(pic, x + (d - s) / 2, y + (d - s) / 2, s, s, null);
            } else {
                symbol(g, k, x + d / 2, y + d / 2, d * 0.30, Skin.fill("map.node"));
            }
            g.setColor(Theme.TEXT_DIM);
            g.drawString(k.label(), x + d + Theme.px(5), y + (d + fm.getAscent() - fm.getDescent()) / 2);
            x += d + Theme.px(5) + fm.stringWidth(k.label()) + gap;
        }
    }
}
