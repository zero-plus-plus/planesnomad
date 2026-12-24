package com.planesnomad.gui.ui;

import com.planesnomad.gui.model.MatchSnapshot;
import com.planesnomad.gui.model.RelicSnapshot;
import com.planesnomad.gui.model.RelicSnapshot.Kind;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Insets;
import java.util.ArrayList;
import java.util.List;

/**
 * The persistent top bar: relics, consumable slots and the run's grit, gold and floor on the
 * left (meant to stay on non-combat screens too), match status and viewer controls on the right,
 * and a small collapse button in the corner.
 *
 * Theme: colors {@code color.grit}, {@code color.gold}; optional pictures {@code icon.topbar.grit},
 * {@code icon.topbar.gold} shown before the numbers.
 */
public final class TopBar extends JPanel {

    /** Viewer controls for the AI-vs-AI test (the human-vs-AI match will replace these). */
    public interface Controls {
        void setPaused(boolean paused);
        void step();
        void setSpeed(double speed);
        void setRevealEnemyHand(boolean reveal);
        void newMatch();
    }

    /** Consumable slots shown without a run (a test match); in a run, {@link RunInfo#consumableSlots}. */
    public static final int CONSUMABLE_SLOTS = 3;

    /**
     * The run's numbers shown in the bar (from the run, not the match).
     *
     * @param grit  grit left
     * @param gold  gold
     * @param act   act
     * @param floor floor in the act
     * @param items the run's relics and consumables to show instead of the match's (between fights,
     *              e.g. right after taking a relic reward); null = the match's, with their states
     * @param consumableSlots how many consumable slots the run has (relics can change it)
     */
    public record RunInfo(int grit, int gold, int act, int floor, List<RelicSnapshot> items, int consumableSlots) {
        /** With the usual number of consumable slots. */
        public RunInfo(int grit, int gold, int act, int floor, List<RelicSnapshot> items) {
            this(grit, gold, act, floor, items, CONSUMABLE_SLOTS);
        }
    }
    private static final String[] SPEEDS = {"0.5x", "1x", "2x", "4x", "8x"};

    private final JPanel content = new JPanel(new BorderLayout());
    private final JPanel relicRow = row();
    private final List<RelicIcon> consumableSlots = new ArrayList<>();
    private final JPanel slots = row();
    private final JLabel grit = new JLabel();
    private final JLabel gold = new JLabel();
    private final JLabel floor = new JLabel();
    private final JLabel status = new JLabel();
    private final JButton pause = new com.planesnomad.gui.ui.theme.SkinButton("Pause");
    private final JButton step = new com.planesnomad.gui.ui.theme.SkinButton("Step");
    private final JComboBox<String> speed = new JComboBox<>(SPEEDS);
    private final JCheckBox revealHand = new JCheckBox("Show enemy hand");
    private final JButton newMatch = new com.planesnomad.gui.ui.theme.SkinButton("New match");
    private final JButton collapse = new JButton();
    private boolean collapsed;
    private Runnable onCollapseChanged = () -> { };

