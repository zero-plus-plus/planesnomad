package com.planesnomad.run;

import java.util.ArrayList;
import java.util.List;

/**
 * How the player's side of a fight starts, changed by the run (event choices), relics and the
 * encounter. Each source gives its own; {@link #plus} adds them up, and the total is turned into
 * the fight's starting life, permanents and opening hand ({@link RunFights}).
 *
 * @param life                more or less starting life than the base (20)
 * @param gritThresholdOffset moves the grit threshold (half the starting life, rounded down,
 *                            plus this; see {@link GritRule}): positive = a grit is lost sooner
 * @param battlefield         permanents the player starts with, not taken from the deck: card
 *                            names or {@code token:<Forge token script>}
 * @param hand                cards in the opening hand before the rest is drawn (taken from the
 *                            deck if it has them, otherwise created for this fight only)
 * @param handSize            more or less cards in the opening hand (and after each mulligan)
 */
public record StartModifiers(int life, int gritThresholdOffset, List<String> battlefield, List<String> hand,
                             int handSize) {

    public static final StartModifiers NONE = new StartModifiers(0, 0, List.of(), List.of(), 0);

    public StartModifiers {
        battlefield = battlefield == null ? List.of() : List.copyOf(battlefield);
        hand = hand == null ? List.of() : List.copyOf(hand);
    }

    /** Both added up: numbers summed, card lists joined (this one's first). */
    public StartModifiers plus(StartModifiers other) {
        if (other == null) {
            return this;
        }
        List<String> board = new ArrayList<>(battlefield);
        board.addAll(other.battlefield);
        List<String> cards = new ArrayList<>(hand);
        cards.addAll(other.hand);
        return new StartModifiers(life + other.life, gritThresholdOffset + other.gritThresholdOffset,
            board, cards, handSize + other.handSize);
    }

    public static StartModifiers sum(List<StartModifiers> all) {
        StartModifiers total = NONE;
        for (StartModifiers m : all) {
            total = total.plus(m);
        }
        return total;
    }

    /** In words: "+2 life, Shock in hand, 1 fewer card in hand". */
    public String describe() {
        List<String> parts = new ArrayList<>();
        if (life != 0) {
            parts.add((life > 0 ? "+" : "") + life + " life");
        }
        if (gritThresholdOffset != 0) {
            parts.add((gritThresholdOffset > 0 ? "+" : "") + gritThresholdOffset + " grit threshold");
        }
        battlefield.forEach(b -> parts.add((b.startsWith("token:") ? b.substring(6) + " token" : b) + " on the battlefield"));
        hand.forEach(h -> parts.add(h + " in hand"));
        if (handSize != 0) {
            parts.add(Math.abs(handSize) + (handSize > 0 ? " more" : " fewer") + " card" + (Math.abs(handSize) == 1 ? "" : "s")
                + " in the opening hand");
        }
        return parts.isEmpty() ? "no change" : String.join(", ", parts);
    }

    public boolean isNone() {
        return equals(NONE);
    }

    public static StartModifiers life(int amount) {
        return new StartModifiers(amount, 0, List.of(), List.of(), 0);
    }

    public static StartModifiers handSize(int amount) {
        return new StartModifiers(0, 0, List.of(), List.of(), amount);
    }

    public static StartModifiers inHand(String... cards) {
        return new StartModifiers(0, 0, List.of(), List.of(cards), 0);
    }

    public static StartModifiers onBattlefield(String... permanents) {
        return new StartModifiers(0, 0, List.of(permanents), List.of(), 0);
    }
}
