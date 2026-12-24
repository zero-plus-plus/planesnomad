package com.planesnomad.run;

import com.google.common.eventbus.Subscribe;
import com.planesnomad.ForgeEngine;
import com.planesnomad.encounter.Encounter;
import com.planesnomad.encounter.EncounterLibrary;
import com.planesnomad.encounter.Rewards;
import com.planesnomad.gui.engine.MatchRunner;
import com.planesnomad.gui.model.CardSnapshot;
import com.planesnomad.gui.model.MatchSnapshot;
import com.planesnomad.match.DeckLibrary;
import com.planesnomad.match.MatchFactory;
import com.planesnomad.match.MatchSetup;
import com.planesnomad.match.Presets;
import com.planesnomad.match.StartRules;
import forge.card.CardDb;
import forge.game.Game;
import forge.game.card.Card;
import forge.game.event.GameEvent;
import forge.game.event.GameEventTurnBegan;
import forge.game.player.Player;
import forge.game.zone.ZoneType;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

/**
 * Checks the run layer: save files (round trip, newer/damaged files refused, missing fields),
 * run changes, start changes, the save-at-next-node rule (the owner's 5-grit example, quitting
 * mid-node), fights getting copies, the grit rule, the end of a run, and real fights built from a
 * run (relic start change, starting-hand card, smaller hand, a lasting effect from a relic, a
 * consumable used, a card shuffled in by the enemy staying in the fight).
 *
 *   java -cp "target/classes;<classpath>" com.planesnomad.run.RunTest
 */
public final class RunTest {

    private static int failures;

    public static void main(String[] args) throws Exception {
        Path dir = Files.createTempDirectory("planesnomad-saves");
        try {
            saveFiles(dir.resolve("files"));
            changes();
            nodeRule(dir.resolve("node"));
            endOfRun(dir.resolve("end"));
            gritRules(dir.resolve("grit"));
            consumableSlots(dir.resolve("consumables"));
            randomness();
            maps(dir.resolve("map"));
            fights(dir.resolve("fight"));
        } finally {
            deleteTree(dir);
        }
        System.out.println(failures == 0 ? "ALL RUN CHECKS PASSED" : failures + " RUN CHECK(S) FAILED");
        System.exit(failures == 0 ? 0 : 1);
    }

    // ------------------------------------------------------------------ save files

    private static void saveFiles(Path dir) throws Exception {
        SaveStore store = new SaveStore(dir);
        check("No run saved yet", !store.hasRun() && store.loadRun().isEmpty());
        check("A missing profile is a new empty one", store.loadProfile().pastRuns.isEmpty());

        RunState run = sampleRun();
        store.saveRun(run);
        RunState back = store.loadRun().orElseThrow();
        check("Run saves and loads unchanged", SaveStore.GSON.toJson(back).equals(SaveStore.GSON.toJson(run)));
        check("run.json is readable JSON with the run's fields",
            Files.readString(store.runFile()).contains("\"grit\": 5") && Files.readString(store.runFile()).contains("\"Shock\""));
        check("No temporary file left after saving", !Files.exists(dir.resolve("run.json.tmp")));

        Profile p = new Profile();
        p.playerName = "Tester";
        p.unlockedCharacters.add("Red mage");
        p.unlockedRelics.add("Keepsake Mint");
        p.pastRuns.add(new Profile.RunSummary("ABC", "Red mage", Profile.Result.LOST, 1, 3, "Merfolk Tidecaller", 61,
            List.of("Ember Charm"), "2026-12-24T12:00:00Z"));
        store.saveProfile(p);
        Profile pb = store.loadProfile();
        check("Profile saves and loads unchanged", SaveStore.GSON.toJson(pb).equals(SaveStore.GSON.toJson(p)));

        Path install = dir.resolve("install");
        Files.createDirectories(install.resolve("versions/test-build-7"));
        Files.writeString(install.resolve("current.txt"), "test-build-7");
        check("In a test-build install, saves go next to the launcher (kept across updates)",
            SaveStore.defaultFolder(install.resolve("versions/test-build-7")).equals(install.resolve("saves")));
        check("Elsewhere, saves go in the folder the game runs in",
            SaveStore.defaultFolder(dir).equals(dir.resolve("saves")));

        Files.writeString(store.runFile(), "{\"version\": 99, \"grit\": 3}");
        check("A run from a newer game version is refused", refused(store));
        Files.writeString(store.runFile(), "{ not json");
        check("A damaged run file is refused (not read as an empty run)", refused(store));
        Files.writeString(store.runFile(), "{\"version\": 1, \"grit\": 3}", StandardCharsets.UTF_8);
        RunState partial = store.loadRun().orElseThrow();
        check("Missing fields get defaults (empty deck, no start change)",
            partial.grit == 3 && partial.deck.isEmpty() && partial.start.isNone() && partial.history.isEmpty());
    }

