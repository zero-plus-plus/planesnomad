package com.planesnomad.run;

/**
 * Grit: what fights cost and when the run ends. The owner's rule (2026-12-24) is
 * {@link #STANDARD}; it is the only place that decides it, so variations can be tried with
 * {@link RunSession#setGritRule}.
 *
 * <ul>
 *   <li>A run starts with 5 grit; at 0 the run is lost.</li>
 *   <li>Dropping to half your starting life in a fight costs 1 grit, but never your last one.
 *       The threshold is the starting life halved and rounded down (19 life: 9), plus threshold
 *       changes from relics, consumables, enemies and more. Healing afterwards gives nothing back.</li>
 *   <li>Losing the fight costs another grit. So a run is lost only by losing a fight with 1 grit left.</li>
 *   <li>Losing to a boss ends the run, however much grit is left.</li>
 * </ul>
 */
public interface GritRule {

    /** Grit a new run starts with. */
    int STARTING_GRIT = 5;

    /**
     * How a fight ended.
     *
     * @param won              the player won
     * @param enemy            who the enemy was
     * @param boss             the enemy was an act boss
     * @param startingLife     the player's life at the start of the fight
     * @param endLife          the player's life when it ended
     * @param thresholdReached the player's life reached the grit threshold during the fight
     */
    record FightResult(boolean won, String enemy, boolean boss, int startingLife, int endLife,
                       boolean thresholdReached) { }

    /** The life at or below which the player loses a grit in a fight. */
    int threshold(int startingLife, int offset);

    /** Grit change for reaching the threshold, with {@code grit} left before it. */
    int atThreshold(int grit);

    /** Grit change for the fight's result (after any threshold loss). */
    int atEnd(FightResult result);

    /** Whether the run is over: out of grit, or (with {@code last} not null) by that fight's result. */
    boolean runOver(RunState run, FightResult last);

    String describe();

    /** The owner's rule. */
    GritRule STANDARD = new GritRule() {
        public int threshold(int startingLife, int offset) {
            return Math.floorDiv(startingLife, 2) + offset;
        }

        public int atThreshold(int grit) {
            return grit > 1 ? -1 : 0;
        }

        public int atEnd(FightResult r) {
            return r.won() ? 0 : -1;
        }

        public boolean runOver(RunState run, FightResult last) {
            return run.grit <= 0 || (last != null && last.boss() && !last.won());
        }

        public String describe() {
            return "Half life costs 1 grit (never the last), losing costs 1 more, losing to a boss ends the run";
        }
    };
}
