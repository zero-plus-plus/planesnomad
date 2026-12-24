package com.planesnomad.run;

import com.google.common.eventbus.Subscribe;
import forge.game.Game;
import forge.game.card.Card;
import forge.game.event.GameEvent;
import forge.game.player.Player;
import forge.game.zone.ZoneType;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Watches a fight for the changes that outlast it, as {@link RunChange}s:
 * <ul>
 *   <li>Lasting effects: a card or relic (either side's) makes a Forge Effect named
 *       {@code "Permanent: <change>"}, e.g. {@code DB$ Effect | Name$ Permanent: AddCard Shock}.
 *       The text after "Permanent: " is read by {@link RunChange#parse}. All of them change the
 *       player's run (only the player has one), so an enemy can curse your deck the same way.</li>
 *   <li>Potions used: a potion card of the player's that leaves the command zone (a consumable
 *       exiles itself when used).</li>
 * </ul>
 * Everything else that happens in the fight (cards shuffled into a library, tokens, life) is
 * forgotten with the fight.
 *
 * Install it on the game before it starts: {@code runner.setBeforeStart(ledger::install)}.
 */
public final class FightLedger {

    /** What a lasting effect's name starts with. */
    public static final String PREFIX = "Permanent:";

    private final String you;
    private final Set<String> potionNames = new HashSet<>();
    private final Set<Integer> seenEffects = new HashSet<>();
    private final Map<Integer, String> potionCards = new HashMap<>();
    private final Set<Integer> usedPotions = new HashSet<>();
    private final List<RunChange> changes = new ArrayList<>();
    private final List<String> problems = new ArrayList<>();
    private Game game;

    /**
     * @param you     the player's name in the fight
     * @param potions the player's potions (command-zone card names)
     */
    public FightLedger(String you, List<String> potions) {
        this.you = you;
        for (String p : potions) {
            potionNames.add(p.toLowerCase());
        }
    }

    public void install(Game game) {
        this.game = game;
        game.subscribeToEvents(this);
    }

    @Subscribe
    public void onEvent(GameEvent e) {
        scan();
    }

    /** Looks at the command zones (called on the game's thread, after every game event). */
    synchronized void scan() {
        if (game == null) {
            return;
        }
        for (Player p : game.getPlayers()) {
            for (Card c : p.getCardsIn(ZoneType.Command)) {
                String name = c.getName();
                if (name.regionMatches(true, 0, PREFIX, 0, PREFIX.length()) && seenEffects.add(c.getId())) {
                    try {
                        changes.add(RunChange.parse(name.substring(PREFIX.length())));
                    } catch (IllegalArgumentException ex) {
                        problems.add(c.getName() + ": " + ex.getMessage());
                    }
                }
            }
        }
        Player me = null;
        for (Player p : game.getRegisteredPlayers()) {
            if (p.getName().equals(you)) {
                me = p;
            }
        }
        if (me == null || potionNames.isEmpty()) {
            return;
        }
        Set<Integer> present = new HashSet<>();
        for (Card c : me.getCardsIn(ZoneType.Command)) {
            if (potionNames.contains(c.getName().toLowerCase())) {
                potionCards.putIfAbsent(c.getId(), c.getName());
                present.add(c.getId());
            }
        }
        for (Map.Entry<Integer, String> e : potionCards.entrySet()) {
            if (!present.contains(e.getKey()) && usedPotions.add(e.getKey())) {
                changes.add(new RunChange.RemovePotion(e.getValue()));
            }
        }
    }

    /** The lasting changes so far (all of them once the fight is over). */
    public synchronized List<RunChange> changes() {
        return List.copyOf(changes);
    }

    /** Lasting effects whose text couldn't be read. */
    public synchronized List<String> problems() {
        return List.copyOf(problems);
    }
}