    private static boolean refused(SaveStore store) {
        try {
            store.loadRun();
            return false;
        } catch (SaveStore.SaveException e) {
            return true;
        }
    }

    private static RunState sampleRun() {
        RunState run = new RunState();
        run.character = "Red mage";
        run.seed = "K7QW2M9PXA";
        run.act = 1;
        run.floor = 2;
        run.node = "a1-f2-n1";
        run.visitedNodes.add("a1-f1-n0");
        run.visitedNodes.add("a1-f2-n1");
        run.grit = 5;
        run.gold = 40;
        run.deck.addAll(List.of("Shock", "Shock", "Mountain"));
        run.relics.add("Ember Charm");
        run.consumables.add("Flask of Embers");
        run.start = StartModifiers.life(2).plus(StartModifiers.inHand("Shock"));
        run.history.add(new RunEvent(1, 1, "a1-f1-n0", "fight", "Won against Merfolk Tidecaller"));
        return run;
    }

    // ------------------------------------------------------------------ changes

    private static void changes() {
        check("Parse AddCard", RunChange.parse("AddCard Lightning Bolt").equals(new RunChange.AddCard("Lightning Bolt")));
        check("Parse Gold -10 and +5", RunChange.parse("Gold -10").equals(new RunChange.Gold(-10))
            && RunChange.parse("gold +5").equals(new RunChange.Gold(5)));
        check("Parse a start change", RunChange.parse("HandSize -1").equals(new RunChange.ChangeStart(StartModifiers.handSize(-1))));
        check("Parse Unlock", RunChange.parse("Unlock Relic Keepsake Mint")
            .equals(new RunChange.Unlock(RunChange.Unlock.Kind.RELIC, "Keepsake Mint")));
        check("Unknown or incomplete changes are refused", bad("Teleport home") && bad("Gold lots") && bad("AddCard")
            && bad("Unlock Hat Fedora"));

        RunState run = sampleRun();
        Profile p = new Profile();
        for (String t : List.of("AddCard Fireball", "RemoveCard Shock", "RemoveCard Not In Deck", "Gold -100", "Grit -2",
                "AddRelic Hearty Ration", "RemoveConsumable Flask of Embers", "Life -1", "StartWith token:r_1_1_goblin",
                "Unlock Card Fireball")) {
            RunChange.parse(t).apply(run, p);
        }
        check("Changes apply: deck, gold never below 0, grit, relics, consumables",
            run.deck.equals(List.of("Shock", "Mountain", "Fireball")) && run.gold == 0 && run.grit == 3
                && run.relics.equals(List.of("Ember Charm", "Hearty Ration")) && run.consumables.isEmpty());
        check("Start changes add up (life 2-1, Shock in hand, goblin token)", run.start.life() == 1
            && run.start.hand().equals(List.of("Shock")) && run.start.battlefield().equals(List.of("token:r_1_1_goblin")));
        check("Unlocks go to the profile", p.unlockedCards.contains("Fireball"));

        StartModifiers sum = StartModifiers.sum(List.of(StartModifiers.life(2), StartModifiers.handSize(-1),
            StartModifiers.inHand("Shock"), StartModifiers.life(-5), StartModifiers.handSize(2)));
        check("Start changes sum: " + sum.describe(), sum.life() == -3 && sum.handSize() == 1 && sum.hand().equals(List.of("Shock")));
    }

    private static boolean bad(String text) {
        try {
            RunChange.parse(text);
            return false;
        } catch (IllegalArgumentException e) {
            return true;
        }
    }

    // ------------------------------------------------------------------ save at the next node

