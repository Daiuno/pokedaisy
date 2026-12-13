// SHINY ODDS for the GBA games (the app's ShinyOdds.kt: Target, Roller, shinyPersonality, rerollChance; keep in sync).
// A wild or legendary foe new in gEnemyParty, still before the battle draws it, is made shiny at the odds the player
// picked: its personality swapped for one shiny for the player's ID that keeps nature, gender, ability, UNOWN's letter and
// WURMPLE's branch, the substructs reordered and encrypted again. A caught one stays shiny with the setting off.
// Foes only: the app's starters and gifts (GiftWatch) aren't here yet.
#pragma once
#include <stdbool.h>
#include <stdint.h>
#include "pd_game.h"
#include "pd_binput.h" // pd_write_fn
#include "pd_snapshot.h"

#define PD_SHINY_ODDS_CHOICES 5
// The choices (the app's ShinyOdds.CHOICES): the game's own 1 in 8192, then 4096, 1024, 512, 128.
extern const int pd_shiny_odds[PD_SHINY_ODDS_CHOICES];

#define PD_SHINY_SLOTS 2       // a wild battle's foe is slot 0, a double's second slot 1
#define PD_SHINY_RECORD_MAX 104 // the longest party record read (Quetzal's / Rogue's)

struct pd_shiny_target {
    uint32_t enemyParty, saveBlock2Ptr, inBattle;
    bool saveBlock2Static, plaintext, national;
    uint32_t trainerIdOff;
    int shinyBelow, stride, plainSpecies, flags, eggMask, badEggMask, eggIvWord, shinyModifier, shinyBits;
    unsigned speciesMask, shinyBitsMask, shinyBitSet;
};
// [g]'s target (the app's Poller.knownShinyTarget + targetFor): a GBA game whose hash gave it a shiny check, not a guess.
bool pd_shiny_target(const struct pd_game* g, struct pd_shiny_target* t);

struct pd_shiny_roller {
    uint64_t seen[PD_SHINY_SLOTS];
    uint8_t settling[PD_SHINY_SLOTS][PD_SHINY_RECORD_MAX];
    bool settlingHas[PD_SHINY_SLOTS];
    uint64_t rng;
};
void pd_shiny_roller_reset(struct pd_shiny_roller* r, uint64_t seed);
// One frame: returns how many foes it made shiny. [odds] 1 in it (8192 = the game's own: nothing changes).
int pd_shiny_tick(struct pd_shiny_roller* r, const struct pd_shiny_target* t, int odds, pd_read_fn read, pd_write_fn write,
                  void* ctx);

// The chance a foe that isn't shiny by itself is made shiny, so all come out at 1 in [odds] (0 when the game's are as good).
double pd_shiny_reroll_chance(int odds, int shinyBelow);
// A personality shiny for [otId] deciding everything [old] did for [species], picked by [rng]; false if there's none.
bool pd_shiny_personality(uint32_t old, uint32_t otId, int species, bool national, uint64_t* rng, uint32_t* out);
