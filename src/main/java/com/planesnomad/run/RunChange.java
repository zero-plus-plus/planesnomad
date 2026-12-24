package com.planesnomad.run;

import java.util.List;
import java.util.Locale;

/**
 * One lasting change to the run or the profile. Everything that changes the save goes through
 * these: rewards, fight results, card and relic effects that say "permanently", events. They
 * collect while the player is in a node and are applied when the next node is chosen
 * ({@link RunSession#enterNode}); quitting before that throws them away.
 *
 * A card or relic in a fight makes one with a Forge Effect named {@code "Permanent: <change>"},
 * see {@link #parse} and {@link FightLedger}.
 */
public sealed interface RunChange {

    /** Applies the change. The run may be null for profile-only changes. */
    void apply(RunState run, Profile profile);

    /** In words, for the run history ("Added Shock to the deck"). */
    String describe();

    record AddCard(String card) implements RunChange {
        public void apply(RunState run, Profile profile) {
            run.deck.add(card);
        }
        public String describe() {
            return "Added " + card + " to the deck";
        }
    }

    /** Removes one copy; nothing happens if the deck has none. */
    record RemoveCard(String card) implements RunChange {
        public void apply(RunState run, Profile profile) {
            removeOne(run.deck, card);
        }
        public String describe() {
            return "Removed " + card + " from the deck";
        }
    }

    record AddRelic(String relic) implements RunChange {
        public void apply(RunState run, Profile profile) {
            run.relics.add(relic);
        }
        public String describe() {
            return "Gained relic " + relic;
        }
    }

    record RemoveRelic(String relic) implements RunChange {
        public void apply(RunState run, Profile profile) {
            removeOne(run.relics, relic);
        }
        public String describe() {
            return "Lost relic " + relic;
        }
    }

    /** Adds a consumable if there's a free slot ({@link RunRules#consumableSlots}); otherwise nothing happens. */
    record AddConsumable(String consumable) implements RunChange {
        public void apply(RunState run, Profile profile) {
            if (RunRules.roomForConsumable(run)) {
                run.consumables.add(consumable);
            }
        }
        public String describe() {
            return "Gained consumable " + consumable;
        }
    }

    /** A consumable used up (or thrown away). */
    record RemoveConsumable(String consumable) implements RunChange {
        public void apply(RunState run, Profile profile) {
            removeOne(run.consumables, consumable);
        }
        public String describe() {
            return "Used consumable " + consumable;
        }
    }

    /** More or less gold; never below 0. */
    record Gold(int amount) implements RunChange {
        public void apply(RunState run, Profile profile) {
            run.gold = Math.max(0, run.gold + amount);
        }
        public String describe() {
            return (amount >= 0 ? "Gained " : "Spent ") + Math.abs(amount) + " gold";
        }
    }

    /** More or less grit; never below 0. */
    record Grit(int amount) implements RunChange {
        public void apply(RunState run, Profile profile) {
            run.grit = Math.max(0, run.grit + amount);
        }
        public String describe() {
            return (amount >= 0 ? "Gained " : "Lost ") + Math.abs(amount) + " grit";
        }
    }

    /** A lasting change to how the player starts every fight from now on. */
    record ChangeStart(StartModifiers change) implements RunChange {
        public void apply(RunState run, Profile profile) {
            run.start = run.start.plus(change);
        }
        public String describe() {
            return "Fights now start with " + change.describe();
        }
    }

    /** A lasting run-wide change (e.g. one more consumable slot). */
    record ChangeRun(RunModifiers change) implements RunChange {
        public void apply(RunState run, Profile profile) {
            run.modifiers = run.modifiers.plus(change);
        }
        public String describe() {
            return "From now on: " + change.describe();
        }
    }

