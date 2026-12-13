// SHINY ODDS for the GBA games: the app's ShinyOdds.kt (Target / targetFor, Roller.tick, shinyPersonality, rerollChance).
#include "pd_shiny_odds.h"

#include <string.h>

#include "pd_save.h"

const int pd_shiny_odds[PD_SHINY_ODDS_CHOICES] = {8192, 4096, 1024, 512, 128};

#define NORMAL 8192
#define UNOWN 201
#define WURMPLE 290          // Gen 3's own species id
#define WURMPLE_NATIONAL 265 // pokeemerald-expansion's
#define WURMPLE_FEMALE_BELOW 127

static uint32_t u32(const uint8_t* p) { return (uint32_t)p[0] | (uint32_t)p[1] << 8 | (uint32_t)p[2] << 16 | (uint32_t)p[3] << 24; }
static unsigned u16(const uint8_t* p) { return (unsigned)p[0] | (unsigned)p[1] << 8; }

static uint64_t next(uint64_t* s) { // xorshift64*
    uint64_t x = *s ? *s : 0x9E3779B97F4A7C15ull;
    x ^= x >> 12;
    x ^= x << 25;
    x ^= x >> 27;
    *s = x;
    return x * 0x2545F4914F6CDD1Dull;
}
static double next_double(uint64_t* s) { return (double)(next(s) >> 11) / 9007199254740992.0; }

bool pd_shiny_target(const struct pd_game* g, struct pd_shiny_target* t) {
    memset(t, 0, sizeof *t);
    const struct pd_config* cfg = g ? g->cfg : NULL;
    if (!cfg || g->kind == PD_GAME_GB || g->kind == PD_GAME_NONE || g->guessed || g->shinyBelow <= 0) return false;
    const struct pd_party_layout* l = cfg->partyLayout ? cfg->partyLayout : &pd_party_layout_vanilla;
    const int stride = cfg->monStride ? cfg->monStride : l->size;
    if (l->size != stride || stride > PD_SHINY_RECORD_MAX) return false;
    // FireRed / LeafGreen's configs before English rev 1 don't name gEnemyParty: it sits right before gPlayerParty.
    uint32_t enemy = cfg->enemyParty;
    if (!enemy && g->kind == PD_GAME_FIRERED && cfg->playerParty) enemy = cfg->playerParty - PD_PARTY_SIZE * 100;
    if (!enemy || !cfg->saveBlock2Ptr || !cfg->gMain) return false;
    // Every layout but vanilla's 100 bytes is plaintext (SoulGold, Quetzal, R.O.W.E.'s and Elite Redux's packed ones).
    const bool plain = g->shinyPlaintext || l->size != 100 || l->rowe || l->eliteRedux;
    t->enemyParty = enemy;
    t->saveBlock2Ptr = cfg->saveBlock2Ptr;
    t->inBattle = cfg->gMain + (cfg->inBattleOff ? cfg->inBattleOff : 0x439);
    t->saveBlock2Static = cfg->staticSaveBlocks;
    t->trainerIdOff = cfg->playerGenderOff + 2; // playerTrainerId follows playerGender's byte and the special warp flags'
    t->plaintext = plain;
    t->national = g->shinyNational;
    t->shinyBelow = g->shinyBelow < 8 ? 8 : g->shinyBelow;
    t->stride = stride;
    t->plainSpecies = l->rowe ? 0x1C : l->eliteRedux ? 0x10 : l->plainBox;
    t->speciesMask = l->rowe ? 0xFFF : plain ? (l->plainSpeciesMask ? l->plainSpeciesMask : 0xFFFF)
                                             : (cfg->speciesMask ? (unsigned)cfg->speciesMask : 0xFFFF);
    t->flags = l->flags;
    t->eggMask = l->eggInIvWord ? 0 : l->eggMask;
    t->badEggMask = l->eggMask == 0x04 && !l->eggInIvWord ? 0x01 : 0; // vanilla's isBadEgg beside isEgg
    t->eggIvWord = l->eggInIvWord ? l->plainBox + 0x28 : -1;
    t->shinyModifier = l->shinyModifier;
    t->shinyBits = l->shinyBitsMask ? l->shinyBits : -1;
    t->shinyBitsMask = l->shinyBitsMask;
    t->shinyBitSet = l->shinyBitsMask & -l->shinyBitsMask;
    return true;
}