    public TopBar(Controls controls) {
        super(new BorderLayout());
        setOpaque(true);
        content.setOpaque(false);

        JPanel left = row();
        left.add(relicRow);
        left.add(Box.createHorizontalStrut(Theme.px(16)));
        setSlotCount(CONSUMABLE_SLOTS);
        left.add(slots);
        left.add(Box.createHorizontalStrut(Theme.px(16)));
        left.add(grit);
        left.add(Box.createHorizontalStrut(Theme.px(12)));
        left.add(gold);
        left.add(Box.createHorizontalStrut(Theme.px(12)));
        left.add(floor);

        JPanel right = row();
        // The status text takes the space left and shortens ("…", full text as tooltip) when
        // space is short, so the buttons always stay visible.
        right.add(Box.createHorizontalGlue());
        status.setMinimumSize(new Dimension(Theme.px(60), 1));
        right.add(status);
        right.add(Box.createHorizontalStrut(Theme.px(12)));
        for (JComponent c : new JComponent[] {pause, step, speed, revealHand, newMatch}) {
            right.add(c);
        }
        speed.setSelectedItem("1x");
        step.setEnabled(false);
        newMatch.setEnabled(false);
        revealHand.setOpaque(false);
        revealHand.setToolTipText("Test option: show the enemy's hand face up");

        pause.addActionListener(e -> {
            boolean nowPaused = pause.getText().equals("Pause");
            pause.setText(nowPaused ? "Play" : "Pause");
            step.setEnabled(nowPaused);
            controls.setPaused(nowPaused);
        });
        step.addActionListener(e -> controls.step());
        speed.addActionListener(e -> controls.setSpeed(
            Double.parseDouble(((String) speed.getSelectedItem()).replace("x", ""))));
        revealHand.addActionListener(e -> controls.setRevealEnemyHand(revealHand.isSelected()));
        newMatch.addActionListener(e -> controls.newMatch());

        content.add(left, BorderLayout.WEST);
        content.add(right, BorderLayout.CENTER);

        // Small, out-of-the-way collapse button in the top-right corner.
        // The arrow is drawn, not a text character: some fonts (e.g. on Windows) lack the triangles.
        collapse.setToolTipText("Collapse / expand the top bar");
        collapse.setFocusable(false);
        collapse.setBorderPainted(false);
        collapse.setContentAreaFilled(false);
        collapse.setRolloverEnabled(true);
        collapse.setMargin(new Insets(0, 0, 0, 0));
        collapse.setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR));
        collapse.addActionListener(e -> setCollapsed(!collapsed));
        JPanel corner = new JPanel(new BorderLayout());
        corner.setOpaque(false);
        corner.add(collapse, BorderLayout.NORTH);

        add(content, BorderLayout.CENTER);
        add(corner, BorderLayout.EAST);
        applyFonts();
    }

    @Override
    protected void paintComponent(java.awt.Graphics g) {
        com.planesnomad.gui.ui.theme.Skin.paint((java.awt.Graphics2D) g, "topbar", 0, 0, getWidth(), getHeight());
    }

    /** Shows this many consumable slots (empty ones as dashed outlines). */
    private void setSlotCount(int n) {
        if (n == consumableSlots.size()) {
            return;
        }
        while (consumableSlots.size() < n) {
            RelicIcon slot = new RelicIcon(true);
            slot.setRelic(null);
            slot.setOnClick(relicClick);
            consumableSlots.add(slot);
            slots.add(slot);
        }
        while (consumableSlots.size() > n) {
            slots.remove(consumableSlots.remove(consumableSlots.size() - 1));
        }
        slots.revalidate();
        slots.repaint();
    }

    /** Left-click on a relic or consumable (while a person plays): receives its name. */
    private java.util.function.Consumer<String> relicClick;

    public void setRelicClick(java.util.function.Consumer<String> click) {
        relicClick = click;
        for (java.awt.Component c : relicRow.getComponents()) {
            if (c instanceof RelicIcon icon) {
                icon.setOnClick(click);
            }
        }
        consumableSlots.forEach(s -> s.setOnClick(click));
    }

    public void onCollapseChanged(Runnable r) {
        onCollapseChanged = r;
    }

    public void setCollapsed(boolean value) {
        collapsed = value;
        content.setVisible(!collapsed);
        applyFonts();   // the arrow icon flips
        revalidate();
        onCollapseChanged.run();
    }

    public boolean isCollapsed() {
        return collapsed;
    }

    public void applyFonts() {
        int pad = Theme.px(4);
        setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(0, 0, 1, 0, Theme.PANEL_EDGE),
            BorderFactory.createEmptyBorder(pad, Theme.px(8), pad, Theme.px(4))));
        grit.setFont(Theme.font(Font.BOLD, 14));
        grit.setForeground(Theme.GRIT);
        grit.setIcon(themeIcon("topbar.grit"));
        gold.setFont(Theme.font(Font.BOLD, 14));
        gold.setForeground(Theme.GOLD);
        gold.setIcon(themeIcon("topbar.gold"));
        floor.setFont(Theme.font(Font.PLAIN, 12));
        floor.setForeground(Theme.TEXT_DIM);
        status.setFont(Theme.font(Font.BOLD, 13));
        status.setForeground(Theme.TEXT);
        for (JComponent c : new JComponent[] {pause, step, speed, revealHand, newMatch}) {
            c.setFont(Theme.font(Font.PLAIN, 11));
        }
        revealHand.setForeground(Theme.TEXT_DIM);
        speed.setBackground(com.planesnomad.gui.ui.theme.Skin.fill("button"));
        speed.setForeground(com.planesnomad.gui.ui.theme.Skin.text("button", Theme.TEXT));
        int arrow = Math.max(22, Theme.px(24));   // click area, never tiny on small windows
        collapse.setIcon(new Arrow(arrow, collapsed, false));
        collapse.setRolloverIcon(new Arrow(arrow, collapsed, true));
        collapse.setPreferredSize(new Dimension(arrow, arrow));
        collapse.setMinimumSize(new Dimension(arrow, arrow));
        for (JComponent c : new JComponent[] {pause, step, speed, revealHand, newMatch}) {
            c.setMaximumSize(null);
            c.setPreferredSize(null);
            Dimension pref = c.getPreferredSize();
            c.setMaximumSize(pref);
            c.setPreferredSize(pref);
        }
    }

    /** A theme's picture for a top-bar number, at text height; null if the theme has none. */
    private static javax.swing.Icon themeIcon(String key) {
        java.awt.image.BufferedImage img = com.planesnomad.gui.ui.theme.Skin.icon(key);
        if (img == null) {
            return null;
        }
        int h = Theme.px(18);
        int w = Math.max(1, img.getWidth() * h / Math.max(1, img.getHeight()));
        return new javax.swing.ImageIcon(img.getScaledInstance(w, h, java.awt.Image.SCALE_SMOOTH));
    }

    /**
     * @param run the run's grit, gold and floor; null when there is no run (a test match): hidden
     */
    /** @param s the match, or null between fights (only the run's part is shown) */
    public void update(MatchSnapshot s, RunInfo run) {
        List<RelicSnapshot> relics = new ArrayList<>();
        List<RelicSnapshot> consumables = new ArrayList<>();
        for (RelicSnapshot r : run != null && run.items() != null ? run.items() : s != null ? s.you().relics() : List.<RelicSnapshot>of()) {
            (r.kind() == Kind.CONSUMABLE ? consumables : relics).add(r);
        }
        relicRow.removeAll();
        if (relics.isEmpty()) {
            JLabel none = new JLabel("No relics");
            none.setFont(Theme.font(Font.ITALIC, 11));
            none.setForeground(Theme.TEXT_DIM);
            relicRow.add(none);
        }
        for (RelicSnapshot r : relics) {
            RelicIcon icon = new RelicIcon(false);
            icon.setRelic(r);
            icon.setOnClick(relicClick);
            relicRow.add(icon);
        }
        setSlotCount(Math.max(run != null ? run.consumableSlots() : CONSUMABLE_SLOTS, consumables.size()));
        for (int i = 0; i < consumableSlots.size(); i++) {
            consumableSlots.get(i).setRelic(i < consumables.size() ? consumables.get(i) : null);
        }
        grit.setVisible(run != null);
        gold.setVisible(run != null);
        floor.setVisible(run != null);
        if (run != null) {
            grit.setText("Grit " + run.grit());
            grit.setToolTipText("Grit left in this run: dropping to half life costs 1 (never the last), losing a fight costs 1;"
                + " at 0 the run ends. Losing to a boss ends it at once.");
            gold.setText("Gold " + run.gold());
            gold.setToolTipText("Gold");
            floor.setText(run.floor() <= 0 ? "Act " + run.act() : "Act " + run.act() + " · Floor " + run.floor());
            floor.setToolTipText("Where the run is");
        }

        String statusText = s == null ? ""
            : s.finished() ? "Turn " + s.turn() + " · " + s.result()
            : "Turn " + s.turn() + " · " + s.activePlayer() + " · " + s.phase();
        if (!statusText.equals(status.getText())) {
            status.setText(statusText);
            status.setToolTipText(statusText);
            status.setPreferredSize(null);   // measure the new text (phase names differ in length)
            revalidate();
        }
        newMatch.setEnabled(s != null && s.finished());
        // Between fights there is no match to pause, step or restart.
        for (JComponent c : new JComponent[] {pause, step, speed, revealHand, newMatch}) {
            c.setVisible(s != null);
        }
        status.setVisible(s != null);
        relicRow.revalidate();
        relicRow.repaint();
    }

    /** A drawn up/down arrow in a faint rounded box (brighter on hover). */
    private static final class Arrow implements javax.swing.Icon {
        private final int size;
        private final boolean down;
        private final boolean hover;

        Arrow(int size, boolean down, boolean hover) {
            this.size = size;
            this.down = down;
            this.hover = hover;
        }

        @Override
        public void paintIcon(java.awt.Component c, java.awt.Graphics g0, int x, int y) {
            // A theme can supply its own pictures: icon.collapse (bar open) / icon.expand (bar closed).
            java.awt.image.BufferedImage custom = com.planesnomad.gui.ui.theme.Skin.icon(down ? "expand" : "collapse");
            if (custom != null) {
                java.awt.Graphics2D gi = (java.awt.Graphics2D) g0.create();
                gi.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                if (hover) {
                    gi.setComposite(java.awt.AlphaComposite.SrcOver);
                } else {
                    gi.setComposite(java.awt.AlphaComposite.getInstance(java.awt.AlphaComposite.SRC_OVER, 0.8f));
                }
                gi.drawImage(custom, x, y, size, size, null);
                gi.dispose();
                return;
            }
            java.awt.Graphics2D g = (java.awt.Graphics2D) g0.create();
            g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
            int arc = size / 3;
            g.setColor(hover ? new java.awt.Color(255, 255, 255, 40) : new java.awt.Color(255, 255, 255, 18));
            g.fillRoundRect(x, y, size - 1, size - 1, arc, arc);
            g.setColor(hover ? Theme.TEXT : Theme.TEXT_DIM);
            g.drawRoundRect(x, y, size - 1, size - 1, arc, arc);
            int w = (int) (size * 0.5);
            int h = (int) (size * 0.28);
            int cx = x + size / 2;
            int cy = y + size / 2;
            java.awt.Polygon tri = down
                ? new java.awt.Polygon(new int[] {cx - w / 2, cx + w / 2, cx}, new int[] {cy - h / 2, cy - h / 2, cy + h / 2}, 3)
                : new java.awt.Polygon(new int[] {cx - w / 2, cx + w / 2, cx}, new int[] {cy + h / 2, cy + h / 2, cy - h / 2}, 3);
            g.fillPolygon(tri);
            g.dispose();
        }

        @Override
        public int getIconWidth() {
            return size;
        }

        @Override
        public int getIconHeight() {
            return size;
        }
    }

    private static JPanel row() {
        JPanel p = new JPanel();
        p.setLayout(new BoxLayout(p, BoxLayout.X_AXIS));
        p.setOpaque(false);
        p.setAlignmentY(CENTER_ALIGNMENT);
        return p;
    }

    @Override
    public Dimension getPreferredSize() {
        Dimension d = super.getPreferredSize();
        // Collapsed: a thin strip, but always tall enough for the whole expand button.
        int strip = collapse.getPreferredSize().height + 2 * Math.max(2, Theme.px(3)) + 1;
        return collapsed ? new Dimension(d.width, strip) : d;
    }
}
