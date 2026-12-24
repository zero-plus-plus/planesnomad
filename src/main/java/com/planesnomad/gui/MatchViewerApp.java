package com.planesnomad.gui;

import com.planesnomad.ForgeEngine;
import com.planesnomad.gui.engine.MatchRunner;
import com.planesnomad.gui.images.CardImages;
import com.planesnomad.gui.images.ImageSetup;
import com.planesnomad.gui.ui.MatchView;
import com.planesnomad.gui.ui.Theme;
import com.planesnomad.gui.ui.TopBar;
import forge.card.CardDb;
import forge.game.Match;

import javax.swing.JCheckBoxMenuItem;
import javax.swing.JFrame;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import javax.swing.SwingUtilities;
import javax.swing.ToolTipManager;
import javax.swing.UIManager;
import java.awt.Dimension;

/**
 * Desktop window that plays an AI-vs-AI test match and shows it on the match screen.
 * The bottom player ("you") gets the example relics and consumable.
 *
 * Run from the repository root:
 *   java -cp "target\classes;<classpath>" com.planesnomad.gui.MatchViewerApp [unlimited|mixed]
 * Card pictures: add -Dplanesnomad.cardImages=<folder> (Forge's picture cache is found by itself).
 * "unlimited" / "mixed" play decks built from printings that match the test pictures
 * (Unlimited only, or Torment + Shadowmoor + Future Sight + Khans of Tarkir).
 * "play" (or "play-unlimited", "play-mixed"): you play the bottom deck yourself against the AI.
 * "run" (or "encounter" alone): the saved run continues (saves/run.json) or a new one starts with
 * the red starter deck: its node starts again, or the act's map is shown. Picking a node saves the
 * run; fights use your deck, relics and consumables from the run, and the reward screen adds to it.
 * "encounter <id>": fight that encounter from data/encounters directly, as part of the run.
 * "boards" shows the stress-test boards instead of a match (e.g. Krenko with 200 goblins),
 * frozen, to try piles and the right-click menu; the "Test boards" menu switches between them.
 */
public final class MatchViewerApp {

    private final CardDb db;
    private final JFrame frame = new JFrame("Planesnomad - match viewer (AI vs AI test)");
    private final MatchView view;
    private MatchRunner runner;
    private boolean paused;
    private double speed = 1.0;
    private String testDecks = "";
    private CardImages images;
    private boolean revealEnemyHand;
    private String currentBoard;
    /** Phase stops and minimum enemy-spell time, kept across matches. */
    private final java.util.Set<String> stops = new java.util.HashSet<>(MatchRunner.defaultStops());
    private long minEnemySpellMs = MatchRunner.DEFAULT_MIN_ENEMY_SPELL_MS;

    private MatchViewerApp(CardDb db) {
        this.db = db;
        this.view = new MatchView(new TopBar.Controls() {
            @Override
            public void setPaused(boolean value) {
                paused = value;
                if (runner != null) runner.setPaused(value);
            }

            @Override
            public void step() {
                if (runner != null) runner.step();
            }

            @Override
            public void setSpeed(double value) {
                speed = value;
                if (runner != null) runner.setSpeed(value);
            }

            @Override
            public void setRevealEnemyHand(boolean value) {
                revealEnemyHand = value;
                if (testDecks.equals("boards")) {
                    showBoard(currentBoard);   // frozen board: rebuild it with the hand face up/down
                } else if (runner != null) {
                    runner.setRevealEnemyHand(value);
                }
            }

            @Override
            public void newMatch() {
                if (testDecks.equals("boards")) {
                    showBoard(currentBoard);   // test boards: rebuild the same board
                } else {
                    startMatch();
                }
            }
        });
    }

    public static void main(String[] args) {
        CardDb db = ForgeEngine.initialize();
        com.planesnomad.gui.ui.Theme.apply(com.planesnomad.gui.ui.theme.ThemePack.fromSystemProperty());
        String which = args.length > 0 ? args[0].toLowerCase() : "";
        if (args.length > 1) {
            startEncounterId = args[1];
            explicitEncounter = true;
        }
        SwingUtilities.invokeLater(() -> {
            MatchViewerApp app = new MatchViewerApp(db);
            app.testDecks = which;
            app.show();
        });
    }

    private void show() {
        try {
            UIManager.setLookAndFeel(UIManager.getCrossPlatformLookAndFeelClassName());
        } catch (Exception ignored) {
            // default look and feel is fine
        }
        ToolTipManager.sharedInstance().setInitialDelay(250);
        images = ImageSetup.create();
        images.addListener(() -> SwingUtilities.invokeLater(view::repaint));
        System.out.println("Card picture folders: " + images.folders());

        frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        frame.setJMenuBar(menu());
        view.setStops(stopsModel, this::syncStopViews);
        frame.setContentPane(view);
        frame.setMinimumSize(new Dimension(1024, 600));
        frame.setSize(Theme.REF_WIDTH, Theme.REF_HEIGHT + 40);
        frame.setLocationRelativeTo(null);
        frame.setVisible(true);
        if (testDecks.equals("boards")) {
            frame.setTitle("Planesnomad - test boards (frozen, no play)");
            java.util.List<String> names = StressTest.boardNames();
            showBoard(names.get(names.size() - 1));
        } else if (testDecks.equals("run") || testDecks.equals("encounter") && !explicitEncounter) {
            continueRun();
        } else {
            startMatch();
        }
    }

