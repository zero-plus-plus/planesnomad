package com.planesnomad.run;

import java.util.ArrayList;
import java.util.List;

/**
 * One run in progress, as saved in {@code saves/run.json}. This is the state at the START of
 * the current map node: what happens inside the node (a fight, an event) collects as
 * {@link RunChange}s and is written only when the next node is chosen ({@link RunSession}).
 *
 * A fight never gets this object: it gets copies of the deck and relics ({@link RunFights}), so
 * whatever happens in the fight stays in the fight unless it is a {@link RunChange}.
 */
public final class RunState {

    /** Format version of run.json; raise it when the format changes (and convert old saves in {@link SaveStore}). */
    public static final int VERSION = 1;

    public int version = VERSION;
    /** The character played (unlocked characters are in the {@link Profile}). */
    public String character = "";
    /** The run's seed code (stored now; seeded random choices come later). */
    public String seed = "";
    public int act = 1;
    /** Floor within the act (0 = not on the map yet). */
    public int floor = 0;
    /** The current act's map (made from the seed when the act starts, then kept). */
    public ActMap map;
    /** Where the run is on the map: the id of the current node ("" = start of the act, no node yet). */
    public String node = "";
    /** Every node visited so far, in order. */
    public List<String> visitedNodes = new ArrayList<>();
    public int grit;
    public int gold;
    /** The deck, one entry per card ("Shock"); a fight plays a copy. */
    public List<String> deck = new ArrayList<>();
    /** Relics (names of their command-zone cards, see RelicCatalog). */
    public List<String> relics = new ArrayList<>();
    /** Consumables (names of their command-zone cards). */
    public List<String> consumables = new ArrayList<>();
    /** Start changes the run itself has picked up (events, choices); relics and the encounter add theirs. */
    public StartModifiers start = StartModifiers.NONE;
    /** Run-wide changes the run itself has picked up (e.g. consumable slots); relics add theirs ({@link RunRules}). */
    public RunModifiers modifiers = RunModifiers.NONE;
    /** What happened in the run: fights, rewards, events and the choices made. */
    public List<RunEvent> history = new ArrayList<>();

    /** A deep copy (nothing shared with this one). */
    public RunState copy() {
        return SaveStore.GSON.fromJson(SaveStore.GSON.toJson(this), RunState.class);
    }

    /** Fills in what an older or hand-edited file left out. */
    RunState normalize() {
        character = character == null ? "" : character;
        seed = seed == null ? "" : seed;
        node = node == null ? "" : node;
        visitedNodes = visitedNodes == null ? new ArrayList<>() : new ArrayList<>(visitedNodes);
        deck = deck == null ? new ArrayList<>() : new ArrayList<>(deck);
        relics = relics == null ? new ArrayList<>() : new ArrayList<>(relics);
        consumables = consumables == null ? new ArrayList<>() : new ArrayList<>(consumables);
        start = start == null ? StartModifiers.NONE : start;
        modifiers = modifiers == null ? RunModifiers.NONE : modifiers;
        history = history == null ? new ArrayList<>() : new ArrayList<>(history);
        return this;
    }
}