    private static void nodeRule(Path dir) throws Exception {
        SaveStore store = new SaveStore(dir);
        RunSession s = RunSession.start(store, newRun());
        s.enterNode("a1-f1-n0", 1, 1);
        RunState before = store.loadRun().orElseThrow();
        check("New run saved: 5 grit, 0 gold, starter deck, on the first node",
            before.grit == 5 && before.gold == 0 && before.deck.size() == 3 && before.node.equals("a1-f1-n0"));

        // The owner's example: enter with 5 grit, lose 1 (won, but dropped to half life), get a card and gold.
        s.thresholdReached();
        s.fightEnded(new GritRule.FightResult(true, "Merfolk Tidecaller", false, 20, 8, true), List.of());
        s.rewardsTaken(25, List.of("Fireball"), List.of(), List.of());
        RunState now = s.current();
        check("The screens see the changes at once (4 grit, 25 gold, Fireball)",
            now.grit == 4 && now.gold == 25 && now.deck.contains("Fireball"));
        RunState disk = store.loadRun().orElseThrow();
        check("...but run.json is unchanged until the next node", disk.grit == 5 && disk.gold == 0 && !disk.deck.contains("Fireball"));
        check("A second fight end in the same node isn't counted twice",
            s.fightEnded(new GritRule.FightResult(false, "Merfolk Tidecaller", false, 20, 0, true), List.of()) == -1
                && s.current().grit == 4);

        // Save and quit mid-node: loading starts the node again.
        RunSession again = RunSession.resume(store).orElseThrow();
        check("Quit before the next node: back at the node's start (5 grit, 0 gold, no Fireball)",
            again.current().grit == 5 && again.current().gold == 0 && again.pending().isEmpty()
                && again.current().node.equals("a1-f1-n0"));

        s.enterNextFloor("a1-f2-n0");
        RunState after = store.loadRun().orElseThrow();
        check("Choosing the next node saves it all: 4 grit, 25 gold, Fireball, floor 2",
            after.grit == 4 && after.gold == 25 && after.deck.contains("Fireball") && after.floor == 2
                && after.node.equals("a1-f2-n0") && after.visitedNodes.equals(List.of("a1-f1-n0", "a1-f2-n0")));
        List<String> lines = after.history.stream().map(RunEvent::detail).toList();
        check("History has the fight, the reward and the grit lost, at the node they happened " + lines,
            lines.contains("Won against Merfolk Tidecaller (8/20 life)") && lines.contains("Dropped to half life")
                && lines.contains("Added Fireball to the deck")
                && lines.contains("Gained 25 gold") && lines.contains("Lost 1 grit")
                && after.history.stream().filter(e -> e.detail().equals("Lost 1 grit")).allMatch(e -> e.node().equals("a1-f1-n0")));
        check("Nothing pending after saving", s.pending().isEmpty());

        RunState copy = s.saved();
        copy.deck.clear();
        copy.gold = 999;
        check("The run handed out is a copy (changing it changes nothing)", s.saved().gold == 25 && !s.saved().deck.isEmpty());

        s.record(new RunChange.Gold(10));
        s.discardPending();
        check("Save and quit drops this node's changes", s.current().gold == 25);
    }

    private static RunSession.NewRun newRun() {
        return new RunSession.NewRun("Red mage", "", GritRule.STARTING_GRIT, 0, List.of("Shock", "Mountain", "Mountain"),
            List.of("Ember Charm"), List.of("Flask of Embers"));
    }

    // ------------------------------------------------------------------ end of run

    private static void endOfRun(Path dir) throws Exception {
        SaveStore store = new SaveStore(dir);
        RunSession s = RunSession.start(store, new RunSession.NewRun("Red mage", "SEED123", 1, 0, List.of("Shock"), List.of(), List.of()));
        check("A new run unlocks its character in the profile", store.loadProfile().unlockedCharacters.contains("Red mage"));
        check("A given seed is kept", s.current().seed.equals("SEED123"));
        s.fightEnded(new GritRule.FightResult(false, "Merfolk Tidecaller", false, 20, 0, true), List.of());
        s.record(new RunChange.Unlock(RunChange.Unlock.Kind.CARD, "Fireball"));
        check("Losing a fight with 1 grit left (half life keeps the last grit): the run is over",
            s.current().grit == 0 && s.isOver());
        Profile.RunSummary sum = s.endRun(Profile.Result.LOST, "Merfolk Tidecaller");
        Profile p = store.loadProfile();
        check("The ended run is in past runs and run.json is gone",
            !store.hasRun() && p.pastRuns.size() == 1 && p.pastRuns.get(0).equals(sum) && sum.endedBy().equals("Merfolk Tidecaller"));
        check("Unlocks from the last node are kept", p.unlockedCards.contains("Fireball"));
    }

    // ------------------------------------------------------------------ grit rules

