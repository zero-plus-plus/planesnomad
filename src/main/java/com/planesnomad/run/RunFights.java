package com.planesnomad.run;

import com.planesnomad.encounter.Encounter;
import com.planesnomad.gui.model.PlayerLook;
import com.planesnomad.match.DeckLibrary;
import com.planesnomad.match.MatchSetup;
import com.planesnomad.relic.RelicCatalog;

import java.util.ArrayList;
import java.util.List;

/**
 * Builds a fight from the run. The fight gets COPIES: a deck built from the run's card list,
 * and the names of its relics and consumables. Whatever happens in the fight (an enemy shuffling
 * cards into your library, a relic used up) stays in the fight; only {@link RunChange}s (see
 * {@link FightLedger}) reach the run, and only when the next node is chosen.
 */
public final class RunFights {

    /** Starting life before start changes. */
    public static final int BASE_LIFE = 20;

    /** The name the run's deck gets in the deck library. */
    public static String deckName(String player) {
        return "Run deck: " + player;
    }

    /** The run's start changes plus those of its relics (the encounter adds its own in {@link Encounter#setup}). */
    public static StartModifiers modifiers(RunState run) {
        List<StartModifiers> all = new ArrayList<>();
        all.add(run.start);
        for (String relic : run.relics) {
            RelicCatalog.find(relic).ifPresent(info -> all.add(info.start()));
        }
        return StartModifiers.sum(all);
    }

    /**
     * The player's side of the table for a fight: the run's deck (a copy, registered in
     * {@code decks}), life and start from {@link #modifiers}, relics and consumables in the command zone.
     *
     * @return the side, and the deck entries the card database doesn't know (left out)
     */
    public static PlayerSide playerSide(RunState run, String name, PlayerLook look, DeckLibrary decks) {
        List<String> unknown = decks.put(deckName(name), run.deck);
        StartModifiers m = modifiers(run);
        List<String> command = new ArrayList<>(run.relics);
        command.addAll(run.consumables);
        MatchSetup.Start start = new MatchSetup.Start(List.of(), m.battlefield(), List.of(), m.hand(), m.handSize());
        MatchSetup.Side side = new MatchSetup.Side(name, MatchSetup.Controller.PERSON, deckName(name),
            Math.max(1, BASE_LIFE + m.life()), command, look, start);
        return new PlayerSide(side, unknown);
    }

    public record PlayerSide(MatchSetup.Side side, List<String> unknownCards) { }

    /** The fight against an encounter, with the player's side from the run. */
    public static MatchSetup setup(RunState run, Encounter e, String name, PlayerLook look, DeckLibrary decks) {
        return e.setup(playerSide(run, name, look, decks).side());
    }

    /**
     * Seeds the game engine's randomness for this node's fight (shuffles, coin flips, the AI's
     * random picks): starting the node again gives the same opening shuffle and hands. Call it
     * before creating the match. (What happens later can still differ when the player plays
     * differently, as in Slay the Spire.)
     */
    public static void seedFight(RunState run, Encounter e) {
        forge.util.MyRandom.setRandom(RunRandom.of(run.seed, RunRandom.FIGHT, run.node, e == null ? "" : e.id()));
    }

    /** Unseeded engine randomness again (test matches outside a run). */
    public static void unseedFight() {
        forge.util.MyRandom.setRandom(new java.util.Random());
    }

    /** The encounter files as the map generator's source of enemies (by plane and tier). */
    public static MapGenerator.Encounters encounters(com.planesnomad.encounter.EncounterLibrary lib) {
        return new MapGenerator.Encounters() {
            public List<String> planes() {
                java.util.TreeSet<String> out = new java.util.TreeSet<>();
                lib.all().forEach(e -> out.add(e.plane()));
                return List.copyOf(out);
            }

            public List<String> ids(String plane, String tier) {
                List<String> out = new ArrayList<>();
                for (Encounter e : lib.all()) {
                    if (e.plane().equals(plane) && e.tier().name().equalsIgnoreCase(tier)) {
                        out.add(e.id());
                    }
                }
                java.util.Collections.sort(out);
                return out;
            }
        };
    }

    /** The player's grit-threshold change for a fight: the run's, its relics' and the encounter's. */
    public static int gritThresholdOffset(RunState run, Encounter e) {
        return modifiers(run).gritThresholdOffset() + (e == null ? 0 : e.playerGritThreshold());
    }

    /** True for a consumable (kept in the run's consumables, not its relics). */
    public static boolean isConsumable(String name) {
        return RelicCatalog.find(name).map(i -> i.kind() == com.planesnomad.gui.model.RelicSnapshot.Kind.CONSUMABLE)
            .orElse(false);
    }

    private RunFights() { }
}
