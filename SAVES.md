# Runs and save files

The run (your deck, relics, consumables, gold, grit, where you are) lives **outside** the match.
A fight gets a copy of it, and the run only changes through *run changes*, which are saved
when the next map node is chosen. Code: `src/main/java/com/planesnomad/run/`.

## Where the files are

`saves/` next to the game, or `-Dplanesnomad.saves=<folder>`. In a test-build install the
launcher keeps them in `<install>/saves/`, so updates don't touch them. When the game runs
from the repository the folder is git-ignored.

| File | What | Written when |
|---|---|---|
| `profile.json` | out of run: player name, past runs, unlocked characters / cards / consumables / relics | a node is entered, a run starts or ends |
| `run.json` | the run in progress, **as it was at the start of the current node** | the next node is chosen; deleted when the run ends |

Files are written to a `.tmp` file first and then swapped in, so a crash can't leave half a
save. A file from a newer game version is refused (not misread), and a damaged file is
reported and left alone.

## run.json

```json
{
  "version": 1,
  "character": "Red starter",
  "seed": "K7QW2M9PXA",
  "act": 1,
  "floor": 3,
  "node": "a1-f3",
  "visitedNodes": ["a1-f1", "a1-f2", "a1-f3"],
  "grit": 4,
  "gold": 25,
  "deck": ["Shock", "Shock", "Mountain", "Fireball"],
  "relics": ["Ember Charm"],
  "consumables": [],
  "start": { "life": 0, "gritThresholdOffset": 0, "battlefield": [], "hand": ["Shock"], "handSize": 0 },
  "history": [
    { "act": 1, "floor": 1, "node": "a1-f1", "kind": "fight",  "detail": "Lost to Merfolk Tidecaller (0/20 life)" },
    { "act": 1, "floor": 1, "node": "a1-f1", "kind": "change", "detail": "Lost 1 grit" },
    { "act": 1, "floor": 1, "node": "a1-f1", "kind": "change", "detail": "Added Fireball to the deck" }
  ]
}
```

- `deck` has one entry per card, so adding or removing a single copy is simple.
- `seed` drives every random choice in the run (`run/RunRandom.java`, Slay the Spire style).
  The same seed, purpose and place always give the same result, so reloading can't reroll
  anything: a node's rewards are fixed, the map is fixed, and a fight's opening shuffle and hands
  are the same each time the node starts. A shared seed gives the same run.
- `node` / `visitedNodes` are placeholders (`a<act>-f<floor>`) until the map exists.
- `history` lists the fights, rewards, events and choices, each at the node where it happened.

## Saving at the next node

Everything that happens inside a node (the fight, its rewards, an event's choices) collects as
pending changes. The screens show them at once (taking gold raises the gold counter on the
click), but `run.json` is written only when the next node is chosen. Save and quit, or a crash,
mid-fight or mid-event drops them, so loading puts you back at the exact start of that node.

> Enter a fight with 5 grit, win it after dropping to half life (-1 grit), take a card and 25 gold. `run.json` still says
> 5 grit and the old deck and gold until you pick the next node; then it says 4 grit, plus the
> card and the gold.

## Fights get copies

The fight's deck is built from a copy of `deck`, and relics and consumables are passed by name. An
enemy shuffling cards into your library, tokens, life totals: all of it is forgotten when the
fight ends. What does carry over:

- **Grit:** half life and the result (see Grit below).
- **Consumables used:** a consumable that leaves the command zone is removed from the run.
- **Lasting effects:** anything a card or relic makes "permanent" (next section).

## Making a lasting change from a card script

A card, relic or enemy effect makes a Forge **Effect** whose name starts with `Permanent:`. The
run layer sees it appear and records the change. The rules stay Forge's; the effect card itself
does nothing in the game.

```
SVar:DBKeep:DB$ Effect | Name$ Permanent: AddCard Shock | Duration$ Permanent
```

| After `Permanent:` | Change |
|---|---|
| `AddCard <card>` / `RemoveCard <card>` | one copy into / out of the deck |
| `AddRelic <relic>` / `RemoveRelic <relic>` | relics |
| `AddConsumable <consumable>` / `RemoveConsumable <consumable>` | consumables |
| `Gold <n>` / `Grit <n>` | more or less (`-10`); never below 0 |
| `Life <n>` | every later fight starts with n more / less life |
| `GritThreshold <n>` | every later fight's grit threshold moves by n |
| `ConsumableSlots <n>` | more / fewer consumable slots |
| `HandSize <n>` | every later opening hand has n more / fewer cards |
| `StartWith <card or token:script>` | every later fight starts with that permanent |
| `StartInHand <card>` | every later opening hand includes that card |
| `Unlock Card\|Relic\|Consumable\|Character <name>` | unlocked in the profile |

These always change the **player's** run, whichever side made the effect, so an enemy can
curse your deck the same way. Example relic: `forge-engine/resources/custom/cards/keepsake_mint.txt`.

## How a fight starts

The player's starting life, starting permanents, opening-hand cards and hand size come from
three sources, added together:

1. **The run:** `start` in run.json, changed by events and lasting effects.
2. **Relics:** `RelicCatalog` (e.g. Hearty Ration: +2 life).
3. **The encounter:** `start.player` in its file (`life`, `gritThreshold`, `battlefield`, `inHand`, `handSize`;
   see `data/encounters/README.md`).

Opening-hand cards (`inHand`) are in the hand before the rest is drawn, and mulligans work as
usual. A card the deck lacks is created for that fight only. Hand size uses Forge's own
starting-hand setting, so mulligans use it too. The grit threshold is moved the same way (see Grit).

## Grit

The owner's rule, all in `run/GritRule.java`:

- A run starts with **5 grit**. At 0 grit the run is lost.
- **Half life:** when your life in a fight drops to the *grit threshold* you lose 1 grit, at
  that moment (the top bar shows it). This can't take your last grit. Healing afterwards
  doesn't give it back, and it happens at most once per fight.
- **Losing the fight** costs 1 more grit. So the run is only lost by losing a fight with 1 grit
  left (5 grit, half life, then a loss: 3 grit left).
- **Losing to a boss** ends the run, however much grit is left.
- **Threshold** = starting life of that fight ÷ 2, rounded down (20 life: 10, 19 life: 9), then
  threshold changes are added. Positive changes make you lose the grit sooner. Sources:
  - the run's `start.gritThresholdOffset` (lasting change `GritThreshold <n>`)
  - relics (`RelicCatalog` start modifiers)
  - the encounter (`start.player.gritThreshold`)
  - during a fight, a card or consumable making an Effect named `GritThreshold: <n>` (that
    fight only)

## Consumables

You carry up to **3 consumables**. Relics change that (`RelicCatalog` run modifiers, e.g. the test
relic Bandolier: +2), and so do lasting changes (`ConsumableSlots <n>`). A consumable reward with
no free slot can't be taken (the reward screen says so). A consumable gained some other way
with no free slot is lost, and the history says so. If you lose a slot, the consumables you
already carry stay.

## In the viewer (until there's a map)

- "Fight the Merfolk encounter" continues the saved run, or starts one with the red starter deck
  and no relics.
- Rewards go into the run when clicked. Continue picks the next node (saves) and starts the next
  encounter.
- Dev menu > Run:
  - new run (with or without the test relics)
  - load saved run (back to the start of its node)
  - save and quit
  - give up