    private static void gritRules(Path dir) throws Exception {
        GritRule r = GritRule.STANDARD;
        check("Threshold: half the starting life, rounded down (20: 10, 19: 9), plus changes (19, +2: 11)",
            r.threshold(20, 0) == 10 && r.threshold(19, 0) == 9 && r.threshold(19, 2) == 11 && r.threshold(22, -3) == 8);
        check("Half life costs 1 grit, but never the last one", r.atThreshold(5) == -1 && r.atThreshold(2) == -1
            && r.atThreshold(1) == 0);
        check("Losing costs 1 more; winning nothing", r.atEnd(new GritRule.FightResult(false, "X", false, 20, 0, true)) == -1
            && r.atEnd(new GritRule.FightResult(true, "X", false, 20, 5, true)) == 0);

        SaveStore store = new SaveStore(dir);
        RunSession s = RunSession.start(store, new RunSession.NewRun("Red mage", "", 5, 0, List.of("Shock"), List.of(), List.of()));
        check("A run starts with 5 grit", GritRule.STARTING_GRIT == 5 && s.current().grit == 5);
        int atHalf = s.thresholdReached();
        check("Reaching half life costs 1 grit at once (shown before the fight ends)", atHalf == -1 && s.current().grit == 4);
        check("...only once per fight (healing and dropping again costs nothing)", s.thresholdReached() == 0 && s.current().grit == 4);
        int total = s.fightEnded(new GritRule.FightResult(false, "Merfolk Tidecaller", false, 20, 0, true), List.of());
        check("Losing the fight then costs another: 5 -> 3 (total -2), not counting half life twice",
            total == -2 && s.current().grit == 3 && !s.isOver());
        s.enterNextFloor("a1-f2");

        s.fightEnded(new GritRule.FightResult(true, "Merfolk Tidecaller", false, 20, 12, false), List.of());
        check("A win above half life costs nothing", s.current().grit == 3);
        s.discardPending();
        s.fightEnded(new GritRule.FightResult(true, "Merfolk Tidecaller", false, 20, 15, true), List.of());
        check("Half life reached but healed back up by the end still costs 1 (not given back)", s.current().grit == 2);
        s.enterNextFloor("a1-f3");

        s.fightEnded(new GritRule.FightResult(false, "Merfolk Tidecaller", false, 20, 0, true), List.of());
        check("With 2 grit, half life then a loss: 0 grit, the run is over", s.current().grit == 0 && s.isOver());
        s.discardPending();
        s.fightEnded(new GritRule.FightResult(true, "Merfolk Tidecaller", false, 20, 3, true), List.of());
        check("With 2 grit, half life and a win: 1 grit left, not over", s.current().grit == 1 && !s.isOver());
        s.enterNextFloor("a1-f4");
        s.fightEnded(new GritRule.FightResult(true, "Merfolk Tidecaller", false, 20, 1, true), List.of());
        check("With 1 grit, half life costs nothing (you can't lose the run without losing a fight)",
            s.current().grit == 1 && !s.isOver());
        s.discardPending();

        s.fightEnded(new GritRule.FightResult(false, "Act Boss", true, 20, 0, false), List.of());
        check("Losing to a boss ends the run even with grit left", s.isOver());
        s.discardPending();
        check("...and starting the node again (save and quit) undoes that", !s.isOver());
        s.fightEnded(new GritRule.FightResult(true, "Act Boss", true, 20, 4, true), List.of());
        check("Beating a boss is fine", !s.isOver());
    }

    // ------------------------------------------------------------------ consumable slots

    private static void consumableSlots(Path dir) throws Exception {
        RunState run = new RunState();
        check("3 consumable slots to start", RunRules.consumableSlots(run) == 3);
        run.relics.add("Bandolier");
        check("A relic can add slots (Bandolier: 5)", RunRules.consumableSlots(run) == 5);
        RunChange.parse("ConsumableSlots -1").apply(run, null);
        check("A lasting change can add or remove slots (ConsumableSlots -1: 4)", RunRules.consumableSlots(run) == 4
            && run.modifiers.consumableSlots() == -1);
        run.relics.clear();
        for (int i = 0; i < 3; i++) {
            new RunChange.AddConsumable("Flask of Embers").apply(run, null);
        }
        check("Consumables fill the slots (2 of 2)", run.consumables.size() == 2 && !RunRules.roomForConsumable(run));
        run.relics.add("Bandolier");
        check("Gaining a slot makes room again", RunRules.roomForConsumable(run));
        run.relics.clear();
        run.consumables.add("Flask of Embers");
        check("Losing a slot keeps the consumables you have (3 in 2 slots), but none fit", run.consumables.size() == 3
            && !RunRules.roomForConsumable(run));

        SaveStore store = new SaveStore(dir);
        RunSession s = RunSession.start(store, new RunSession.NewRun("Red mage", "", 5, 0, List.of("Shock"), List.of(),
            List.of("Flask of Embers", "Flask of Embers", "Flask of Embers")));
        s.record(new RunChange.AddConsumable("Flask of Embers"));
        s.enterNextFloor("a1-f1");
        RunState saved = store.loadRun().orElseThrow();
        check("A consumable with no free slot is not kept, and the history says why",
            saved.consumables.size() == 3 && saved.history.stream().anyMatch(e -> e.detail().startsWith("No room for consumable")));
        s.record(new RunChange.AddRelic("Bandolier"), new RunChange.AddConsumable("Flask of Embers"));
        check("A slot relic taken first makes room in the same node", s.current().consumables.size() == 4);
    }

    // ------------------------------------------------------------------ seeded randomness

