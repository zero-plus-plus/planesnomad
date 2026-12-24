package com.planesnomad.run;

import java.io.IOException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Random;

/**
 * A run being played: the saved state (as of the start of the current map node) plus the
 * changes made since ({@link RunChange}s from the fight, its rewards, an event's choices).
 *
 * The save is written only when the next node is chosen ({@link #enterNode}). Quitting before
 * that ({@link #discardPending}, or just closing the game) loses those changes, so loading puts
 * the player back at the exact start of the node they were in.
 *
 * Example: the player enters a fight with 5 grit, loses 1, and takes a card and 25 gold. Until
 * they pick the next node, run.json still says 5 grit and the old deck and gold; picking the
 * next node writes 4 grit, the card and the gold.
 */
public final class RunSession {

    private final SaveStore store;
    private Profile profile;
    private RunState saved;
    private final List<RunChange> pending = new ArrayList<>();
    private GritRule gritRule = GritRule.LOSE_ONE_ON_DEFEAT;
    private boolean fightRecorded;

    private RunSession(SaveStore store, Profile profile, RunState saved) {
        this.store = store;
        this.profile = profile;
        this.saved = saved;
    }

    /**
     * What a new run starts with.
     *
     * @param seed seed code; empty = a new random one
     */
    public record NewRun(String character, String seed, int grit, int gold, List<String> deck,
                         List<String> relics, List<String> potions) {
        public NewRun {
            deck = deck == null ? List.of() : List.copyOf(deck);
            relics = relics == null ? List.of() : List.copyOf(relics);
            potions = potions == null ? List.of() : List.copyOf(potions);
        }
    }

    /** Starts a new run and saves it right away (replacing a run in progress, if any). */
    public static RunSession start(SaveStore store, NewRun setup) throws IOException, SaveStore.SaveException {
        Profile profile = store.loadProfile();
        RunState run = new RunState();
        run.character = setup.character() == null ? "" : setup.character();
        run.seed = setup.seed() == null || setup.seed().isBlank() ? newSeed(new Random()) : setup.seed();
        run.grit = setup.grit();
        run.gold = setup.gold();
        run.deck.addAll(setup.deck());
        run.relics.addAll(setup.relics());
        run.potions.addAll(setup.potions());
        run.history.add(new RunEvent(run.act, run.floor, run.node, "start",
            "Started a run" + (run.character.isEmpty() ? "" : " as " + run.character) + " (seed " + run.seed + ")"));
        store.saveRun(run);
        if (!run.character.isEmpty() && profile.unlockedCharacters.add(run.character)) {
            store.saveProfile(profile);
        }
        return new RunSession(store, profile, run);
    }

    /** The saved run, back at the start of its node; empty if there is none. */
    public static Optional<RunSession> resume(SaveStore store) throws SaveStore.SaveException {
        Optional<RunState> run = store.loadRun();
        if (run.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new RunSession(store, store.loadProfile(), run.get()));
    }

    /** A seed code: 10 letters and digits, easy to read out and type (no 0/O, 1/I). */
    public static String newSeed(Random random) {
        String chars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 10; i++) {
            sb.append(chars.charAt(random.nextInt(chars.length())));
        }
        return sb.toString();
    }

    public void setGritRule(GritRule rule) {
        gritRule = rule;
    }

    public GritRule gritRule() {
        return gritRule;
    }

    public SaveStore store() {
        return store;
    }

    /** The run as saved (start of the current node). A copy: changing it changes nothing. */
    public RunState saved() {
        return saved.copy();
    }

    /** The run with this node's changes so far (what the screens show). A copy. */
    public RunState current() {
        RunState now = saved.copy();
        Profile p = profile.copy();
        for (RunChange c : pending) {
            c.apply(now, p);
        }
        return now;
    }

    public Profile profile() {
        return profile.copy();
    }

    /** Changes made in this node, not saved yet. */
    public List<RunChange> pending() {
        return List.copyOf(pending);
    }

    /** Adds changes made in this node (saved when the next node is chosen). */
    public void record(RunChange... changes) {
        pending.addAll(List.of(changes));
    }

    public void record(List<? extends RunChange> changes) {
        pending.addAll(changes);
    }

    /**
     * A fight in this node ended: notes the result, applies the {@link GritRule}, and adds the
     * lasting changes the fight made (cards that say "permanently", potions used, ...).
     * Only the first call per node counts (e.g. the end screen shown twice).
     *
     * @return the grit change
     */
    public int fightEnded(GritRule.FightResult result, List<RunChange> fromFight) {
        if (fightRecorded) {
            return 0;
        }
        fightRecorded = true;
        pending.add(new RunChange.Note("fight", (result.won() ? "Won against " : "Lost to ") + result.enemy()
            + " (" + result.endLife() + "/" + result.startingLife() + " life)"));
        pending.addAll(fromFight);
        int grit = gritRule.gritChange(result);
        if (grit != 0) {
            pending.add(new RunChange.Grit(grit));
        }
        return grit;
    }

    /** Rewards picked on the reward screen. */
    public void rewardsTaken(int gold, List<String> cards, List<String> relics, List<String> potions) {
        if (gold != 0) {
            pending.add(new RunChange.Gold(gold));
        }
        cards.forEach(c -> pending.add(new RunChange.AddCard(c)));
        relics.forEach(r -> pending.add(new RunChange.AddRelic(r)));
        potions.forEach(p -> pending.add(new RunChange.AddPotion(p)));
    }

    /** True when the run has ended by the grit rule (with this node's changes counted). */
    public boolean isOver() {
        return gritRule.runOver(current());
    }

    /**
     * The player chose the next map node: this node's changes become part of the run, the run
     * moves to the new node, and both files are saved.
     */
    public void enterNode(String nodeId, int act, int floor) throws IOException {
        RunState next = commitPending();
        next.node = nodeId;
        next.act = act;
        next.floor = floor;
        next.visitedNodes.add(nodeId);
        store.saveRun(next);
        store.saveProfile(profile);
        saved = next;
    }

    /** Moves one floor up in the same act. */
    public void enterNextFloor(String nodeId) throws IOException {
        enterNode(nodeId, saved.act, saved.floor + 1);
    }

    /** Save and quit: this node's changes are dropped; loading starts the node again. */
    public void discardPending() {
        pending.clear();
        fightRecorded = false;
    }

    /**
     * The run ended (won, out of grit, or given up): this node's changes are counted, the run
     * goes into the profile's past runs, and run.json is removed.
     */
    public Profile.RunSummary endRun(Profile.Result result, String endedBy) throws IOException {
        RunState last = commitPending();
        Profile.RunSummary summary = new Profile.RunSummary(last.seed, last.character, result, last.act, last.floor,
            endedBy == null ? "" : endedBy, last.deck.size(), last.relics,
            Instant.now().truncatedTo(ChronoUnit.SECONDS).toString());
        profile.pastRuns.add(summary);
        store.saveProfile(profile);
        store.deleteRun();
        saved = last;
        return summary;
    }

    /** Applies this node's changes to a copy of the saved run (and to the profile), with history lines. */
    private RunState commitPending() {
        RunState next = saved.copy();
        for (RunChange c : pending) {
            c.apply(next, profile);
            String kind = c instanceof RunChange.Note n ? n.kind() : "change";
            next.history.add(new RunEvent(saved.act, saved.floor, saved.node, kind, c.describe()));
        }
        pending.clear();
        fightRecorded = false;
        return next;
    }
}
