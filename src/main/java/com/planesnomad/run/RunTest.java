package com.planesnomad.run;

import com.google.common.eventbus.Subscribe;
import com.planesnomad.ForgeEngine;
import com.planesnomad.encounter.Encounter;
import com.planesnomad.encounter.EncounterLibrary;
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
 * potion used, a card shuffled in by the enemy staying in the fight).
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
            gritRules();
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
        run.potions.add("Flask of Embers");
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
                "AddRelic Hearty Ration", "RemovePotion Flask of Embers", "Life -1", "StartWith token:r_1_1_goblin",
                "Unlock Card Fireball")) {
            RunChange.parse(t).apply(run, p);
        }
        check("Changes apply: deck, gold never below 0, grit, relics, potions",
            run.deck.equals(List.of("Shock", "Mountain", "Fireball")) && run.gold == 0 && run.grit == 3
                && run.relics.equals(List.of("Ember Charm", "Hearty Ration")) && run.potions.isEmpty());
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

        // The owner's example: enter with 5 grit, lose 1, get a card and gold.
        s.fightEnded(new GritRule.FightResult(false, "Merfolk Tidecaller", "easy", 20, 0, 0), List.of());
        s.rewardsTaken(25, List.of("Fireball"), List.of(), List.of());
        RunState now = s.current();
        check("The screens see the changes at once (4 grit, 25 gold, Fireball)",
            now.grit == 4 && now.gold == 25 && now.deck.contains("Fireball"));
        RunState disk = store.loadRun().orElseThrow();
        check("...but run.json is unchanged until the next node", disk.grit == 5 && disk.gold == 0 && !disk.deck.contains("Fireball"));
        check("A second fight end in the same node isn't counted twice",
            s.fightEnded(new GritRule.FightResult(false, "Merfolk Tidecaller", "easy", 20, 0, 0), List.of()) == 0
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
            lines.contains("Lost to Merfolk Tidecaller (0/20 life)") && lines.contains("Added Fireball to the deck")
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
        s.fightEnded(new GritRule.FightResult(false, "Merfolk Tidecaller", "easy", 20, 0, 0), List.of());
        s.record(new RunChange.Unlock(RunChange.Unlock.Kind.CARD, "Fireball"));
        check("Out of grit: the run is over", s.isOver());
        Profile.RunSummary sum = s.endRun(Profile.Result.LOST, "Merfolk Tidecaller");
        Profile p = store.loadProfile();
        check("The ended run is in past runs and run.json is gone",
            !store.hasRun() && p.pastRuns.size() == 1 && p.pastRuns.get(0).equals(sum) && sum.endedBy().equals("Merfolk Tidecaller"));
        check("Unlocks from the last node are kept", p.unlockedCards.contains("Fireball"));
    }

    // ------------------------------------------------------------------ grit rules

    private static void gritRules() {
        GritRule r = GritRule.LOSE_ONE_ON_DEFEAT;
        check("Working rule: a loss costs 1 grit, a win nothing",
            r.gritChange(new GritRule.FightResult(false, "X", "", 20, 0, 0)) == -1
                && r.gritChange(new GritRule.FightResult(true, "X", "", 20, 1, 0)) == 0);
        GritRule t = GritRule.lifeThreshold(5);
        check("Variation: a win below 5 life costs 1 grit; the threshold offset moves it",
            t.gritChange(new GritRule.FightResult(true, "X", "", 20, 4, 0)) == -1
                && t.gritChange(new GritRule.FightResult(true, "X", "", 20, 6, 0)) == 0
                && t.gritChange(new GritRule.FightResult(true, "X", "", 20, 4, -2)) == 0);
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
        int potionOk = 0;
        int tempOk = 0;
        for (int i = 0; i < runs; i++) {
            MatchSetup setup = RunFights.setup(run, enc, "You", Presets.encounterPlayer().look(), decks);
            setup = setup.withYou(setup.you().withController(MatchSetup.Controller.AI));
            StartRules rules = new StartRules(setup);
            FightLedger ledger = new FightLedger("You", run.potions);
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
            if (made.contains(new RunChange.RemovePotion("Flask of Embers"))
                && made.stream().filter(c -> c instanceof RunChange.RemovePotion).count() == 1) {
                potionOk++;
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
                session.fightEnded(new GritRule.FightResult(won, enc.name(), "easy", last.you().startingLife(),
                    last.you().life(), RunFights.modifiers(run).gritThresholdOffset()), made);
            }
        }
        check("Opening hand: 1 card fewer, with the starting-hand card (Fireball, not in the deck) (" + handOk + "/" + runs + ")",
            handOk == runs);
        check("A relic's \"Permanent: Gold 5\" effect is recorded (" + goldSeen + "/" + runs + ")", goldSeen == runs);
        check("A potion leaving the command zone is recorded as used, once (" + potionOk + "/" + runs + ")", potionOk == runs);
        check("A card shuffled into the library by the enemy is not a lasting change (" + tempOk + "/" + runs + ")", tempOk == runs);

        int goldBefore = session.saved().gold;
        RunState expected = session.current();
        session.enterNextFloor("a1-f2-n0");
        RunState saved = store.loadRun().orElseThrow();
        check("After the next node: the run's gold went up by the fight's lasting gold, the potion is gone, the deck is the same 60",
            saved.gold > goldBefore && saved.gold == expected.gold && saved.potions.isEmpty() && saved.deck.size() == 60
                && saved.deck.equals(starter));
    }

    /**
     * Plays the enemy's part on turn 2: shuffles a Lightning Bolt into the player's library
     * (should stay in this fight) and takes the player's potion out of the command zone (as if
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
