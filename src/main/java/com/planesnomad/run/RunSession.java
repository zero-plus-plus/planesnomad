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
    private GritRule gritRule = GritRule.STANDARD;
    private boolean fightRecorded;
    /** The grit threshold was reached in this node's fight (its grit loss is pending). */
    private boolean thresholdRecorded;
    /** Grit gained or lost in this node's fight (threshold and result). */
    private int fightGrit;
    /** The result of this node's fight, for {@link #isOver} (a lost boss fight ends the run). */
    private GritRule.FightResult lastFight;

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
                         List<String> relics, List<String> consumables) {
        public NewRun {
            deck = deck == null ? List.of() : List.copyOf(deck);
            relics = relics == null ? List.of() : List.copyOf(relics);
            consumables = consumables == null ? List.of() : List.copyOf(consumables);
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
        run.consumables.addAll(setup.consumables());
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

    /** The life at or below which the player loses a grit in a fight starting at this life. */
    public int gritThreshold(int startingLife, int offset) {
        return gritRule.threshold(startingLife, offset);
    }

    /**
     * The player's life reached the grit threshold in this node's fight (called the moment it
     * happens, so the top bar shows it): costs grit by the {@link GritRule}. Only once per node;
     * healing afterwards gives nothing back.
     *
     * @return the grit change (0 if already counted, or if it would take the last grit)
     */
    public int thresholdReached() {
        if (thresholdRecorded || fightRecorded) {
            return 0;
        }
        thresholdRecorded = true;
        int grit = gritRule.atThreshold(current().grit);
        pending.add(new RunChange.Note("fight", "Dropped to half life" + (grit == 0 ? " (the last grit is kept)" : "")));
        if (grit != 0) {
            pending.add(new RunChange.Grit(grit));
        }
        fightGrit += grit;
        return grit;
    }

    /**
     * A fight in this node ended: the threshold loss (if not counted yet), the result's grit by
     * the {@link GritRule}, and the lasting changes the fight made (cards that say
     * "permanently", consumables used, ...). Only the first call per node counts.
     *
     * @return all grit gained or lost in this fight (threshold and result)
     */
    public int fightEnded(GritRule.FightResult result, List<RunChange> fromFight) {
        if (fightRecorded) {
            return fightGrit;
        }
        if (result.thresholdReached()) {
            thresholdReached();
        }
        fightRecorded = true;
        lastFight = result;
        pending.add(new RunChange.Note("fight", (result.won() ? "Won against " : "Lost to ") + result.enemy()
            + (result.boss() ? " (boss)" : "") + " (" + result.endLife() + "/" + result.startingLife() + " life)"));
        pending.addAll(fromFight);
        int grit = gritRule.atEnd(result);
        if (grit != 0) {
            pending.add(new RunChange.Grit(grit));
        }
        fightGrit += grit;
        return fightGrit;
    }

    /** Rewards picked on the reward screen. */
    public void rewardsTaken(int gold, List<String> cards, List<String> relics, List<String> consumables) {
        if (gold != 0) {
            pending.add(new RunChange.Gold(gold));
        }
        cards.forEach(c -> pending.add(new RunChange.AddCard(c)));
        relics.forEach(r -> pending.add(new RunChange.AddRelic(r)));
        consumables.forEach(p -> pending.add(new RunChange.AddConsumable(p)));
    }

    /** True when the run has ended by the grit rule (with this node's changes and fight counted). */
    public boolean isOver() {
        return gritRule.runOver(current(), lastFight);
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
        resetNode();
    }

    private void resetNode() {
        fightRecorded = false;
        thresholdRecorded = false;
        fightGrit = 0;
        lastFight = null;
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
            String detail = c.describe();
            if (c instanceof RunChange.AddConsumable p && !RunRules.roomForConsumable(next)) {
                detail = "No room for consumable " + p.consumable() + " (all " + RunRules.consumableSlots(next) + " slots full)";
            }
            c.apply(next, profile);
            String kind = c instanceof RunChange.Note n ? n.kind() : "change";
            next.history.add(new RunEvent(saved.act, saved.floor, saved.node, kind, detail));
        }
        pending.clear();
        resetNode();
        return next;
    }
}