    /** Unlocks something for future runs (kept in the profile). */
    record Unlock(Kind kind, String name) implements RunChange {
        public enum Kind { CHARACTER, CARD, CONSUMABLE, RELIC }
        public void apply(RunState run, Profile profile) {
            if (profile == null) {
                return;
            }
            switch (kind) {
                case CHARACTER -> profile.unlockedCharacters.add(name);
                case CARD -> profile.unlockedCards.add(name);
                case CONSUMABLE -> profile.unlockedConsumables.add(name);
                case RELIC -> profile.unlockedRelics.add(name);
            }
        }
        public String describe() {
            return "Unlocked " + kind.name().toLowerCase(Locale.ROOT) + " " + name;
        }
    }

    /** A line for the run history only (a fight's result, an event and the choice made). */
    record Note(String kind, String detail) implements RunChange {
        public void apply(RunState run, Profile profile) {
            // Written to the history by RunSession, like every change; nothing else to do.
        }
        public String describe() {
            return detail;
        }
    }

    /**
     * A change written as text, as in a Forge Effect's name after "Permanent: ":
     * {@code AddCard Shock}, {@code RemoveCard Shock}, {@code AddRelic <name>}, {@code RemoveRelic <name>},
     * {@code AddConsumable <name>}, {@code RemoveConsumable <name>}, {@code Gold 25}, {@code Gold -10},
     * {@code Grit 1}, {@code Life 2}, {@code HandSize -1}, {@code GritThreshold 1}, {@code StartWith <permanent>},
     * {@code StartInHand <card>}, {@code ConsumableSlots 1}, {@code Unlock Card|Relic|Consumable|Character <name>}.
     *
     * @throws IllegalArgumentException if it isn't one of these
     */
    static RunChange parse(String text) {
        String t = text == null ? "" : text.trim();
        int space = t.indexOf(' ');
        String op = (space < 0 ? t : t.substring(0, space)).toLowerCase(Locale.ROOT);
        String arg = space < 0 ? "" : t.substring(space + 1).trim();
        if (arg.isEmpty()) {
            throw new IllegalArgumentException("Run change without a value: '" + text + "'");
        }
        return switch (op) {
            case "addcard" -> new AddCard(arg);
            case "removecard" -> new RemoveCard(arg);
            case "addrelic" -> new AddRelic(arg);
            case "removerelic" -> new RemoveRelic(arg);
            case "addconsumable" -> new AddConsumable(arg);
            case "removeconsumable" -> new RemoveConsumable(arg);
            case "gold" -> new Gold(number(arg, text));
            case "grit" -> new Grit(number(arg, text));
            case "life" -> new ChangeStart(StartModifiers.life(number(arg, text)));
            case "handsize" -> new ChangeStart(StartModifiers.handSize(number(arg, text)));
            case "gritthreshold" -> new ChangeStart(new StartModifiers(0, number(arg, text), List.of(), List.of(), 0));
            case "startwith" -> new ChangeStart(StartModifiers.onBattlefield(arg));
            case "startinhand" -> new ChangeStart(StartModifiers.inHand(arg));
            case "consumableslots" -> new ChangeRun(RunModifiers.consumableSlots(number(arg, text)));
            case "unlock" -> {
                int sp = arg.indexOf(' ');
                if (sp < 0) {
                    throw new IllegalArgumentException("Unlock needs a kind and a name: '" + text + "'");
                }
                Unlock.Kind kind;
                try {
                    kind = Unlock.Kind.valueOf(arg.substring(0, sp).toUpperCase(Locale.ROOT));
                } catch (IllegalArgumentException e) {
                    throw new IllegalArgumentException("Unlock kind must be Card, Relic, Consumable or Character: '" + text + "'");
                }
                yield new Unlock(kind, arg.substring(sp + 1).trim());
            }
            default -> throw new IllegalArgumentException("Unknown run change: '" + text + "'");
        };
    }

    private static int number(String arg, String text) {
        try {
            return Integer.parseInt(arg.startsWith("+") ? arg.substring(1) : arg);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Not a number in run change: '" + text + "'");
        }
    }

    private static void removeOne(List<String> list, String name) {
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).equalsIgnoreCase(name)) {
                list.remove(i);
                return;
            }
        }
    }
}