    private static void randomness() {
        long a = RunRandom.of("K7QW2M9PXA", RunRandom.REWARDS, "a1-f3").nextLong();
        long b = RunRandom.of("K7QW2M9PXA", RunRandom.REWARDS, "a1-f3").nextLong();
        check("Same seed, purpose and place: the same numbers (reloading can't reroll)", a == b);
        check("Another node, purpose or seed: different numbers",
            a != RunRandom.of("K7QW2M9PXA", RunRandom.REWARDS, "a1-f4").nextLong()
                && a != RunRandom.of("K7QW2M9PXA", RunRandom.MAP, "a1-f3").nextLong()
                && a != RunRandom.of("K7QW2M9PXA2", RunRandom.REWARDS, "a1-f3").nextLong());
        var r1 = new Rewards(25, 3, List.of("Lightning Bolt", "Fireball", "Goblin King", "Shivan Dragon", "Incinerate",
            "Shock", "Hill Giant"), List.of());
        check("Card rewards for a node are the same every time it's loaded",
            r1.rollCards(RunRandom.of("S", RunRandom.REWARDS, "a1-f2")).equals(r1.rollCards(RunRandom.of("S", RunRandom.REWARDS, "a1-f2"))));
    }

    // ------------------------------------------------------------------ maps

    /** A pretend encounter list: plane "lorwyn" with easy, hard and elite enemies (no boss), "zendikar" with a boss. */
    private static final MapGenerator.Encounters FAKE = new MapGenerator.Encounters() {
        public List<String> planes() {
            return List.of("lorwyn", "zendikar");
        }

        public List<String> ids(String plane, String tier) {
            if (plane.equals("lorwyn")) {
                return switch (tier) {
                    case "easy" -> List.of("lorwyn/easy/a", "lorwyn/easy/b");
                    case "hard" -> List.of("lorwyn/hard/c");
                    case "elite" -> List.of("lorwyn/elite/d");
                    default -> List.of();
                };
            }
            return tier.equals("boss") ? List.of("zendikar/boss/z") : List.of();
        }
    };

    private static void maps(Path dir) throws Exception {
        ActMap m = MapGenerator.generate("K7QW2M9PXA", 1, FAKE);
        check("Same seed and act: the same map", SaveStore.GSON.toJson(m).equals(SaveStore.GSON.toJson(MapGenerator.generate("K7QW2M9PXA", 1, FAKE))));
        check("Another act or seed: another map", !SaveStore.GSON.toJson(m).equals(SaveStore.GSON.toJson(MapGenerator.generate("K7QW2M9PXA", 2, FAKE)))
            && !SaveStore.GSON.toJson(m).equals(SaveStore.GSON.toJson(MapGenerator.generate("OTHER", 1, FAKE))));

        int bad = 0;
        List<String> problems = new ArrayList<>();
        int pathFights = 0;
        int pathElites = 0;
        int paths = 0;
        for (int i = 0; i < 300; i++) {
            ActMap map = MapGenerator.generate("seed" + i, 1 + i % 3, FAKE);
            String p = mapProblem(map);
            if (p != null) {
                bad++;
                if (problems.size() < 3) problems.add("seed" + i + ": " + p);
            }
            // A random walk from the bottom to the boss: how many fights on a typical path?
            java.util.Random walk = new java.util.Random(i);
            List<ActMap.Node> options = map.choices("");
            while (!options.isEmpty()) {
                ActMap.Node n = options.get(walk.nextInt(options.size()));
                if (n.kind() == ActMap.Kind.FIGHT) pathFights++;
                if (n.kind() == ActMap.Kind.ELITE) pathElites++;
                options = map.choices(n.id());
            }
            paths++;
        }
        System.out.println("    typical path: " + String.format("%.1f", pathFights / (double) paths) + " fights, "
            + String.format("%.1f", pathElites / (double) paths) + " elites, + boss (design: about 4 + 1 + boss)");
        check("300 maps follow the rules: 10 floors + boss; floor 1 fights, floor 6 treasure, floor 10 rest; "
            + "no elite before floor 4 or twice in a row; paths don't cross; every node reachable and leads to the boss " + problems,
            bad == 0);
        check("Fights get enemies by tier (from another plane if the act's has none): floors 1-3 of act 1 easy, elites elite",
            m.floor(1).stream().allMatch(n -> n.encounter().startsWith("lorwyn/easy/"))
                && m.nodes().stream().filter(n -> n.kind() == ActMap.Kind.ELITE).allMatch(n -> n.encounter().equals("lorwyn/elite/d")));
        check("A missing tier falls back (no lorwyn boss: the zendikar one)", m.boss().encounter().equals("zendikar/boss/z"));

        // The session: moving on the map.
        SaveStore store = new SaveStore(dir);
        RunSession s = RunSession.start(store, new RunSession.NewRun("Red mage", "MAPSEED", 5, 0, List.of("Shock"), List.of(), List.of()), FAKE);
        check("A new run starts before floor 1 of act 1's map", s.map() != null && s.map().act() == 1 && s.currentNode() == null
            && s.choices().stream().allMatch(n -> n.floor() == 1));
        boolean refused;
        try {
            s.enterMapNode(s.map().boss().id());
            refused = false;
        } catch (IllegalArgumentException e) {
            refused = true;
        }
        check("A node that isn't connected can't be entered", refused);
        ActMap.Node first = s.choices().get(0);
        s.record(new RunChange.Gold(7));
        s.enterMapNode(first.id());
        RunState saved = store.loadRun().orElseThrow();
        check("Entering a node saves: the node, floor 1, and the changes made before it", saved.node.equals(first.id())
            && saved.floor == 1 && saved.gold == 7 && saved.map != null);
        RunSession back = RunSession.resume(store).orElseThrow();
        back.useEncounters(FAKE);
        check("Loading keeps the same map and node", SaveStore.GSON.toJson(back.map()).equals(SaveStore.GSON.toJson(s.map()))
            && back.currentNode().id().equals(first.id()));
        // Walk to the boss.
        while (s.currentNode().kind() != ActMap.Kind.BOSS) {
            s.enterMapNode(s.choices().get(0).id());
        }
        check("The walk reaches the boss on floor 11", s.currentNode().floor() == 11 && s.choices().isEmpty() && !s.atFinalBoss());
        ActMap act1 = s.map();
        s.startNextAct();
        saved = store.loadRun().orElseThrow();
        check("Beating the boss starts act 2 on a new map, before its first floor", saved.act == 2 && saved.floor == 0
            && saved.node.isEmpty() && saved.map.act() == 2 && !SaveStore.GSON.toJson(saved.map).equals(SaveStore.GSON.toJson(act1)));
        s.startNextAct();
        while (s.currentNode() == null || s.currentNode().kind() != ActMap.Kind.BOSS) {
            s.enterMapNode(s.choices().get(0).id());
        }
        check("Act 3's boss is the final boss", s.atFinalBoss());

        // A save from before maps: a map is made, the old placeholder node is dropped.
        RunState old = sampleRun();
        old.map = null;
        old.node = "a1-f2";
        store.saveRun(old);
        RunSession oldRun = RunSession.resume(store).orElseThrow();
        oldRun.useEncounters(FAKE);
        check("A save without a map gets one (start of the act)", oldRun.map() != null && oldRun.saved().node.isEmpty()
            && store.loadRun().orElseThrow().map != null);
    }

