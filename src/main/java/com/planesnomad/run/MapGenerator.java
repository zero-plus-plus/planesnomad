package com.planesnomad.run;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeSet;

/**
 * Makes an act's map from the run's seed ({@link RunRandom#MAP}, per act), following the design
 * doc's map rules:
 * <ul>
 *   <li>{@value #FLOORS} floors, then the boss; paths go up a {@value #COLUMNS}-wide grid, one
 *       column left, right or straight per floor, and never cross.</li>
 *   <li>Floor 1 is always a normal fight, the middle floor ({@value #TREASURE_FLOOR}) a treasure,
 *       and the last floor before the boss a rest site.</li>
 *   <li>Elites never before floor {@value #FIRST_ELITE_FLOOR}, nor two in a row on a path.</li>
 *   <li>No rest site right before the fixed one, and no two markets or rest sites in a row.</li>
 * </ul>
 * The other floors are drawn by {@link #WEIGHTS}. Node frequencies are content work still to be
 * tuned (design doc); they are all here.
 */
public final class MapGenerator {

    public static final int FLOORS = 10;
    public static final int COLUMNS = 7;
    /** Paths drawn up the grid (they share nodes where they meet). */
    public static final int PATHS = 6;
    public static final int TREASURE_FLOOR = 6;
    public static final int FIRST_ELITE_FLOOR = 4;
    /** Acts in a run; beating the last boss wins. */
    public static final int ACTS = 3;

    /** How often each kind is drawn on the floors without a fixed kind (relative weights). */
    public static final Map<ActMap.Kind, Integer> WEIGHTS = new EnumMap<>(Map.of(
        ActMap.Kind.FIGHT, 45,
        ActMap.Kind.EVENT, 22,
        ActMap.Kind.ELITE, 13,
        ActMap.Kind.MARKET, 10,
        ActMap.Kind.REST, 10));

    /**
     * The enemies to place, by tier ("easy", "hard", "elite", "boss") and plane. A tier missing on
     * the act's plane comes from another plane, then from the nearest tier, so a map can be made
     * before all content exists.
     */
    public interface Encounters {
        /** Planes that have encounters (the act's plane is picked from these). */
        List<String> planes();

        /** Encounter ids of this tier on this plane (empty if none). */
        List<String> ids(String plane, String tier);
    }

    /** The act's map for this seed. */
    public static ActMap generate(String seed, int act, Encounters encounters) {
        Random rnd = RunRandom.of(seed, RunRandom.MAP, act);
        List<String> planes = encounters.planes();
        String plane = planes.isEmpty() ? "" : planes.get(rnd.nextInt(planes.size()));

        // 1. Paths up the grid: edges[floor][column] = columns it connects to on the floor above.
        List<Map<Integer, TreeSet<Integer>>> edges = new ArrayList<>();
        for (int f = 0; f <= FLOORS; f++) {
            edges.add(new LinkedHashMap<>());
        }
        int firstStart = -1;
        for (int p = 0; p < PATHS; p++) {
            int col = rnd.nextInt(COLUMNS);
            if (p == 1) {
                while (col == firstStart) {   // at least two starting points
                    col = rnd.nextInt(COLUMNS);
                }
            }
            if (p == 0) {
                firstStart = col;
            }
            edges.get(1).computeIfAbsent(col, k -> new TreeSet<>());
            for (int f = 1; f < FLOORS; f++) {
                List<Integer> options = new ArrayList<>();
                for (int d = -1; d <= 1; d++) {
                    int to = col + d;
                    if (to >= 0 && to < COLUMNS && !crosses(edges.get(f), col, to)) {
                        options.add(to);
                    }
                }
                int to = options.get(rnd.nextInt(options.size()));
                edges.get(f).computeIfAbsent(col, k -> new TreeSet<>()).add(to);
                edges.get(f + 1).computeIfAbsent(to, k -> new TreeSet<>());
                col = to;
            }
        }

        // 2. Kinds, floor by floor (parents first, for the "not twice in a row" rules).
        Map<String, ActMap.Kind> kinds = new LinkedHashMap<>();
        for (int f = 1; f <= FLOORS; f++) {
            for (int c : new TreeSet<>(edges.get(f).keySet())) {
                List<ActMap.Kind> parentKinds = new ArrayList<>();
                if (f > 1) {
                    for (Map.Entry<Integer, TreeSet<Integer>> e : edges.get(f - 1).entrySet()) {
                        if (e.getValue().contains(c)) {
                            parentKinds.add(kinds.get(id(act, f - 1, e.getKey())));
                        }
                    }
                }
                kinds.put(id(act, f, c), kind(f, parentKinds, rnd));
            }
        }

        // 3. Nodes, with enemies for the fights.
        String bossId = "a" + act + "-boss";
        List<ActMap.Node> nodes = new ArrayList<>();
        for (int f = 1; f <= FLOORS; f++) {
            for (int c : new TreeSet<>(edges.get(f).keySet())) {
                List<String> next = new ArrayList<>();
                if (f == FLOORS) {
                    next.add(bossId);
                } else {
                    for (int to : edges.get(f).getOrDefault(c, new TreeSet<>())) {
                        next.add(id(act, f + 1, to));
                    }
                }
                ActMap.Kind k = kinds.get(id(act, f, c));
                String enc = switch (k) {
                    case FIGHT -> pick(encounters, plane, act == 1 && f <= 3 ? "easy" : "hard", rnd);
                    case ELITE -> pick(encounters, plane, "elite", rnd);
                    default -> "";
                };
                nodes.add(new ActMap.Node(id(act, f, c), f, c, k, next, enc));
            }
        }
        nodes.add(new ActMap.Node(bossId, FLOORS + 1, COLUMNS / 2, ActMap.Kind.BOSS, List.of(),
            pick(encounters, plane, "boss", rnd)));
        return new ActMap(act, plane, FLOORS, COLUMNS, nodes);
    }

