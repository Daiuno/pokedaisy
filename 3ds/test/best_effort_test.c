// make test-best-effort ROMS=<dir with the ROMs>: BEST EFFORT's automatic match (pd_best_effort.c) on the app's
// BestEffortTest games - each ROM read as an unknown build of its base game, its own save's RAM: SURE of its own config
// (NULL: never sure - Celia, whose ROM holds more species than its config, and Unbound's translations). Where the
// desktop differs from the app's BestEffortTest it says why on the line. A ROM or save that isn't there is skipped. FIXTURES may list several folders, ':' between them.
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

#include "../core/pd_best_effort.h"
#include "../core/pd_game.h"

static uint8_t ram[0x40000], iram[0x8000];
static int bad, ran, guesses;

static bool rd(void* c, uint32_t a, void* o, size_t n) {
    (void) c;
    if (a >= 0x02000000 && a < 0x02040000 && n <= 0x40000 - (a - 0x02000000)) { memcpy(o, ram + a - 0x02000000, n); return true; }
    if (a >= 0x03000000 && a < 0x03008000 && n <= 0x8000 - (a - 0x03000000)) { memcpy(o, iram + a - 0x03000000, n); return true; }
    return false;
}

// A new game: nothing in RAM, so no party (BestEffortTest.romOnly).
static bool rd_empty(void* c, uint32_t a, void* o, size_t n) {
    (void) c;
    (void) a;
    memset(o, 0, n);
    return true;
}

static bool fixture(const char* dir, const char* name) {
    char p[1024], base[1024];
    memset(ram, 0, sizeof ram);
    memset(iram, 0, sizeof iram);
    FILE* f = NULL;
    for (const char* d = dir; d && *d && !f;) {
        const char* end = strchr(d, ':');
        size_t l = end ? (size_t) (end - d) : strlen(d);
        snprintf(base, sizeof base, "%.*s/%s", (int) l, d, name);
        snprintf(p, sizeof p, "%s/ewram.bin", base);
        f = fopen(p, "rb");
        d = end ? end + 1 : NULL;
    }
    if (!f) return false;
    if (fread(ram, 1, sizeof ram, f) == 0) { fclose(f); return false; }
    fclose(f);
    snprintf(p, sizeof p, "%s/iwram.bin", base);
    if ((f = fopen(p, "rb"))) { if (fread(iram, 1, sizeof iram, f) == 0) { /* none */ } fclose(f); }
    return true;
}