    /** Builds a test board off the Swing thread (it takes a moment), then shows it. */
    private void showBoard(String name) {
        currentBoard = name;
        frame.setTitle("Planesnomad - test board: " + name + " (building...)");
        Thread t = new Thread(() -> {
            try {
                var snap = StressTest.board(db, images, name, revealEnemyHand);
                SwingUtilities.invokeLater(() -> {
                    view.update(snap);
                    frame.setTitle("Planesnomad - test board: " + name + " (frozen, no play)");
                });
            } catch (Exception e) {
                e.printStackTrace();
                SwingUtilities.invokeLater(() -> frame.setTitle("Planesnomad - test board failed: " + e));
            }
        }, "test-board");
        t.setDaemon(true);
        t.start();
    }

    private JMenuBar menu() {
        JMenuBar bar = new JMenuBar();
        JMenu settings = new JMenu("Settings");

        JCheckBoxMenuItem hover = new JCheckBoxMenuItem("Card preview next to cursor", true);
        hover.addActionListener(e -> view.setHoverPreview(hover.isSelected()));
        JCheckBoxMenuItem pinned = new JCheckBoxMenuItem("Pinned card preview panel", false);
        pinned.addActionListener(e -> view.setPinnedPreview(pinned.isSelected()));
        JCheckBoxMenuItem collapse = new JCheckBoxMenuItem("Collapse top bar", false);
        collapse.addActionListener(e -> view.topBar().setCollapsed(collapse.isSelected()));
        view.topBar().onCollapseChanged(() -> {
            collapse.setSelected(view.topBar().isCollapsed());
            view.revalidate();
        });

        JCheckBoxMenuItem stackPos = new JCheckBoxMenuItem("Stack pop-up remembers where I move it", false);
        stackPos.addActionListener(e -> view.setRememberStackPosition(stackPos.isSelected()));

        JCheckBoxMenuItem downloads = new JCheckBoxMenuItem("Download missing pictures and art crops from Scryfall",
            images.scryfall() != null && images.scryfall().isEnabled());
        downloads.addActionListener(e -> {
            if (images.scryfall() != null) {
                images.scryfall().setEnabled(downloads.isSelected());
            }
        });

        JCheckBoxMenuItem playmats = new JCheckBoxMenuItem("Playmat backgrounds", true);
        playmats.addActionListener(e -> view.setPlaymats(playmats.isSelected()));

        settings.add(hover);
        settings.add(pinned);
        settings.add(collapse);
        settings.add(stackPos);
        settings.add(playmats);
        JCheckBoxMenuItem lands = new JCheckBoxMenuItem("Stack identical lands beyond 3 per pile", false);
        lands.addActionListener(e -> view.setStackLandsFully(lands.isSelected()));
        settings.add(lands);
        JCheckBoxMenuItem arts = new JCheckBoxMenuItem("Keep different arts of a card in separate piles", false);
        arts.addActionListener(e -> view.setSeparateArts(arts.isSelected()));
        settings.add(arts);
        JCheckBoxMenuItem column = new JCheckBoxMenuItem("Show full game log column (instead of the history bar)",
            !view.isStackColumnCollapsed());
        column.addActionListener(e -> view.setStackColumnCollapsed(!column.isSelected()));
        view.onStackColumnChanged(() -> column.setSelected(!view.isStackColumnCollapsed()));
        settings.add(column);
        settings.add(downloads);
        settings.addSeparator();
        JCheckBoxMenuItem qToggle = new JCheckBoxMenuItem("Q large view: press to open, press again to close (instead of hold)", false);
        qToggle.addActionListener(e -> view.setHoldForLargeView(!qToggle.isSelected()));
        settings.add(qToggle);
        settings.addSeparator();
        JMenuItem hint = new JMenuItem("Large card view: point at a card and hold Q (Esc also closes)");
        hint.setEnabled(false);
        settings.add(hint);
        JMenuItem stackHint = new JMenuItem("Stack details: right-click the stack pop-up or press Tab");
        stackHint.setEnabled(false);
        settings.add(stackHint);
        JMenuItem pileHint = new JMenuItem("Piles of identical cards: right-click to select how many");
        pileHint.setEnabled(false);
        settings.add(pileHint);
        bar.add(settings);
        bar.add(themeMenu());
        if (!testDecks.equals("boards")) {
            bar.add(devMenu());
        }
        bar.add(stopsMenu());
        if (testDecks.equals("boards")) {
            JMenu boards = new JMenu("Test boards");
            for (String name : StressTest.boardNames()) {
                JMenuItem it = new JMenuItem(name);
                it.addActionListener(e -> showBoard(name));
                boards.add(it);
            }
            bar.add(boards);
        }
        return bar;
    }

