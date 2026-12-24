package com.planesnomad.run;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * One act's branching map, as saved in run.json (generated once by {@link MapGenerator}, then
 * kept, so a game update can't change a map in progress). Floors go from 1 (bottom) up to
 * {@link #floors}, then the boss.
 *
 * @param act     act number (1-3)
 * @param plane   the act's plane (from the encounter files' planes), e.g. "lorwyn"
 * @param floors  floors before the boss
 * @param columns width of the grid
 * @param nodes   every node, bottom floor first
 */
public record ActMap(int act, String plane, int floors, int columns, List<Node> nodes) {

    public ActMap {
        plane = plane == null ? "" : plane;
        nodes = nodes == null ? List.of() : List.copyOf(nodes);
    }

    /** What a node holds. */
    public enum Kind {
        FIGHT, ELITE, REST, MARKET, EVENT, TREASURE, BOSS;

        /** "Fight", "Rest site", ... */
        public String label() {
            return switch (this) {
                case FIGHT -> "Fight";
                case ELITE -> "Elite";
                case REST -> "Rest site";
                case MARKET -> "Market";
                case EVENT -> "Event";
                case TREASURE -> "Treasure";
                case BOSS -> "Boss";
            };
        }

        /** Key for theme pictures: icon.map.<key>. */
        public String key() {
            return name().toLowerCase(Locale.ROOT);
        }

        public boolean isFight() {
            return this == FIGHT || this == ELITE || this == BOSS;
        }
    }

    /**
     * @param id        unique id, e.g. "a1-f3-c2" or "a1-boss"
     * @param floor     floor (boss: floors + 1)
     * @param column    column in the grid (boss: the middle)
     * @param kind      what it holds
     * @param next      ids of the nodes on the floor above it connects to
     * @param encounter for fights, elites and the boss: the encounter id (data/encounters), else ""
     */
    public record Node(String id, int floor, int column, Kind kind, List<String> next, String encounter) {
        public Node {
            next = next == null ? List.of() : List.copyOf(next);
            encounter = encounter == null ? "" : encounter;
        }
    }

    public Node node(String id) {
        for (Node n : nodes) {
            if (n.id().equals(id)) {
                return n;
            }
        }
        return null;
    }

    public List<Node> floor(int floor) {
        List<Node> out = new ArrayList<>();
        for (Node n : nodes) {
            if (n.floor() == floor) {
                out.add(n);
            }
        }
        return out;
    }

    public Node boss() {
        for (Node n : nodes) {
            if (n.kind() == Kind.BOSS) {
                return n;
            }
        }
        return null;
    }

    /**
     * The nodes the player can go to next: from the start of the act ({@code current} empty or
     * not on this map), the bottom floor; else the nodes the current one connects to.
     */
    public List<Node> choices(String current) {
        Node at = current == null || current.isEmpty() ? null : node(current);
        if (at == null) {
            return floor(1);
        }
        List<Node> out = new ArrayList<>();
        for (String id : at.next()) {
            Node n = node(id);
            if (n != null) {
                out.add(n);
            }
        }
        return out;
    }

    /** The nodes that lead to this one. */
    public List<Node> parents(String id) {
        List<Node> out = new ArrayList<>();
        for (Node n : nodes) {
            if (n.next().contains(id)) {
                out.add(n);
            }
        }
        return out;
    }
}