static const struct { const char *rom, *fixture, *id; } GAMES[] = {
    {"Pokemon - FireRed Version (USA, Europe) (Rev 1).gba", "firered_vanilla", "FIRERED_REV1"},
    {"Pokemon - LeafGreen Version (USA, Europe) (Rev 1).gba", "leafgreen_rev1", "LEAFGREEN_REV1"},
    {"Pokemon - Emerald Version (USA, Europe).gba", "emerald_vanilla", "EMERALD"},
    {"Pokemon - Edicion Esmeralda (Spain).gba", "emerald_es", "EMERALD_ES"},
    {"Pokemon - Ruby Version (USA, Europe) (Rev 1).gba", "ruby_rev1", "RUBY"},
    {"Pokemon Unbound (v2.1.1.1).gba", "unbound", "UNBOUND"},
    {"Pokemon Unbound (v2.1.1.1) (French).gba", "unbound_fr", NULL}, // the C tables carry Unbound's English names for its translations: never sure, the player picks
    {"Pokemon Unbound (v2.1.1.1) (Italian v7).gba", "unbound_it", NULL}, // the C tables carry Unbound's English names for its translations: never sure, the player picks
    {"Pokemon Unbound (v2.1.1.1) (Spanish v1.25) (No ZA).gba", "unbound_es", NULL}, // the C tables carry Unbound's English names for its translations: never sure, the player picks
    {"Pokemon Orange Islands.gba", "orange_islands", "ORANGE_ISLANDS"},
    {"Pokemon FireRed Rocket Edition.gba", "rocket_edition", "ROCKET_EDITION"},
    {"Pokemon Ash Gray (v4.5.3).gba", "ash_gray", "ASH_GRAY"},
    {"Pokemon Recharged Yellow (v1.8.0).gba", "recharged_yellow_v180", "RECHARGED_YELLOW_V1_8_0"}, // the app's isn't sure (its Unbound translations' names cover the ROM's French table); here its own build is
    {"Pokemon Recharged Yellow (v1.9.0).gba", "recharged_yellow_v190", "RECHARGED_YELLOW_V1_9_0"}, // the app's isn't sure (its Unbound translations' names cover the ROM's French table); here its own build is
    {"Pokemon Recharged Yellow (v1.9.4).gba", "recharged_yellow_v194", "RECHARGED_YELLOW_V1_9_4"}, // the app's isn't sure (its Unbound translations' names cover the ROM's French table); here its own build is
    {"Pokemon Recharged Yellow (v1.9.7).gba", "recharged_yellow", "RECHARGED_YELLOW_V1_9_7"}, // the app's isn't sure (its Unbound translations' names cover the ROM's French table); here its own build is
    {"Pokemon Gaia (v3.2).gba", "gaia", "GAIA_V3_2"},
    {"Pokemon Radical Red (v4.1).gba", "radical_red", "RADICAL_RED_V4_1"},
    {"Pokemon Odyssey (v4.1.1).gba", "odyssey", "ODYSSEY"},
    {"Pokemon Amethyst (v1.3.0).gba", "amethyst", "AMETHYST"},
    {"Pokemon Amethyst (v1.4.1).gba", "amethyst_v141", "AMETHYST_V1_4_1"},
    {"Pokemon Celia's Stupid Romhack (v1.1.4).gba", "celia", NULL},
    {"Pokemon SoulGold (v1.1.4).gba", "soulgold", "SOULGOLD"},
    {"Pokemon SoulGold (v1.2).gba", "soulgold_v12", "SOULGOLD_V1_2"},
    {"Pokemon SoulGold (v1.2) (Alt 1).gba", "soulgold_v12b", "SOULGOLD_V1_2B"},
    {"Pokemon SoulGold (v1.2.1).gba", "soulgold_v121", "SOULGOLD_V1_2_1"},
    {"Pokemon Heart and Soul (v2.0.6).gba", "heart_and_soul", "HEART_AND_SOUL"},
    {"Pokemon Lazarus (v2.0).gba", "lazarus", "LAZARUS"},
    {"Pokemon Emerald Seaglass (v3.0).gba", "emerald_seaglass", "EMERALD_SEAGLASS"},
    {"Pokemon Too Many Types 2 (v1.5.2).gba", "tmt2", "TMT2"},
    {"Pokemon Emerald Rogue (v2.2.1-EX).gba", "emerald_rogue", "EMERALD_ROGUE"},
    {"Pokemon Glazed (v9.2.0).gba", "glazed", "GLAZED"},
    {"Pokemon Emerald Imperium (v1.3.1).gba", "imperium", "IMPERIUM"},
    {"Pokemon R.O.W.E. (v2.1.9.1 Experimental).gba", "rowe", "ROWE"},
    {"Pokemon Quetzal (Alpha 9.0) (English).gba", "quetzal", "QUETZAL"},
    {"Pokemon Ultra Violet (v1.22).gba", "ultra_violet", "ULTRA_VIOLET"},
    {"Pokemon Sword and Shield Ultimate Plus (v1.2.1.2).gba", "sword_shield_up", "SWORD_SHIELD"},
    {"Pokemon GS Chronicles (v2.7.6).gba", "gs_chronicles", "GS_CHRONICLES"},
    {"Super Mariomon (v1.5.1 Anniversary).gba", "mariomon_v1_5_1", "MARIOMON_V1_5_1"},
    {"Pokemon Elite Redux (2.65.4.1b).gba", "elite_redux", "ELITE_REDUX_V2_65_4_1B"},
    {"Pokemon Team Rocket Dragonsden Version.gba", "team_rocket", "TEAM_ROCKET"},
    {"Pokemon Wishes of Tomorrow (v1.2.6).gba", "wishes", "WISHES"},
    {"Pokemon Dreamstone Mysteries.gba", "dreamstone", "DREAMSTONE"},
    {"Super Mariomon (v1.3).gba", "mariomon_v1_3", "MARIOMON_V1_3"},
    {"Pokemon Generation 3 Evolved (v1.0.22).gba", "gen3_evolved", "GEN3_EVOLVED"},
    {"Pokemon Ceruleum (v1.1.1).gba", "ceruleum", "CERULEUM"},
    {"Pokemon RecordKeepers (v1.2.1).gba", "recordkeepers", "RECORDKEEPERS"},
    {"Pokemon Heart and Soul Legends (M9.16).gba", "heart_and_soul_legends", "HNS_LEGENDS"},
};

// BestEffortTest.siblings: games that, without their own configs, really are read right through another one.
static const char* sibling(const char* fixture) {
    static const char* const S[][2] = {
        {"orange_islands", "FIRERED"}, {"odyssey", "FIRERED"}, {"rocket_edition", "ORANGE_ISLANDS"}, {"ash_gray", "ORANGE_ISLANDS"},
        {"sword_shield_up", "AMETHYST"}, {"gs_chronicles", "UNBOUND"}, {"firered_vanilla", "ORANGE_ISLANDS"},
        {"leafgreen_rev1", "ORANGE_ISLANDS"},
    };
    for (size_t i = 0; i < sizeof S / sizeof S[0]; i++)
        if (!strcmp(S[i][0], fixture)) return S[i][1];
    return NULL;
}