    /**
     * Theme menu: pick a theme from the themes folder, or reload the current one after its files
     * were edited (F5), so a designer sees changes without restarting.
     */
    private JMenu themeMenu() {
        JMenu menu = new JMenu("Theme");
        javax.swing.ButtonGroup group = new javax.swing.ButtonGroup();
        String current = com.planesnomad.gui.ui.Theme.pack().name();
        for (String name : com.planesnomad.gui.ui.theme.ThemePack.available()) {
            com.planesnomad.gui.ui.theme.ThemePack preview = com.planesnomad.gui.ui.theme.ThemePack.load(name);
            javax.swing.JRadioButtonMenuItem item = new javax.swing.JRadioButtonMenuItem(
                preview.displayName(), name.equals(current));
            item.addActionListener(e -> useTheme(name));
            group.add(item);
            menu.add(item);
        }
        menu.addSeparator();
        JMenuItem reload = new JMenuItem("Reload theme files");
        reload.setAccelerator(javax.swing.KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_F5, 0));
        reload.addActionListener(e -> useTheme(com.planesnomad.gui.ui.Theme.pack().name()));
        menu.add(reload);
        JMenuItem folder = new JMenuItem("Themes folder: " + com.planesnomad.gui.ui.theme.ThemePack.themesRoot().toAbsolutePath().normalize());
        folder.setEnabled(false);
        menu.add(folder);
        return menu;
    }

    /** Loads a theme from its files and redraws the screen; lists any problems found in them. */
    private void useTheme(String name) {
        var theme = com.planesnomad.gui.ui.theme.ThemePack.load(name);
        view.applyTheme(theme);
        frame.getJMenuBar().repaint();
        if (!theme.problems().isEmpty()) {
            javax.swing.JOptionPane.showMessageDialog(frame,
                "Theme '" + theme.displayName() + "' loaded with problems:\n- " + String.join("\n- ", theme.problems()),
                "Theme", javax.swing.JOptionPane.WARNING_MESSAGE);
        }
    }

    private final java.util.Map<String, JCheckBoxMenuItem> stopItems = new java.util.HashMap<>();

    /** Stops as shown on the player panels' phase strips, the board menu and the Stops menu. */
    private final com.planesnomad.gui.ui.PhaseColumn.Stops stopsModel = new com.planesnomad.gui.ui.PhaseColumn.Stops() {
        @Override
        public boolean isStop(boolean yourTurn, forge.game.phase.PhaseType phase) {
            return stops.contains(MatchRunner.stopKey(yourTurn, phase));
        }

        @Override
        public void setStop(boolean yourTurn, forge.game.phase.PhaseType phase, boolean on) {
            String key = MatchRunner.stopKey(yourTurn, phase);
            if (on) stops.add(key); else stops.remove(key);
            if (runner != null) runner.setStop(yourTurn, phase, on);
            syncStopViews();
        }
    };

    /** Keeps the Stops menu's check marks and the phase strips in step. */
    private void syncStopViews() {
        stopItems.forEach((key, item) -> item.setSelected(stops.contains(key)));
        view.repaint();
    }

    /** Forge-style phase stops: play pauses at these phase changes; other phases go by quickly. */
    private JMenu stopsMenu() {
        JMenu menu = new JMenu("Stops");
        forge.game.phase.PhaseType[] phases = {
            forge.game.phase.PhaseType.UPKEEP, forge.game.phase.PhaseType.DRAW, forge.game.phase.PhaseType.MAIN1,
            forge.game.phase.PhaseType.COMBAT_BEGIN, forge.game.phase.PhaseType.COMBAT_DECLARE_ATTACKERS,
            forge.game.phase.PhaseType.COMBAT_DECLARE_BLOCKERS, forge.game.phase.PhaseType.COMBAT_DAMAGE,
            forge.game.phase.PhaseType.COMBAT_END, forge.game.phase.PhaseType.MAIN2,
            forge.game.phase.PhaseType.END_OF_TURN};
        for (boolean yours : new boolean[] {true, false}) {
            JMenu side = new JMenu(yours ? "Your turn" : "Enemy's turn");
            for (forge.game.phase.PhaseType ph : phases) {
                String key = MatchRunner.stopKey(yours, ph);
                JCheckBoxMenuItem item = new JCheckBoxMenuItem(ph.nameForUi, stops.contains(key));
                item.addActionListener(e -> stopsModel.setStop(yours, ph, item.isSelected()));
                side.add(item);
                stopItems.put(key, item);
            }
            menu.add(side);
        }
        menu.addSeparator();
        JMenu minShow = new JMenu("Enemy spells stay visible at least");
        javax.swing.ButtonGroup group = new javax.swing.ButtonGroup();
        for (long ms : new long[] {0, 500, 1000, 1500, 2000, 3000}) {
            javax.swing.JRadioButtonMenuItem it = new javax.swing.JRadioButtonMenuItem(
                ms == 0 ? "No minimum" : (ms / 1000.0 + " s").replace(".0 s", " s"), ms == minEnemySpellMs);
            it.addActionListener(e -> {
                minEnemySpellMs = ms;
                if (runner != null) runner.setMinEnemySpellMs(ms);
            });
            group.add(it);
            minShow.add(it);
        }
        menu.add(minShow);
        menu.addSeparator();
        JMenuItem hint = new JMenuItem("Play pauses at checked phases; others pass quickly");
        hint.setEnabled(false);
        menu.add(hint);
        return menu;
    }

    /** The match to play: set by the start mode, then by the Dev menu's match setup. */
    private com.planesnomad.match.MatchSetup setup;
    private com.planesnomad.match.DeckLibrary decks;

    /** The encounter being fought (barks, rewards), or null for a plain test match. */
    private com.planesnomad.encounter.Encounter encounter;
    /** Encounter files (data/encounters), read once and again from the Dev menu. */
    private com.planesnomad.encounter.EncounterLibrary encounters;
    /** "encounter <id>" on the command line. */
    private static String startEncounterId = com.planesnomad.match.Presets.FIRST_ENCOUNTER;
    /** An encounter was named on the command line: fight it directly (no map). */
    private static boolean explicitEncounter;
    /** Decides when the enemy speaks. */
    private BarkWatcher barks;

    /** Reads the encounter files; problems in them are printed and shown once. */
    private com.planesnomad.encounter.EncounterLibrary encounters() {
        if (encounters == null) {
            encounters = com.planesnomad.encounter.EncounterLibrary.load(db);
            if (!encounters.problems().isEmpty()) {
                System.out.println("Problems in encounter files:\n- " + String.join("\n- ", encounters.problems()));
                javax.swing.JOptionPane.showMessageDialog(frame,
                    "Problems in encounter files (data/encounters):\n- " + String.join("\n- ", encounters.problems()),
                    "Encounter files", javax.swing.JOptionPane.WARNING_MESSAGE);
            }
        }
        return encounters;
    }
    /** The reward screen was shown for the current match (once per match). */
    private boolean rewardsShown;

    /** Starts an encounter as a fight of the run (continuing the saved run or starting one). */
    private void startEncounter(com.planesnomad.encounter.Encounter e) {
        com.planesnomad.match.MatchSetup s = runSetup(e);
        if (s == null) {
            return;
        }
        encounter = e;
        setup = s;
        startMatch();
    }

    // ------------------------------------------------------------------ the run

    /** The run being played (saves/run.json), or null before one is started or continued. */
    private com.planesnomad.run.RunSession run;
    /** True while the current match is a fight of the run (not a test match). */
    private boolean runFight;
    /** Watches the current run fight for lasting changes (null otherwise). */
    private com.planesnomad.run.FightLedger ledger;
    /** The current run fight's end was handled (once per match). */
    private boolean fightHandled;

    /** The saved run, or a new one (starter deck, no relics) if there is none; null if the save can't be read. */
    private com.planesnomad.run.RunSession ensureRun() {
        if (run != null) {
            return run;
        }
        com.planesnomad.run.SaveStore store = com.planesnomad.run.SaveStore.fromSystemProperty();
        try {
            var saved = com.planesnomad.run.RunSession.resume(store);
            if (saved.isPresent()) {
                run = saved.get();
                System.out.println("Run continued from " + store.runFile().toAbsolutePath());
                return run;
            }
        } catch (com.planesnomad.run.SaveStore.SaveException e) {
            javax.swing.JOptionPane.showMessageDialog(frame, e.getMessage()
                + "\n\nThe file was left as it is. Dev menu > Run > New run replaces it.",
                "Saved run", javax.swing.JOptionPane.ERROR_MESSAGE);
            return null;
        }
        return newRun(false);
    }

    /**
     * Starts a new run with the red starter deck (replacing a saved one) and saves it.
     *
     * @param testRelics also the test relics and consumable (for trying them out)
     */
    private com.planesnomad.run.RunSession newRun(boolean testRelics) {
        if (decks == null) {
            decks = new com.planesnomad.match.DeckLibrary(db);
        }
        java.util.List<String> relics = new java.util.ArrayList<>();
        java.util.List<String> consumables = new java.util.ArrayList<>();
        if (testRelics) {
            for (String r : java.util.List.of(com.planesnomad.RelicTest.PASSIVE, com.planesnomad.RelicTest.TRIGGERED,
                    com.planesnomad.RelicTest.ACTIVATED, com.planesnomad.RelicTest.CONSUMABLE, "Keepsake Mint", "Hearty Ration")) {
                (com.planesnomad.run.RunFights.isConsumable(r) ? consumables : relics).add(r);
            }
        }
        com.planesnomad.run.SaveStore store = com.planesnomad.run.SaveStore.fromSystemProperty();
        try {
            run = com.planesnomad.run.RunSession.start(store, new com.planesnomad.run.RunSession.NewRun("Red starter", "",
                com.planesnomad.run.GritRule.STARTING_GRIT, 0, decks.cardList(com.planesnomad.match.Presets.STARTER_DECK),
                relics, consumables), com.planesnomad.run.RunFights.encounters(encounters()));
            System.out.println("New run (seed " + run.saved().seed + ") saved to " + store.runFile().toAbsolutePath());
        } catch (java.io.IOException | com.planesnomad.run.SaveStore.SaveException e) {
            javax.swing.JOptionPane.showMessageDialog(frame, "Can't start a run: " + e.getMessage(), "Run",
                javax.swing.JOptionPane.ERROR_MESSAGE);
            run = null;
        }
        return run;
    }

    // ------------------------------------------------------------------ the map

    /** Continues the saved run (or starts one) where it was: its node from the start, or the map. */
    private void continueRun() {
        if (ensureRun() == null) {
            startMatch();
            return;
        }
        try {
            run.useEncounters(com.planesnomad.run.RunFights.encounters(encounters()));
        } catch (java.io.IOException e) {
            javax.swing.JOptionPane.showMessageDialog(frame, "Can't save the run: " + e.getMessage(), "Run",
                javax.swing.JOptionPane.ERROR_MESSAGE);
        }
        resumeNode();
    }

    /** The current node from its start: its fight or its screen; at the start of an act, the map. */
    private void resumeNode() {
        run.discardPending();
        com.planesnomad.run.ActMap.Node node = run.currentNode();
        if (node == null) {
            showMap();
        } else if (node.kind().isFight()) {
            com.planesnomad.encounter.Encounter e = encounters().get(node.encounter());
            if (e == null) {
                javax.swing.JOptionPane.showMessageDialog(frame, "No encounter file for this fight: \"" + node.encounter()
                    + "\"\n(data/encounters). The fight is skipped.", "Map", javax.swing.JOptionPane.WARNING_MESSAGE);
                showMap();
                return;
            }
            startEncounter(e);
        } else {
            showNodeScreen(node);
        }
    }

    /** The act's map: pick the next node (which saves the run). */
    private void showMap() {
        if (runner != null) {
            runner.stop();
        }
        runFight = false;
        encounterBetweenFights();
        view.showMap(run.map(), run.saved().node, run.saved().visitedNodes, this::nodeLabel, this::pickNode);
        refreshRunInfo(true);
        frame.setTitle("Planesnomad - act " + run.saved().act + " map (seed " + run.saved().seed + ")");
    }

    /** Leaves the fight's screen state for a screen between fights. */
    private void encounterBetweenFights() {
        view.setBetweenFights(true);
        view.showBark(null);
        barks = null;
    }

    private void pickNode(com.planesnomad.run.ActMap.Node n) {
        try {
            run.enterMapNode(n.id());
        } catch (java.io.IOException | IllegalArgumentException e) {
            javax.swing.JOptionPane.showMessageDialog(frame, "Can't go there: " + e.getMessage(), "Map",
                javax.swing.JOptionPane.ERROR_MESSAGE);
            showMap();
            return;
        }
        resumeNode();
    }

    /** Rest sites, markets, events and treasure: placeholders until they are made. */
    private void showNodeScreen(com.planesnomad.run.ActMap.Node n) {
        if (runner != null) {
            runner.stop();
        }
        runFight = false;
        encounterBetweenFights();
        refreshRunInfo(true);
        String what = switch (n.kind()) {
            case REST -> "Not made yet: here you will restore life or upgrade a card.";
            case MARKET -> "Not made yet: here you will buy cards, relics and consumables with gold.";
            case EVENT -> "Not made yet: here something happens, with choices.";
            case TREASURE -> "Not made yet: here you will find a treasure.";
            default -> "";
        };
        view.rewardScreen().setOnTake(null);
        view.rewardScreen().setTakeCheck(null);
        view.showRewards(n.kind().label(), what, java.util.List.of(), outcome -> afterNode());
        frame.setTitle("Planesnomad - " + n.kind().label().toLowerCase(java.util.Locale.ROOT));
    }

    /** What the map shows about a node's enemy: name, colours (from its deck), trait (its effects). */
    private com.planesnomad.gui.ui.MapScreen.NodeLabel nodeLabel(com.planesnomad.run.ActMap.Node n) {
        if (n.encounter().isEmpty()) {
            return com.planesnomad.gui.ui.MapScreen.NodeLabel.NONE;
        }
        return nodeLabels.computeIfAbsent(n.encounter(), id -> {
            com.planesnomad.encounter.Encounter e = encounters().get(id);
            if (e == null) {
                return com.planesnomad.gui.ui.MapScreen.NodeLabel.NONE;
            }
            return new com.planesnomad.gui.ui.MapScreen.NodeLabel(e.name(), deckColors(e.deckLines()),
                String.join(", ", e.enemy().commandCards()));
        });
    }

    private final java.util.Map<String, com.planesnomad.gui.ui.MapScreen.NodeLabel> nodeLabels = new java.util.HashMap<>();

    /** The colours of a deck's spells, as WUBRG letters (C if only colourless). */
    private static String deckColors(java.util.List<String> lines) {
        boolean[] has = new boolean[5];
        boolean any = false;
        for (String line : lines) {
            String name = line.trim().replaceFirst("^\\d+\\s+", "").replaceFirst("\\|.*$", "").trim();
            forge.item.PaperCard c = name.isEmpty() ? null : forge.StaticData.instance().getCommonCards().getCard(name);
            if (c == null || c.getRules().getType().isLand()) {
                continue;
            }
            any = true;
            forge.card.ColorSet cs = c.getRules().getColor();
            has[0] |= cs.hasWhite();
            has[1] |= cs.hasBlue();
            has[2] |= cs.hasBlack();
            has[3] |= cs.hasRed();
            has[4] |= cs.hasGreen();
        }
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < 5; i++) {
            if (has[i]) {
                out.append("WUBRG".charAt(i));
            }
        }
        return out.length() == 0 && any ? "C" : out.toString();
    }

    /**
     * Leaving a node (Continue): back to the map. After an act's boss, the next act starts on its
     * own map; after the last act's boss, the run is won.
     */
    private void afterNode() {
        com.planesnomad.run.ActMap.Node node = run.currentNode();
        if (node != null && node.kind() == com.planesnomad.run.ActMap.Kind.BOSS) {
            if (run.atFinalBoss()) {
                String boss = encounter != null ? encounter.name() : "the last boss";
                endRun(com.planesnomad.run.Profile.Result.WON, boss);
                return;
            }
            try {
                run.startNextAct();
            } catch (java.io.IOException e) {
                javax.swing.JOptionPane.showMessageDialog(frame, "Can't save the run: " + e.getMessage(), "Run",
                    javax.swing.JOptionPane.ERROR_MESSAGE);
                return;
            }
        }
        showMap();
    }

    /** The match against an encounter with your side from the run (null if there's no usable run). */
    private com.planesnomad.match.MatchSetup runSetup(com.planesnomad.encounter.Encounter e) {
        if (ensureRun() == null) {
            return null;
        }
        if (decks == null) {
            decks = new com.planesnomad.match.DeckLibrary(db);
        }
        run.discardPending();   // (re)starting the node's fight: back to the node's start
        var side = com.planesnomad.run.RunFights.playerSide(run.saved(), com.planesnomad.match.Presets.PERSON_NAME,
            com.planesnomad.match.Presets.encounterPlayer().look(), decks);
        if (!side.unknownCards().isEmpty()) {
            System.out.println("Run deck: unknown cards left out: " + side.unknownCards());
        }
        return e.setup(side.side());
    }

    /** The run's numbers for the top bar; with {@code items}, its relics and consumables too (between fights). */
    private void refreshRunInfo(boolean items) {
        if (run == null || !runFight && !view.isBetweenFights()) {
            view.setRunInfo(null);
            return;
        }
        com.planesnomad.run.RunState now = run.current();
        java.util.List<com.planesnomad.gui.model.RelicSnapshot> shown = null;
        if (items) {
            shown = new java.util.ArrayList<>();
            for (String name : now.relics) {
                var r = RewardOffers.relic(name);
                if (r != null) shown.add(r);
            }
            for (String name : now.consumables) {
                var r = RewardOffers.relic(name);
                if (r != null) shown.add(r);
            }
        }
        view.setRunInfo(new com.planesnomad.gui.ui.TopBar.RunInfo(now.grit, now.gold, now.act, now.floor, shown,
            com.planesnomad.run.RunRules.consumableSlots(now)));
    }

    /** A run fight ended: grit rule, lasting changes, then rewards (won) or the defeat screen. */
    private void runFightEnded(com.planesnomad.gui.model.MatchSnapshot s, boolean won) {
        com.planesnomad.run.ActMap.Node at = run.currentNode();
        boolean boss = encounter.tier() == com.planesnomad.encounter.Encounter.Tier.BOSS
            || at != null && at.kind() == com.planesnomad.run.ActMap.Kind.BOSS;
        var result = new com.planesnomad.run.GritRule.FightResult(won, encounter.name(), boss,
            s.you().startingLife(), s.you().life(), ledger != null && ledger.thresholdReached());
        java.util.List<com.planesnomad.run.RunChange> lasting = ledger == null ? java.util.List.of() : ledger.changes();
        if (ledger != null && !ledger.problems().isEmpty()) {
            System.out.println("Lasting effects that couldn't be read: " + ledger.problems());
        }
        int grit = run.fightEnded(result, lasting);
        refreshRunInfo(true);
        if (won) {
            showRewards(encounter, true, grit < 0 ? "You dropped to half life: lost " + (-grit) + " grit" : null);
            return;
        }
        boolean over = run.isOver();
        String lost = grit < 0 ? "You lost " + (-grit) + " grit" : "No grit lost";
        String why = boss && run.current().grit > 0 ? ". Losing to a boss ends the run." : over ? ". No grit left." : ". "
            + run.current().grit + " grit left.";
        view.showRewards(over ? "Run over" : "Defeat", encounter.name() + " won. " + lost + why, java.util.List.of(),
            outcome -> {
                if (over) {
                    endRun(com.planesnomad.run.Profile.Result.LOST, encounter.name());
                } else {
                    afterNode();
                }
            });
    }

    /** The run ended: into past runs, run.json removed; offers a new run. */
    private void endRun(com.planesnomad.run.Profile.Result result, String endedBy) {
        try {
            var summary = run.endRun(result, endedBy);
            run = null;
            int choice = javax.swing.JOptionPane.showConfirmDialog(frame, "Run over (" + summary.result().name().toLowerCase()
                    + ", act " + summary.act() + ", floor " + summary.floor() + ", " + summary.deckSize() + " cards).\n"
                    + "It is kept in saves/profile.json. Start a new run?", "Run over", javax.swing.JOptionPane.YES_NO_OPTION);
            if (choice == javax.swing.JOptionPane.YES_OPTION && newRun(false) != null) {
                showMap();
            }
        } catch (java.io.IOException e) {
            javax.swing.JOptionPane.showMessageDialog(frame, "Can't save: " + e.getMessage(), "Run",
                javax.swing.JOptionPane.ERROR_MESSAGE);
        }
    }

    /** Dev menu: start, continue, save and quit, give up. */
    private JMenu runMenu() {
        JMenu menu = new JMenu("Run (saves/run.json)");
        JMenuItem fresh = new JMenuItem("New run (starter deck, no relics)");
        fresh.addActionListener(a -> {
            if (newRun(false) != null) showMap();
        });
        menu.add(fresh);
        JMenuItem test = new JMenuItem("New run with the test relics and consumable");
        test.addActionListener(a -> {
            if (newRun(true) != null) showMap();
        });
        menu.add(test);
        JMenuItem cont = new JMenuItem("Load saved run (back to the start of its node)");
        cont.addActionListener(a -> {
            run = null;
            continueRun();
        });
        menu.add(cont);
        menu.addSeparator();
        JMenuItem quit = new JMenuItem("Save and quit (this node's changes are not kept)");
        quit.addActionListener(a -> {
            if (run != null) run.discardPending();
            if (runner != null) runner.stop();
            frame.dispose();
            System.exit(0);
        });
        menu.add(quit);
        JMenuItem giveUp = new JMenuItem("Give up the run");
        giveUp.addActionListener(a -> {
            if (run == null && ensureRun() == null) return;
            if (javax.swing.JOptionPane.showConfirmDialog(frame, "Give up this run? It ends and goes into past runs.",
                    "Give up", javax.swing.JOptionPane.YES_NO_OPTION) == javax.swing.JOptionPane.YES_OPTION) {
                if (runner != null) runner.stop();
                endRun(com.planesnomad.run.Profile.Result.ABANDONED, "Gave up");
            }
        });
        menu.add(giveUp);
        menu.addSeparator();
        JMenuItem where = new JMenuItem("Saves folder: "
            + com.planesnomad.run.SaveStore.fromSystemProperty().folder().toAbsolutePath().normalize());
        where.setEnabled(false);
        menu.add(where);
        return menu;
    }

    /** After a finished match: the reward screen, if this was an encounter and you won. */
    private void afterSnapshot(com.planesnomad.gui.model.MatchSnapshot s) {
        if (barks != null && !s.finished()) {
            String line = barks.check(s);
            if (line != null) {
                view.showBark(line);
            }
        }
        if (!s.finished() || encounter == null || rewardsShown) {
            return;
        }
        String r = s.result();
        boolean won = r.equals("You win") || r.equals(s.you().name() + " wins");
        if (runFight && run != null) {
            if (!fightHandled) {
                fightHandled = true;
                rewardsShown = true;
                runFightEnded(s, won);
            }
            return;
        }
        if (!won) {
            return;
        }
        rewardsShown = true;
        showRewards(encounter, false);
    }

    /** @param forRun the rewards of a run fight (taken into the run); false: a layout test, nothing kept */
    private void showRewards(com.planesnomad.encounter.Encounter e, boolean forRun) {
        showRewards(e, forRun, null);
    }

    /** @param note an extra line under the title (e.g. grit lost at half life), or null */
    private void showRewards(com.planesnomad.encounter.Encounter e, boolean forRun, String note) {
        // In a run, each reward counts the moment it's taken (the gold counter goes up on the click);
        // it's saved when Continue picks the next node.
        view.rewardScreen().setOnTake(!forRun ? null : reward -> {
            switch (reward.kind) {
                case GOLD -> run.record(new com.planesnomad.run.RunChange.Gold(reward.gold));
                case CARDS -> {
                    if (reward.chosen() != null) run.record(new com.planesnomad.run.RunChange.AddCard(reward.chosen().name()));
                }
                case RELIC -> run.record(com.planesnomad.run.RunFights.isConsumable(reward.relic.name())
                    ? new com.planesnomad.run.RunChange.AddConsumable(reward.relic.name())
                    : new com.planesnomad.run.RunChange.AddRelic(reward.relic.name()));
            }
            refreshRunInfo(true);
        });
        // A consumable only fits in a free slot (a relic taken a moment ago may have added one).
        view.rewardScreen().setTakeCheck(!forRun ? null : reward -> {
            if (reward.kind != com.planesnomad.gui.ui.RewardScreen.Reward.Kind.RELIC
                || !com.planesnomad.run.RunFights.isConsumable(reward.relic.name())) {
                return null;
            }
            com.planesnomad.run.RunState now = run.current();
            return com.planesnomad.run.RunRules.roomForConsumable(now) ? null
                : "Consumable slots full (" + com.planesnomad.run.RunRules.consumableSlots(now) + ") - use or lose one first";
        });
        view.showRewards("Victory!", e.name() + " defeated" + (note == null ? "" : ". " + note),
            RewardOffers.roll(e.rewards(), forRun
                ? com.planesnomad.run.RunRandom.of(run.saved().seed, com.planesnomad.run.RunRandom.REWARDS, run.saved().node)
                : new java.util.Random()),
            forRun ? outcome -> afterNode() : outcome -> {
                // No run layer yet: report what was taken. Later this goes into the run's state.
                String took = outcome.gold() + " gold"
                    + outcome.cards().stream().map(c -> ", " + c.name()).reduce("", String::concat)
                    + outcome.relics().stream().map(x -> ", relic " + x.name()).reduce("", String::concat);
                System.out.println("Rewards taken: " + took);
                frame.setTitle("Planesnomad - rewards taken: " + took + "  (Dev menu: fight again)");
            });
    }

    private com.planesnomad.match.MatchSetup initialSetup() {
        if (testDecks.equals("encounter") || testDecks.equals("run")) {
            encounter = encounters().get(startEncounterId);
            if (encounter != null) {
                com.planesnomad.match.MatchSetup s = runSetup(encounter);
                if (s != null) {
                    return s;
                }
                encounter = null;
                return com.planesnomad.match.Presets.testMatch("", true);
            }
            javax.swing.JOptionPane.showMessageDialog(frame, "No usable encounter file: " + startEncounterId
                + "\n(data/encounters/" + startEncounterId + ".json)", "Encounter", javax.swing.JOptionPane.ERROR_MESSAGE);
            return com.planesnomad.match.Presets.testMatch("", true);
        }
        // "play", "play-unlimited", "play-mixed": you play the bottom side; otherwise AI vs AI.
        boolean person = testDecks.startsWith("play");
        String which = person ? testDecks.replaceFirst("^play-?", "") : testDecks;
        return com.planesnomad.match.Presets.testMatch(which, person);
    }

    /** Starts a match from the current setup (ending the one before, if any). */
    private void startMatch() {
        if (decks == null) {
            decks = new com.planesnomad.match.DeckLibrary(db);
        }
        if (setup == null) {
            setup = initialSetup();
        }
        if (runner != null) {
            runner.stop();   // the old match ends; its snapshots no longer reach the screen
        }
        boolean person = setup.you().controller() == com.planesnomad.match.MatchSetup.Controller.PERSON;
        com.planesnomad.gui.engine.HumanBridge bridge = person ? new com.planesnomad.gui.engine.HumanBridge() : null;
        MatchRunner[] self = new MatchRunner[1];
        Match match;
        com.planesnomad.match.StartRules rules = new com.planesnomad.match.StartRules(setup);
        boolean seeded = run != null && encounter != null
            && setup.you().deck().equals(com.planesnomad.run.RunFights.deckName(setup.you().name()));
        if (seeded) {
            com.planesnomad.run.RunFights.seedFight(run.saved(), encounter);   // reloading gives the same shuffle
        } else {
            com.planesnomad.run.RunFights.unseedFight();
        }
        try {
            match = com.planesnomad.match.MatchFactory.create(setup, db, decks, bridge,
                (yours, phase) -> self[0] != null && self[0].isStop(yours, phase), rules);
        } catch (IllegalArgumentException e) {
            javax.swing.JOptionPane.showMessageDialog(frame, e.getMessage(), "Can't start the match",
                javax.swing.JOptionPane.ERROR_MESSAGE);
            return;
        }
        // A fight of the run: the setup's player side came from the run (not a test match or a
        // setup edited in the Dev menu), so its end and lasting changes count for the run.
        runFight = run != null && encounter != null
            && setup.you().deck().equals(com.planesnomad.run.RunFights.deckName(setup.you().name()));
        if (runFight) {
            run.discardPending();   // a restarted fight starts the node again
        }
        ledger = runFight ? new com.planesnomad.run.FightLedger(setup.you().name(), run.saved().consumables,
            run.gritRule(), com.planesnomad.run.RunFights.gritThresholdOffset(run.saved(), encounter)) : null;
        if (ledger != null) {
            // Half life: the grit goes at once (the top bar shows it); healing later doesn't bring it back.
            com.planesnomad.run.FightLedger watched = ledger;
            ledger.onThresholdReached(() -> SwingUtilities.invokeLater(() -> {
                if (ledger == watched && run != null && !fightHandled) {
                    int g = run.thresholdReached();
                    System.out.println("Half life reached: " + (g < 0 ? "lost " + (-g) + " grit" : "the last grit is kept"));
                    refreshRunInfo(false);
                }
            }));
        }
        fightHandled = false;
        view.setBetweenFights(false);
        com.planesnomad.run.FightLedger fightLedger = ledger;
        view.setHumanBridge(bridge);
        view.hideRewards();
        view.rewardScreen().setOnTake(null);
        view.rewardScreen().setTakeCheck(null);
        view.showBark(null);
        rewardsShown = false;
        refreshRunInfo(false);
        barks = encounter == null ? null : new BarkWatcher(encounter.barks());
        frame.setTitle("Planesnomad - " + setup.you().name() + " vs " + setup.enemy().name()
            + (person ? "" : " (AI vs AI)"));
        self[0] = new MatchRunner(match, setup.you().name(), setup.enemy().name(), setup.you().look(), setup.enemy().look(),
            snapshot -> SwingUtilities.invokeLater(() -> {
                if (runner == self[0]) {
                    view.update(snapshot);
                    afterSnapshot(snapshot);
                }
            }));
        runner = self[0];
        // Who goes first, preset hands, bonus permanents, guaranteed draws.
        runner.setBeforeStart(game -> {
            rules.install(game);
            if (fightLedger != null) {
                fightLedger.install(game);   // lasting changes ("Permanent: ..." effects, consumables used)
            }
        });
        if (bridge != null) {
            runner.setHumanBridge(bridge);
        }
        runner.setPaused(paused);
        runner.setSpeed(speed);
        runner.setRevealEnemyHand(revealEnemyHand);
        runner.setMinEnemySpellMs(minEnemySpellMs);
        for (String key : MatchRunner.defaultStops()) {
            if (!stops.contains(key)) {
                runner.setStop(key.startsWith("you:"), forge.game.phase.PhaseType.valueOf(key.substring(key.indexOf(':') + 1)), false);
            }
        }
        for (String key : stops) {
            runner.setStop(key.startsWith("you:"), forge.game.phase.PhaseType.valueOf(key.substring(key.indexOf(':') + 1)), true);
        }
        runner.start();
    }

    /** One item per encounter file, plus "Reload encounter files" (after editing them). */
    private void fillEncounterMenu(JMenu fights) {
        fights.removeAll();
        for (var e : encounters().all()) {
            JMenuItem it = new JMenuItem(e.name() + "  (" + e.plane() + ", " + e.tier().name().toLowerCase() + ")");
            it.addActionListener(a -> startEncounter(e));
            fights.add(it);
        }
        if (encounters().all().isEmpty()) {
            JMenuItem none = new JMenuItem("No encounter files found");
            none.setEnabled(false);
            fights.add(none);
        }
        fights.addSeparator();
        JMenuItem reload = new JMenuItem("Reload encounter files");
        reload.addActionListener(a -> {
            encounters = null;
            decks = null;   // the enemies' decks come from the files too
            fillEncounterMenu(fights);
        });
        fights.add(reload);
    }

    /** Developer controls (testing only; in the game these come from the run and the encounter). */
    private JMenu devMenu() {
        JMenu menu = new JMenu("Dev");
        JMenuItem edit = new JMenuItem("Match setup... (decks, who plays, life, relics, looks)");
        edit.setAccelerator(javax.swing.KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_M, java.awt.event.InputEvent.CTRL_DOWN_MASK));
        edit.addActionListener(e -> {
            if (decks == null) {
                decks = new com.planesnomad.match.DeckLibrary(db);
            }
            var dialog = new MatchSetupDialog(frame, setup == null ? initialSetup() : setup, decks,
                com.planesnomad.match.MatchFactory.commandCardChoices(db), name -> db.getCard(name) != null);
            var chosen = dialog.ask();
            if (chosen != null) {
                if (encounter != null && !chosen.enemy().equals(encounter.enemy())) {
                    encounter = null;   // a different enemy: no longer the encounter (no guarantees, no rewards)
                }
                setup = chosen;
                startMatch();
            }
        });
        menu.add(edit);
        JMenuItem restart = new JMenuItem("Restart match (same setup)");
        restart.addActionListener(e -> startMatch());
        menu.add(restart);
        menu.addSeparator();
        JMenu fights = new JMenu("Encounters (data/encounters)");
        fillEncounterMenu(fights);
        menu.add(fights);
        menu.add(runMenu());
        JMenuItem rewards = new JMenuItem("Show reward screen (layout test, no need to win)");
        rewards.addActionListener(a -> {
            var e = encounter != null ? encounter : encounters().get(com.planesnomad.match.Presets.FIRST_ENCOUNTER);
            if (e != null) {
                showRewards(e, false);
            }
        });
        menu.add(rewards);
        menu.addSeparator();
        for (String[] p : new String[][] {{"Test match: you vs AI", "play"}, {"Test match: AI vs AI", ""},
                {"Unlimited decks: you vs AI", "play-unlimited"}, {"Mixed eras: you vs AI", "play-mixed"}}) {
            JMenuItem it = new JMenuItem(p[0]);
            it.addActionListener(e -> {
                String which = p[1].replaceFirst("^play-?", "");
                setup = com.planesnomad.match.Presets.testMatch(which, p[1].startsWith("play"));
                encounter = null;
                startMatch();
            });
            menu.add(it);
        }
        return menu;
    }
}
