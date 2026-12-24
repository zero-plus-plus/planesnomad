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
 *   <li>Consumables used: a consumable card of the player's that leaves the command zone (a consumable
 *       exiles itself when used).</li>
 *   <li>The grit threshold: the moment the player's life is at or below it ({@link GritRule}),
 *       once per fight; healing afterwards changes nothing. A card can move the threshold for this
 *       fight with an Effect named {@code "GritThreshold: <n>"} (e.g. {@code GritThreshold: -2}:
 *       2 life lower), on top of the run's, relics' and encounter's threshold changes.</li>
 * </ul>
 * Everything else that happens in the fight (cards shuffled into a library, tokens, life) is
 * forgotten with the fight.
 *
 * Install it on the game before it starts: {@code runner.setBeforeStart(ledger::install)}.
 */
public final class FightLedger {

    /** What a lasting effect's name starts with. */
    public static final String PREFIX = "Permanent:";
    /** What a this-fight-only grit threshold change's name starts with. */
    public static final String THRESHOLD_PREFIX = "GritThreshold:";

    private final String you;
    private final Set<String> consumableNames = new HashSet<>();
    private final Set<Integer> seenEffects = new HashSet<>();
    private final Map<Integer, String> consumableCards = new HashMap<>();
    private final Set<Integer> usedConsumables = new HashSet<>();
    private final List<RunChange> changes = new ArrayList<>();
    private final List<String> problems = new ArrayList<>();
    private Game game;
    private final GritRule rule;
    private final int thresholdOffset;
    private int fightThresholdOffset;
    private boolean started;
    private boolean thresholdReached;
    private Runnable onThreshold = () -> { };

    /** Without grit threshold watching (tests of the other parts). */
    public FightLedger(String you, List<String> consumables) {
        this(you, consumables, null, 0);
    }

    /**
     * @param you             the player's name in the fight
     * @param consumables     the player's consumables (command-zone card names)
     * @param rule            the grit rule for the threshold (null: don't watch it)
     * @param thresholdOffset the threshold changes from the run, its relics and the encounter
     */
    public FightLedger(String you, List<String> consumables, GritRule rule, int thresholdOffset) {
        this.you = you;
        this.rule = rule;
        this.thresholdOffset = thresholdOffset;
        for (String p : consumables) {
            consumableNames.add(p.toLowerCase());
        }
    }

    /** Called (on the game's thread) the moment the player's life reaches the grit threshold. */
    public void onThresholdReached(Runnable r) {
        onThreshold = r == null ? () -> { } : r;
    }

    public void install(Game game) {
        this.game = game;
        game.subscribeToEvents(this);
    }

    @Subscribe
    public void onEvent(GameEvent e) {
        if (e instanceof forge.game.event.GameEventTurnBegan) {
            started = true;   // life totals are set by now
        }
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
                } else if (name.regionMatches(true, 0, THRESHOLD_PREFIX, 0, THRESHOLD_PREFIX.length())
                    && seenEffects.add(c.getId())) {
                    String n = name.substring(THRESHOLD_PREFIX.length()).trim();
                    try {
                        fightThresholdOffset += Integer.parseInt(n.startsWith("+") ? n.substring(1) : n);
                    } catch (NumberFormatException ex) {
                        problems.add(c.getName() + ": not a number");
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
        if (me != null && rule != null && started && !thresholdReached
            && me.getLife() <= rule.threshold(me.getStartingLife(), thresholdOffset + fightThresholdOffset)) {
            thresholdReached = true;
            onThreshold.run();
        }
        if (me == null || consumableNames.isEmpty()) {
            return;
        }
        Set<Integer> present = new HashSet<>();
        for (Card c : me.getCardsIn(ZoneType.Command)) {
            if (consumableNames.contains(c.getName().toLowerCase())) {
                consumableCards.putIfAbsent(c.getId(), c.getName());
                present.add(c.getId());
            }
        }
        for (Map.Entry<Integer, String> e : consumableCards.entrySet()) {
            if (!present.contains(e.getKey()) && usedConsumables.add(e.getKey())) {
                changes.add(new RunChange.RemoveConsumable(e.getValue()));
            }
        }
    }

    /** The lasting changes so far (all of them once the fight is over). */
    public synchronized List<RunChange> changes() {
        return List.copyOf(changes);
    }

    /** True once the player's life reached the grit threshold in this fight. */
    public synchronized boolean thresholdReached() {
        return thresholdReached;
    }

    /** The fight's grit threshold right now (life at or below it costs a grit), or -1 if not watched. */
    public synchronized int threshold() {
        if (rule == null || game == null) {
            return -1;
        }
        for (Player p : game.getRegisteredPlayers()) {
            if (p.getName().equals(you)) {
                return rule.threshold(p.getStartingLife(), thresholdOffset + fightThresholdOffset);
            }
        }
        return -1;
    }

    /** Lasting effects whose text couldn't be read. */
    public synchronized List<String> problems() {
        return List.copyOf(problems);
    }
}