void pd_shiny_roller_reset(struct pd_shiny_roller* r, uint64_t seed) {
    memset(r, 0, sizeof *r);
    for (int i = 0; i < PD_SHINY_SLOTS; i++) r->seen[i] = UINT64_MAX;
    r->rng = seed ? seed : 0x2545F4914F6CDD1Dull;
}

double pd_shiny_reroll_chance(int odds, int shinyBelow) {
    if (odds >= NORMAL || odds <= 0) return 0.0;
    const double base = shinyBelow / 65536.0, c = (1.0 / odds - base) / (1.0 - base);
    return c < 0.0 ? 0.0 : c > 1.0 ? 1.0 : c;
}

// GetUnownLetterByPersonality: the low 2 bits of each byte, highest first.
static unsigned unown_letter(uint32_t p) {
    return ((((p >> 24) & 3) << 6) | (((p >> 16) & 3) << 4) | (((p >> 8) & 3) << 2) | (p & 3)) % 28;
}
static bool wurmple_silcoon(uint32_t p) { return (p >> 16) % 10 <= 4; }

// Walks every candidate; with [pick] < 0 counts them, else returns the [pick]th in *out.
static int candidates(uint32_t old, uint32_t otId, int species, bool national, long pick, uint32_t* out) {
    const int wurmple = national ? WURMPLE_NATIONAL : WURMPLE;
    const uint32_t tsv = (otId >> 16) ^ (otId & 0xFFFF), oldLow = old & 0xFF;
    int n = 0;
    for (uint32_t low = 0; low < 256; low++) {
        // The low byte is gender and the ability bit. UNOWN has neither, but its letter takes each byte's low 2 bits;
        // WURMPLE's branch and nature together can rule out every high half, so any low byte of the same gender goes.
        if (species == UNOWN ? (low & 3) != (oldLow & 3)
            : species == wurmple ? ((low & 1) != (oldLow & 1) || (low < WURMPLE_FEMALE_BELOW) != (oldLow < WURMPLE_FEMALE_BELOW))
                                 : low != oldLow)
            continue;
        for (uint32_t mid = 0; mid < 256; mid++) {
            const uint32_t lo = mid << 8 | low;
            for (uint32_t x = 0; x < 8; x++) {
                const uint32_t p = ((tsv ^ lo ^ x) & 0xFFFF) << 16 | lo;
                if (p % 25 != old % 25) continue;
                if (species == UNOWN && unown_letter(p) != unown_letter(old)) continue;
                if (species == wurmple && wurmple_silcoon(p) != wurmple_silcoon(old)) continue;
                if (n++ == pick) {
                    *out = p;
                    return n;
                }
            }
        }
    }
    return n;
}

bool pd_shiny_personality(uint32_t old, uint32_t otId, int species, bool national, uint64_t* rng, uint32_t* out) {
    uint32_t p = 0;
    const int n = candidates(old, otId, species, national, -1, &p);
    if (n <= 0) return false;
    candidates(old, otId, species, national, (long)(next(rng) % (uint64_t)n), &p);
    *out = p;
    return true;
}

static unsigned shiny_value(uint32_t p, uint32_t ot) { return ((ot >> 16) ^ (ot & 0xFFFF) ^ (p >> 16) ^ (p & 0xFFFF)) & 0xFFFF; }

