package com.planesnomad.run;

import java.util.List;

/**
 * Run-wide numbers that relics and choices change outside fights (unlike {@link StartModifiers},
 * which change how a fight starts). Each source gives its own; they add up.
 * New run-wide numbers (shop prices, card choices offered, ...) go here.
 *
 * @param consumableSlots more or fewer consumable slots than {@link RunRules#BASE_CONSUMABLE_SLOTS}
 */
public record RunModifiers(int consumableSlots) {

    public static final RunModifiers NONE = new RunModifiers(0);

    public RunModifiers plus(RunModifiers other) {
        return other == null ? this : new RunModifiers(consumableSlots + other.consumableSlots);
    }

    public static RunModifiers sum(List<RunModifiers> all) {
        RunModifiers total = NONE;
        for (RunModifiers m : all) {
            total = total.plus(m);
        }
        return total;
    }

    public static RunModifiers consumableSlots(int n) {
        return new RunModifiers(n);
    }

    public String describe() {
        return consumableSlots == 0 ? "no change"
            : Math.abs(consumableSlots) + (consumableSlots > 0 ? " more" : " fewer") + " consumable slot" + (Math.abs(consumableSlots) == 1 ? "" : "s");
    }
}
