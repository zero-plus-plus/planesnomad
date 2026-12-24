package com.planesnomad.relic;

import com.planesnomad.gui.model.RelicSnapshot.Kind;

import com.planesnomad.run.RunModifiers;
import com.planesnomad.run.StartModifiers;

import java.util.Map;
import java.util.Optional;

/**
 * Planesnomad's own list of relics and consumables, keyed by the name of the command-zone
 * card that implements each one in the engine.
 *
 * The card is only the back end: the player sees the name, description, kind and icon from
 * here. Icons are placeholder emoji pictures in data/relic-icons (Twemoji, see CREDITS.txt there)
 * until relic art exists; the color and letter are the fallback if an icon file is missing.
 *
 * TODO: move to a data file (the design doc keeps relics as versioned JSON) once the run layer exists.
 */
public final class RelicCatalog {

    /**
     * How one relic is presented. Description defaults to the card's rules text when null.
     * @param icon  file name in data/relic-icons
     * @param start how it changes the start of every fight (life, starting permanents, opening
     *              hand); {@link StartModifiers#NONE} for most relics, whose effect is their card
     * @param run   how it changes the run outside fights (e.g. consumable slots); {@link RunModifiers#NONE} for most
     */
    public record RelicInfo(Kind kind, int color, String glyph, String icon, String description,
                            StartModifiers start, RunModifiers run) {
        public RelicInfo {
            start = start == null ? StartModifiers.NONE : start;
            run = run == null ? RunModifiers.NONE : run;
        }

        public RelicInfo(Kind kind, int color, String glyph, String icon, String description) {
            this(kind, color, glyph, icon, description, StartModifiers.NONE, RunModifiers.NONE);
        }

        public RelicInfo(Kind kind, int color, String glyph, String icon, String description, StartModifiers start) {
            this(kind, color, glyph, icon, description, start, RunModifiers.NONE);
        }
    }

    private static final Map<String, RelicInfo> RELICS = Map.of(
        // Spare icons for future test relics: chess-pawn, mushroom.
        "Ember Charm",        new RelicInfo(Kind.PASSIVE,    0xD9572B, "E", "fire.png", null),
        "Wayfarer's Compass", new RelicInfo(Kind.TRIGGERED,  0x3E8E7E, "C", "compass.png", null),
        "Tinker's Lens",      new RelicInfo(Kind.ACTIVATED,  0x8A6BBE, "L", "magnifying-glass.png", null),
        "Flask of Embers",    new RelicInfo(Kind.CONSUMABLE, 0xE0782E, "F", "test-tube.png", null),
        // Enemy effect (test): a passive shown in the enemy's effects bar.
        "Undertow Ward",      new RelicInfo(Kind.PASSIVE,    0x3A7BC8, "W", "feather.png", null),
        // Run-layer tests: a lasting change made in a fight, and a change to how fights start.
        "Keepsake Mint",      new RelicInfo(Kind.TRIGGERED,  0xC9A227, "M", "key.png", null),
        "Hearty Ration",      new RelicInfo(Kind.PASSIVE,    0xA0522D, "R", "meat.png", null, StartModifiers.life(2)),
        "Bandolier",        new RelicInfo(Kind.PASSIVE,    0x7A9E3B, "B", "apple.png", null, null, RunModifiers.consumableSlots(2))
    );

    private RelicCatalog() { }

    public static Optional<RelicInfo> find(String cardName) {
        return Optional.ofNullable(RELICS.get(cardName));
    }
}