int main(int argc, char** argv) {
    const char* fixtures = argc > 1 ? argv[1] : "";
    const char* roms = argc > 2 ? argv[2] : "";
    for (size_t i = 0; i < sizeof GAMES / sizeof GAMES[0]; i++) {
        char p[1024];
        snprintf(p, sizeof p, "%s/%s", roms, GAMES[i].rom);
        FILE* f = fopen(p, "rb");
        if (!f || !fixture(fixtures, GAMES[i].fixture)) {
            if (f) fclose(f);
            printf("skip %s\n", GAMES[i].rom);
            continue;
        }
        fseek(f, 0, SEEK_END);
        long n = ftell(f);
        fseek(f, 0, SEEK_SET);
        uint8_t* rom = malloc((size_t) n);
        if (!rom || fread(rom, 1, (size_t) n, f) != (size_t) n) { fclose(f); free(rom); continue; }
        fclose(f);
        struct pd_game g;
        memset(&g, 0, sizeof g);
        pd_game_detect(&g, rom, (size_t) n);
        g.rom = rom;
        g.romSize = (size_t) n;
        // As an unknown build of its base game, whatever its hash says.
        g.cfg = NULL;
        g.pickable = true;
        const struct pd_candidate* ks[PD_BE_MAX];
        int nk = pd_game_candidates(&g, ks, PD_BE_MAX);
        clock_t t0 = clock();
        struct pd_be_text* text = pd_be_text_build(&g, ks, nk);
        double ms = (double) (clock() - t0) * 1000 / CLOCKS_PER_SEC;
        static struct pd_be_verdict v;
        pd_be_evaluate(text, &g, rd, NULL, &v);
        const char* got = v.sure >= 0 ? v.fits[v.sure].k->id : NULL;
        bool ok = GAMES[i].id ? got && !strcmp(got, GAMES[i].id) : !got;
        ran++;
        if (!ok) bad++;
        printf("%s %-28s sure %-24s first %-24s (%d options, %.0f ms)\n", ok ? "PASS" : "FAIL", GAMES[i].fixture,
               got ? got : "-", v.count ? v.fits[0].k->id : "-", nk, ms);
        if (!ok)
            for (int j = 0; j < v.count && j < 3; j++)
                printf("     %s party=%d off=%d shown=%d/%d names=%d covers=%.2f inRom=%.2f\n", v.fits[j].k->id, v.fits[j].party, v.fits[j].off,
                       v.fits[j].shown, v.fits[j].shownOf, v.fits[j].namesHold, v.fits[j].covers, v.fits[j].inRom);
        // With no party, a guess only when the names say one game, and never another game than its own
        // (BestEffortTest.aNewGameGetsAGuessFromItsNames / aSharedBaseGetsNoGuess).
        pd_be_evaluate(text, &g, rd_empty, NULL, &v);
        const char* guess = v.guess >= 0 ? v.fits[v.guess].k->game : NULL;
        const char* own = NULL;
        for (int j = 0; j < nk && GAMES[i].id; j++)
            if (!strcmp(ks[j]->id, GAMES[i].id)) own = ks[j]->game;
        bool guessOk = v.sure < 0 && (!guess || (own && !strcmp(guess, own)));
        if (!strcmp(GAMES[i].fixture, "soulgold_v12")) guessOk = guessOk && guess && !strcmp(guess, "SOULGOLD");
        if (!strcmp(GAMES[i].fixture, "firered_vanilla")) guessOk = guessOk && !guess;
        if (guess) guesses++;
        if (!guessOk) {
            bad++;
            printf("FAIL %s with no party guesses %s\n", GAMES[i].fixture, guess ? v.fits[v.guess].k->id : "nothing");
        }
        pd_be_text_free(text);
        // With its own game's configs gone, nothing may be SURE but an engine sibling it really is (BestEffortTest.siblings).
        if (GAMES[i].id) {
            const char* game = NULL;
            for (int j = 0; j < nk; j++)
                if (!strcmp(ks[j]->id, GAMES[i].id)) game = ks[j]->game;
            const struct pd_candidate* rest[PD_BE_MAX];
            int nr = 0;
            for (int j = 0; j < nk; j++)
                if (strcmp(ks[j]->game, game)) rest[nr++] = ks[j];
            struct pd_be_text* t2 = pd_be_text_build(&g, rest, nr);
            pd_be_evaluate(t2, &g, rd, NULL, &v);
            const char* other = v.sure >= 0 ? v.fits[v.sure].k->game : NULL;
            const char* allowed = sibling(GAMES[i].fixture);
            if (other && (!allowed || strcmp(other, allowed))) {
                bad++;
                printf("FAIL %s without its own configs is SURE of %s\n", GAMES[i].fixture, v.fits[v.sure].k->id);
            }
            pd_be_text_free(t2);
        }
        free(rom);
    }
    printf("%d of %d read as their own game; %d guessed right with no party\n", ran - bad, ran, guesses);
    return bad ? 1 : 0;
}
