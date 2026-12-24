package com.planesnomad.run;

/**
 * What a fight costs in grit, and when the run is over. NOT FINAL: the owner may try other
 * rules (life thresholds, more grit for bosses, ...), so this is the only place that decides it.
 * Pick one with {@link RunSession#setGritRule}.
 */
public interface GritRule {

    /** Grit the player starts a run with (placeholder until decided). */
    int STARTING_GRIT = 5;

    /**
     * How a fight ended, with what a rule might look at.
     *
     * @param won                 the player won
     * @param enemy               who the enemy was
     * @param tier                encounter tier ("easy", "hard", "elite", "boss"), may be empty
     * @param startingLife        the player's life at the start of the fight
     * @param endLife             the player's life when it ended
     * @param gritThresholdOffset the run's total grit-threshold offset (start modifiers)
     */
    record FightResult(boolean won, String enemy, String tier, int startingLife, int endLife,
                       int gritThresholdOffset) { }

    /** Grit gained (positive) or lost (negative) for this fight. */
    int gritChange(FightResult result);

    /** Whether the run ends with this much grit left. */
    default boolean runOver(RunState run) {
        return run.grit <= 0;
    }

    String describe();

    /** Current working rule: losing a fight costs 1 grit; winning costs nothing. */
    GritRule LOSE_ONE_ON_DEFEAT = new GritRule() {
        public int gritChange(FightResult r) {
            return r.won() ? 0 : -1;
        }
        public String describe() {
            return "Losing a fight costs 1 grit";
        }
    };

    /**
     * A variation to try: also lose 1 grit for winning while below a life threshold
     * (default threshold 5, moved by the grit-threshold offset).
     */
    static GritRule lifeThreshold(int threshold) {
        return new GritRule() {
            public int gritChange(FightResult r) {
                if (!r.won()) {
                    return -1;
                }
                return r.endLife() < threshold + r.gritThresholdOffset() ? -1 : 0;
            }
            public String describe() {
                return "Losing a fight, or winning below " + threshold + " life, costs 1 grit";
            }
        };
    }
}