    /** What's wrong with a map, or null. */
    private static String mapProblem(ActMap map) {
        if (map.boss() == null || map.boss().floor() != MapGenerator.FLOORS + 1) return "no boss on floor 11";
        if (map.floor(1).size() < 2) return "fewer than 2 starting nodes";
        for (ActMap.Node n : map.nodes()) {
            if (n.column() < 0 || n.column() >= map.columns()) return n.id() + " outside the grid";
            if (n.floor() == 1 && n.kind() != ActMap.Kind.FIGHT) return n.id() + " floor 1 not a fight";
            if (n.floor() == MapGenerator.TREASURE_FLOOR && n.kind() != ActMap.Kind.TREASURE) return n.id() + " not treasure";
            if (n.floor() == MapGenerator.FLOORS && (n.kind() != ActMap.Kind.REST || !n.next().equals(List.of(map.boss().id())))) {
                return n.id() + " floor 10 not a rest site leading to the boss";
            }
            if (n.kind() == ActMap.Kind.ELITE && n.floor() < MapGenerator.FIRST_ELITE_FLOOR) return n.id() + " elite too early";
            if (n.kind() != ActMap.Kind.BOSS && n.next().isEmpty()) return n.id() + " leads nowhere";
            if (n.floor() > 1 && map.parents(n.id()).isEmpty()) return n.id() + " can't be reached";
            for (String to : n.next()) {
                ActMap.Node t = map.node(to);
                if (t == null || t.floor() != n.floor() + 1) return n.id() + " -> " + to + " skips a floor";
                if (n.kind() == ActMap.Kind.ELITE && t.kind() == ActMap.Kind.ELITE) return n.id() + " elite twice in a row";
                if (t.kind() != ActMap.Kind.BOSS && Math.abs(t.column() - n.column()) > 1) return n.id() + " -> " + to + " jumps columns";
            }
        }
        // Crossing: a -> b and c -> d on the same floor with a < c but b > d.
        for (ActMap.Node a : map.nodes()) {
            for (ActMap.Node c : map.floor(a.floor())) {
                if (c.column() <= a.column() || a.kind() == ActMap.Kind.BOSS) continue;
                for (String b : a.next()) {
                    for (String d : c.next()) {
                        ActMap.Node nb = map.node(b);
                        ActMap.Node nd = map.node(d);
                        if (nb.kind() != ActMap.Kind.BOSS && nb.column() > nd.column()) return a.id() + " and " + c.id() + " paths cross";
                    }
                }
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ fights from the run

    private static void fights(Path dir) throws Exception {
        CardDb db = ForgeEngine.initialize();
        DeckLibrary decks = new DeckLibrary(db);
        Encounter enc = EncounterLibrary.load(db).get(Presets.FIRST_ENCOUNTER);
        List<String> starter = decks.cardList(Presets.STARTER_DECK);
        check("Starter deck as a card list (60 cards)", starter.size() == 60);

        // Copies: the deck list registered for a fight doesn't follow later changes, and every
        // fight gets its own deck.
        List<String> list = new ArrayList<>(starter);
        decks.put("Copy test", list);
        list.add("Fireball");
        var d1 = decks.get("Copy test");
        var d2 = decks.get("Copy test");
        check("A fight's deck is a copy of the list (60 cards, separate deck objects)",
            d1.getMain().countAll() == 60 && d1 != d2 && d1.getMain() != d2.getMain());
        check("Unknown cards in a run deck are reported", decks.put("Bad", List.of("Shock", "No Such Card")).equals(List.of("No Such Card")));

        SaveStore store = new SaveStore(dir);
        RunSession session = RunSession.start(store, new RunSession.NewRun("Red mage", "", 5, 0, starter,
            List.of("Keepsake Mint", "Hearty Ration"), List.of("Flask of Embers")));
        session.record(new RunChange.ChangeStart(new StartModifiers(0, 0, List.of(), List.of("Fireball"), -1)));
        session.enterNode("a1-f1-n0", 1, 1);
        RunState run = session.saved();
        check("Run start: Hearty Ration adds 2 life (22)", RunFights.playerSide(run, "You", Presets.encounterPlayer().look(), decks)
            .side().startingLife() == 22);

        int runs = 3;
        int handOk = 0;
        int goldSeen = 0;
        int consumableOk = 0;
        int tempOk = 0;
        int thresholdOk = 0;
        for (int i = 0; i < runs; i++) {
            MatchSetup setup = RunFights.setup(run, enc, "You", Presets.encounterPlayer().look(), decks);
            setup = setup.withYou(setup.you().withController(MatchSetup.Controller.AI));
            StartRules rules = new StartRules(setup);
            FightLedger ledger = new FightLedger("You", run.consumables, GritRule.STANDARD,
                RunFights.gritThresholdOffset(run, enc));
            int[] calls = {0};
            ledger.onThresholdReached(() -> calls[0]++);
            List<MatchSnapshot> snaps = Collections.synchronizedList(new ArrayList<>());
            MatchRunner r = new MatchRunner(MatchFactory.create(setup, db, decks, null, (y, p) -> false, rules),
                setup.you().name(), setup.enemy().name(), setup.you().look(), setup.enemy().look(), snaps::add);
            r.setNoDelay(true);
            r.setRevealEnemyHand(true);
            String youName = setup.you().name();
            r.setBeforeStart(game -> {
                rules.install(game);
                ledger.install(game);
                game.subscribeToEvents(new Tamper(game, youName));
            });
            r.start();
            r.join();
            MatchSnapshot t1 = snaps.stream().filter(s -> s.turn() == 1).findFirst().orElse(null);
            List<String> hand = t1 == null ? List.of() : t1.you().hand().stream().map(CardSnapshot::name).toList();
            // 6 cards (7 - 1), Fireball among them; a mulligan may leave fewer.
            if (hand.contains("Fireball") && hand.size() <= 6 && hand.size() >= 4) {
                handOk++;
            }
            List<RunChange> made = ledger.changes();
            long gold = made.stream().filter(c -> c.equals(new RunChange.Gold(5))).count();
            goldSeen += gold > 0 ? 1 : 0;
            if (made.contains(new RunChange.RemoveConsumable("Flask of Embers"))
                && made.stream().filter(c -> c instanceof RunChange.RemoveConsumable).count() == 1) {
                consumableOk++;
            }
            MatchSnapshot end = snaps.get(snaps.size() - 1);
            // 22 life (Hearty Ration): threshold 11. A lost fight (0 life) must have reached it, once.
            boolean reachedOk = ledger.threshold() == 11 && calls[0] == (ledger.thresholdReached() ? 1 : 0)
                && (end.you().life() > 0 || ledger.thresholdReached());
            if (reachedOk) {
                thresholdOk++;
            }
            if (made.stream().noneMatch(c -> c instanceof RunChange.AddCard)) {
                tempOk++;
            }
            MatchSnapshot last = snaps.get(snaps.size() - 1);
            System.out.println("    fight " + (i + 1) + ": opening hand " + hand + ", start life "
                + (t1 == null ? "?" : t1.you().startingLife()) + ", lasting changes " + made
                + ", problems " + rules.problems() + ledger.problems() + ", " + last.result());
            if (i == runs - 1) {
                boolean won = last.result().equals(youName + " wins");
                session.fightEnded(new GritRule.FightResult(won, enc.name(), false, last.you().startingLife(),
                    last.you().life(), ledger.thresholdReached()), made);
            }
        }
        check("Opening hand: 1 card fewer, with the starting-hand card (Fireball, not in the deck) (" + handOk + "/" + runs + ")",
            handOk == runs);
        check("A relic's \"Permanent: Gold 5\" effect is recorded (" + goldSeen + "/" + runs + ")", goldSeen == runs);
        check("A consumable leaving the command zone is recorded as used, once (" + consumableOk + "/" + runs + ")", consumableOk == runs);
        check("A card shuffled into the library by the enemy is not a lasting change (" + tempOk + "/" + runs + ")", tempOk == runs);
        check("The grit threshold is watched live: 11 for 22 life, reported once, always reached in a lost fight ("
            + thresholdOk + "/" + runs + ")", thresholdOk == runs);

        // Seeded fights: starting the node again deals the same opening hands; another node doesn't.
        List<List<String>> first = openingHands(db, decks, run, enc);
        List<List<String>> again = openingHands(db, decks, run, enc);
        RunState elsewhere = run.copy();
        elsewhere.node = "a1-f7";
        List<List<String>> other = openingHands(db, decks, elsewhere, enc);
        System.out.println("    seeded opening hands: " + first + " / again " + again + " / other node " + other);
        check("A seeded fight deals the same opening hands when the node is started again", first.equals(again)
            && !first.get(0).isEmpty());
        check("...and different ones at another node", !first.equals(other));
        RunFights.unseedFight();

        int goldBefore = session.saved().gold;
        RunState expected = session.current();
        session.enterNextFloor("a1-f2-n0");
        RunState saved = store.loadRun().orElseThrow();
        check("After the next node: the run's gold went up by the fight's lasting gold, the consumable is gone, the deck is the same 60",
            saved.gold > goldBefore && saved.gold == expected.gold && saved.consumables.isEmpty() && saved.deck.size() == 60
                && saved.deck.equals(starter));
    }

    /** Both players' opening hands (as dealt, sorted) in a seeded AI-vs-AI fight of the run's current node. */
    private static List<List<String>> openingHands(CardDb db, DeckLibrary decks, RunState run, Encounter enc)
            throws InterruptedException {
        MatchSetup setup = RunFights.setup(run, enc, "You", Presets.encounterPlayer().look(), decks);
        setup = setup.withYou(setup.you().withController(MatchSetup.Controller.AI));
        RunFights.seedFight(run, enc);
        StartRules rules = new StartRules(setup);
        List<List<String>> hands = new ArrayList<>();
        MatchRunner[] self = new MatchRunner[1];
        MatchRunner r = new MatchRunner(MatchFactory.create(setup, db, decks, null, (y, p) -> false, rules),
            setup.you().name(), setup.enemy().name(), setup.you().look(), setup.enemy().look(), snap -> { });
        self[0] = r;
        r.setNoDelay(true);
        r.setBeforeStart(game -> {
            rules.install(game);
            game.subscribeToEvents(new Object() {
                @Subscribe
                public void on(GameEvent e) {
                    if (e instanceof GameEventTurnBegan && hands.isEmpty()) {
                        for (Player p : game.getRegisteredPlayers()) {
                            List<String> h = new ArrayList<>(p.getCardsIn(ZoneType.Hand).stream().map(Card::getName).toList());
                            Collections.sort(h);
                            hands.add(h);
                        }
                        self[0].stop();
                    }
                }
            });
        });
        r.start();
        r.join();
        return hands;
    }

    /**
     * Plays the enemy's part on turn 2: shuffles a Lightning Bolt into the player's library
     * (should stay in this fight) and takes the player's consumable out of the command zone (as if
     * used, so the ledger sees it).
     */
    public static final class Tamper {
        private final Game game;
        private final String you;
        private boolean done;

        Tamper(Game game, String you) {
            this.game = game;
            this.you = you;
        }

        @Subscribe
        public void on(GameEvent e) {
            if (done || !(e instanceof GameEventTurnBegan tb) || tb.turnNumber() < 2) {
                return;
            }
            done = true;
            Player p = game.getRegisteredPlayers().stream().filter(x -> x.getName().equals(you)).findFirst().orElseThrow();
            Card bolt = StartRules.create("Lightning Bolt", p, game);
            game.getAction().moveToLibrary(bolt, null);
            p.shuffle(null);
            for (Card c : new ArrayList<>(p.getCardsIn(ZoneType.Command))) {
                if (c.getName().equals("Flask of Embers")) {
                    game.getAction().exile(c, null, null);
                }
            }
        }
    }

    // ------------------------------------------------------------------ helpers

    private static void deleteTree(Path dir) throws Exception {
        if (!Files.exists(dir)) {
            return;
        }
        try (var s = Files.walk(dir)) {
            for (Path p : s.sorted(Collections.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
    }

    private static void check(String d, boolean ok) {
        System.out.println((ok ? "  PASS  " : "  FAIL  ") + d);
        if (!ok) {
            failures++;
        }
    }

    @SuppressWarnings("unused")
    private static <T> T orNull(Optional<T> o) {
        return o.orElse(null);
    }

    private RunTest() { }
}