    public static String id(int act, int floor, int column) {
        return "a" + act + "-f" + floor + "-c" + column;
    }

    /** Going from column {@code from} to {@code to} would cross an edge already on this floor. */
    private static boolean crosses(Map<Integer, TreeSet<Integer>> floorEdges, int from, int to) {
        if (to == from) {
            return false;
        }
        // Moving right crosses an edge from the right neighbour going left, and vice versa.
        int neighbour = to > from ? from + 1 : from - 1;
        TreeSet<Integer> e = floorEdges.get(neighbour);
        return e != null && e.contains(from);
    }

    private static ActMap.Kind kind(int floor, List<ActMap.Kind> parents, Random rnd) {
        if (floor == 1) {
            return ActMap.Kind.FIGHT;
        }
        if (floor == TREASURE_FLOOR) {
            return ActMap.Kind.TREASURE;
        }
        if (floor == FLOORS) {
            return ActMap.Kind.REST;
        }
        Map<ActMap.Kind, Integer> allowed = new EnumMap<>(WEIGHTS);
        if (floor < FIRST_ELITE_FLOOR || parents.contains(ActMap.Kind.ELITE)) {
            allowed.remove(ActMap.Kind.ELITE);
        }
        if (floor == FLOORS - 1 || parents.contains(ActMap.Kind.REST)) {
            allowed.remove(ActMap.Kind.REST);
        }
        if (parents.contains(ActMap.Kind.MARKET)) {
            allowed.remove(ActMap.Kind.MARKET);
        }
        int total = allowed.values().stream().mapToInt(Integer::intValue).sum();
        int roll = rnd.nextInt(total);
        for (Map.Entry<ActMap.Kind, Integer> e : allowed.entrySet()) {
            roll -= e.getValue();
            if (roll < 0) {
                return e.getKey();
            }
        }
        return ActMap.Kind.FIGHT;
    }

    /**
     * An encounter of this tier: from the act's plane if it has one, else from another plane, else
     * the nearest tier ("" if there are no encounters at all).
     */
    static String pick(Encounters encounters, String plane, String tier, Random rnd) {
        List<String> order = switch (tier) {
            case "easy" -> List.of("easy", "hard", "elite", "boss");
            case "hard" -> List.of("hard", "easy", "elite", "boss");
            case "elite" -> List.of("elite", "hard", "boss", "easy");
            default -> List.of("boss", "elite", "hard", "easy");
        };
        List<String> planes = new ArrayList<>();
        planes.add(plane);
        planes.addAll(encounters.planes());
        for (String t : order) {          // the right tier from another plane beats a wrong tier
            for (String p : planes) {
                List<String> ids = encounters.ids(p, t);
                if (!ids.isEmpty()) {
                    return ids.get(rnd.nextInt(ids.size()));
                }
            }
        }
        return "";
    }

    private MapGenerator() { }
}
