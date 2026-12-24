package com.planesnomad.run;

import java.nio.charset.StandardCharsets;
import java.util.Random;

/**
 * The run's predetermined randomness (Slay the Spire style). Every random choice in a run comes
 * from {@link #of}: the run's seed, what the choice is for, and where in the run it happens. The
 * same seed, purpose and place always give the same numbers, so reloading a save can't reroll an
 * outcome (same rewards, same map, same opening shuffle), and a shared seed gives the same run.
 *
 * Each purpose has its own stream: rolling rewards never shifts the map or a fight's shuffle.
 *
 * Purposes in use: {@link #MAP} (per act), {@link #REWARDS} and {@link #FIGHT} (per node).
 */
public final class RunRandom {

    public static final String MAP = "map";
    public static final String REWARDS = "rewards";
    public static final String FIGHT = "fight";
    public static final String EVENT = "event";
    public static final String MARKET = "market";

    /**
     * Random numbers for one purpose at one place in the run.
     *
     * @param seed    the run's seed code
     * @param purpose what they are for (e.g. {@link #REWARDS})
     * @param place   where (e.g. the act number, the node id); any values with a stable toString
     */
    public static Random of(String seed, String purpose, Object... place) {
        StringBuilder key = new StringBuilder(seed == null ? "" : seed).append('|').append(purpose);
        for (Object p : place) {
            key.append('|').append(p);
        }
        return new Random(mix(fnv1a(key.toString())));
    }

    /** FNV-1a, 64 bit: a stable hash (String.hashCode is only 32 bits). */
    static long fnv1a(String s) {
        long h = 0xcbf29ce484222325L;
        for (byte b : s.getBytes(StandardCharsets.UTF_8)) {
            h ^= b & 0xff;
            h *= 0x100000001b3L;
        }
        return h;
    }

    /** SplitMix64's finisher: spreads similar keys ("a1-f2", "a1-f3") far apart. */
    static long mix(long z) {
        z = (z ^ (z >>> 30)) * 0xbf58476d1ce4e5b9L;
        z = (z ^ (z >>> 27)) * 0x94d049bb133111ebL;
        return z ^ (z >>> 31);
    }

    private RunRandom() { }
}
