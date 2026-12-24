package com.planesnomad.run;

import com.planesnomad.relic.RelicCatalog;

import java.util.ArrayList;
import java.util.List;

/** Run-wide rules worked out from the run: its own modifiers plus its relics'. */
public final class RunRules {

    /** Consumable slots before relics and choices (the design doc: "you carry up to 3"). */
    public static final int BASE_CONSUMABLE_SLOTS = 3;

    /** The run's own modifiers plus those of its relics. */
    public static RunModifiers modifiers(RunState run) {
        List<RunModifiers> all = new ArrayList<>();
        all.add(run.modifiers);
        for (String relic : run.relics) {
            RelicCatalog.find(relic).ifPresent(info -> all.add(info.run()));
        }
        return RunModifiers.sum(all);
    }

    /** How many consumables the run can carry (never below 0). */
    public static int consumableSlots(RunState run) {
        return Math.max(0, BASE_CONSUMABLE_SLOTS + modifiers(run).consumableSlots());
    }

    /**
     * Whether another consumable fits. Consumables above the limit (e.g. after losing a relic that gave a
     * slot) are kept, but no new one fits until there's room.
     */
    public static boolean roomForConsumable(RunState run) {
        return run.consumables.size() < consumableSlots(run);
    }

    private RunRules() { }
}