int pd_shiny_tick(struct pd_shiny_roller* r, const struct pd_shiny_target* t, int odds, pd_read_fn read, pd_write_fn write,
                  void* ctx) {
    int changed = 0;
    const int len = t->plaintext ? t->stride : PD_SAVE_RECORD;
    for (int slot = 0; slot < PD_SHINY_SLOTS; slot++) {
        const uint32_t at = t->enemyParty + (uint32_t)(slot * t->stride);
        uint8_t rec[PD_SHINY_RECORD_MAX];
        if (!read(ctx, at, rec, 8)) continue;
        const uint64_t key = (uint64_t)u32(rec) | (uint64_t)u32(rec + 4) << 32;
        if (key == r->seen[slot]) {
            r->settlingHas[slot] = false;
            continue;
        }
        // A new foe is decided on only once the same bytes are there two frames running: the game can be halfway
        // through making it when a frame ends.
        if (!read(ctx, at, rec, (size_t)len)) continue;
        if (!r->settlingHas[slot] || memcmp(rec, r->settling[slot], (size_t)len)) {
            memcpy(r->settling[slot], rec, (size_t)len);
            r->settlingHas[slot] = true;
            continue;
        }
        r->settlingHas[slot] = false;
        r->seen[slot] = key;
        const double chance = pd_shiny_reroll_chance(odds, t->shinyBelow);
        if (chance <= 0.0) continue;
        uint8_t flag = 0;
        if (!read(ctx, t->inBattle, &flag, 1) || (flag & 2)) continue; // already in a battle: never touched
        uint8_t w[4];
        uint32_t save2 = t->saveBlock2Ptr;
        if (!t->saveBlock2Static) {
            if (!read(ctx, t->saveBlock2Ptr, w, 4)) continue;
            save2 = u32(w);
        }
        if (!(save2 >= 0x02000000u && save2 < 0x02040000u) && !(save2 >= 0x03000000u && save2 < 0x03008000u)) continue;
        if (!read(ctx, save2 + t->trainerIdOff, w, 4)) continue;
        const uint32_t playerOt = u32(w), personality = u32(rec), otId = u32(rec + 4);
        if (otId != playerOt || personality == 0) continue; // a trainer's, or nothing there
        if (rec[t->flags] & (t->eggMask | t->badEggMask)) continue;
        int species;
        struct pd_box_mon mon;
        if (t->plaintext) {
            species = (int)(u16(rec + t->plainSpecies) & t->speciesMask);
            if (!species) continue;
            if (t->eggIvWord >= 0 && (u32(rec + t->eggIvWord) >> 30 & 1)) continue;
        } else {
            pd_box_mon_read(&mon, rec);
            if (!mon.checksumOk || pd_box_mon_egg(&mon) || !pd_box_mon_species(&mon)) continue;
            species = (int)((unsigned)pd_box_mon_species(&mon) & t->speciesMask);
        }
        if (t->shinyBits >= 0) { // its own shiny bits: set one, the personality untouched
            const uint8_t bits = rec[t->shinyBits];
            if (bits & t->shinyBitsMask) continue;
            if (next_double(&r->rng) >= chance) continue;
            const uint8_t now = (uint8_t)(bits | t->shinyBitSet);
            if (write(ctx, at + (uint32_t)t->shinyBits, &now, 1)) changed++;
            continue;
        }
        if (t->shinyModifier > 0 && (rec[t->shinyModifier] & 0x40)) continue; // flips the check: left be either way
        if (shiny_value(personality, otId) < (unsigned)t->shinyBelow) continue;
        if (next_double(&r->rng) >= chance) continue;
        uint32_t shiny;
        if (!pd_shiny_personality(personality, otId, species, t->national, &r->rng, &shiny)) continue;
        uint8_t out[PD_SAVE_RECORD];
        size_t n = 4;
        if (t->plaintext) {
            out[0] = (uint8_t)shiny, out[1] = (uint8_t)(shiny >> 8), out[2] = (uint8_t)(shiny >> 16), out[3] = (uint8_t)(shiny >> 24);
        } else { // the substructs reordered and encrypted again under the new personality
            mon.header[0] = (uint8_t)shiny, mon.header[1] = (uint8_t)(shiny >> 8);
            mon.header[2] = (uint8_t)(shiny >> 16), mon.header[3] = (uint8_t)(shiny >> 24);
            pd_box_mon_encode(&mon, out);
            n = PD_SAVE_RECORD;
        }
        if (write(ctx, at, out, n)) {
            r->seen[slot] = (uint64_t)shiny | (uint64_t)otId << 32;
            changed++;
        }
    }
    return changed;
}
