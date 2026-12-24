package com.planesnomad.run;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Everything kept between runs, saved in {@code saves/profile.json}: the player's name, past
 * runs and what is unlocked.
 */
public final class Profile {

    /** Format version of profile.json. */
    public static final int VERSION = 1;

    public int version = VERSION;
    public String playerName = "";
    public List<RunSummary> pastRuns = new ArrayList<>();
    public Set<String> unlockedCharacters = new LinkedHashSet<>();
    public Set<String> unlockedCards = new LinkedHashSet<>();
    public Set<String> unlockedConsumables = new LinkedHashSet<>();
    public Set<String> unlockedRelics = new LinkedHashSet<>();

    /** How a finished run is remembered. */
    public enum Result { WON, LOST, ABANDONED }

    /**
     * @param seed      the run's seed code
     * @param character who was played
     * @param result    how it ended
     * @param act       act reached
     * @param floor     floor reached
     * @param endedBy   what ended it (the enemy that took the last grit, "Gave up", ...), may be empty
     * @param deckSize  cards in the deck at the end
     * @param relics    relics at the end
     * @param endedAt   when (ISO-8601, UTC)
     */
    public record RunSummary(String seed, String character, Result result, int act, int floor, String endedBy,
                             int deckSize, List<String> relics, String endedAt) {
        public RunSummary {
            relics = relics == null ? List.of() : List.copyOf(relics);
        }
    }

    public Profile copy() {
        return SaveStore.GSON.fromJson(SaveStore.GSON.toJson(this), Profile.class);
    }

    Profile normalize() {
        playerName = playerName == null ? "" : playerName;
        pastRuns = pastRuns == null ? new ArrayList<>() : new ArrayList<>(pastRuns);
        unlockedCharacters = set(unlockedCharacters);
        unlockedCards = set(unlockedCards);
        unlockedConsumables = set(unlockedConsumables);
        unlockedRelics = set(unlockedRelics);
        return this;
    }

    private static Set<String> set(Set<String> s) {
        return s == null ? new LinkedHashSet<>() : new LinkedHashSet<>(s);
    }
}
