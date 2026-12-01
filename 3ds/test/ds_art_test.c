// DS cart names and icons (core/pd_ds_art.c). PD_DS_ROM = a cart (read in place), PD_DS_GAME = its game code (IPKE),
// PD_DS_ICONS = a folder for icon PNGs, PD_DS_SAVE = a save whose party is printed with names.
#include "../core/pd_ds_art.h"
#include "../desktop/pd_png.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <strings.h>
#include <time.h>

static int fails;
static size_t reads, readBytes;

#define CHECK(c, ...) \
    do { \
        if (!(c)) { \
            printf("FAIL line %d: ", __LINE__); \
            printf(__VA_ARGS__); \
            printf("\n"); \
            fails++; \
        } \
    } while (0)

static size_t file_read(void* ctx, uint32_t off, void* buf, size_t len) {
    FILE* f = ctx;
    if (fseek(f, (long) off, SEEK_SET)) return 0;
    reads++;
    readBytes += len;
    return fread(buf, 1, len, f);
}

static double now(void) {
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return (double) t.tv_sec * 1000 + (double) t.tv_nsec / 1e6;
}

static bool printable(const char* s) {
    if (!*s) return false;
    for (; *s; s++)
        if ((unsigned char) *s < 0x20) return false;
    return true;
}

static void write_icon(const char* dir, const char* tag, const uint32_t* argb) {
    enum { SCALE = 8, N = PD_DS_ICON * SCALE };
    uint32_t* px = malloc(N * N * sizeof *px);
    for (int y = 0; y < N; y++)
        for (int x = 0; x < N; x++) {
            uint32_t c = argb[(y / SCALE) * PD_DS_ICON + x / SCALE];
            px[y * N + x] = (c >> 24) ? (c & 0xFFFFFF) : (((x / 8 + y / 8) & 1) ? 0xC8C8C8 : 0xE8E8E8);
        }
    char path[512];
    snprintf(path, sizeof path, "%s/%s.png", dir, tag);
    printf("icon %s %s\n", path, pd_png_write(path, N, N, px) ? "written" : "NOT written");
    free(px);
}

static void level_unit_check(void) {
    struct pd_ds_art* a = calloc(1, sizeof *a);
    memset(a->growth, 0xFF, sizeof a->growth);
    a->personalOk = true;
    a->growth[25] = 0;
    a->growth[1] = 3;
    a->growth[2] = 5;
    CHECK(pd_ds_level_from_exp(a, 25, 0) == 1, "level 1 at 0 exp");
    CHECK(pd_ds_level_from_exp(a, 25, 1000) == 10, "medium fast 1000 = Lv10");
    CHECK(pd_ds_level_from_exp(a, 25, 999) == 9, "medium fast 999 = Lv9");
    CHECK(pd_ds_level_from_exp(a, 25, 1000000) == 100, "medium fast 1000000 = Lv100");
    CHECK(pd_ds_level_from_exp(a, 25, 4000000000u) == 100, "capped at 100");
    CHECK(pd_ds_level_from_exp(a, 1, 1059860) == 100, "medium slow Lv100");
    CHECK(pd_ds_level_from_exp(a, 1, 1059859) == 99, "medium slow just under Lv100");
    CHECK(pd_ds_level_from_exp(a, 2, 1250000) == 100, "slow Lv100");
    CHECK(pd_ds_level_from_exp(a, 2, 1249999) == 99, "slow just under Lv100");
    a->personalOk = false;
    a->growth[25] = 0xFF;
    CHECK(pd_ds_level_from_exp(a, 3, 1000) == 0, "no personal data = unknown");
    free(a);
}

int main(void) {
    level_unit_check();
    const char* rom = getenv("PD_DS_ROM");
    if (!rom || !*rom) {
        printf("skipped (no PD_DS_ROM)\n");
        return 0;
    }
    const char* code = getenv("PD_DS_GAME");
    enum pd_ds_game game = pd_ds_game_from_code(code && *code ? code : "IPKE");
    FILE* f = fopen(rom, "rb");
    if (!f) {
        printf("cannot open %s\n", rom);
        return 1;
    }
    struct pd_ds_art* a = malloc(sizeof *a);
    double t0 = now();
    bool ok = pd_ds_art_open(a, file_read, f, game);
    double tOpen = now();
    printf("open: %s %.2f ms, %zu reads, %zu bytes; art struct %zu bytes\n", ok ? "ok" : "FAILED", tOpen - t0, reads, readBytes,
           sizeof *a);
    if (!ok) {
        printf("archives did not resolve for this cart\n");
        free(a);
        fclose(f);
        return 1;
    }
    printf("icon palettes: %d\n", a->palCount);

    const bool g5 = pd_ds_game_gen5(game);
    const int sp4[] = {1, 16, 155, 493, 494};
    const int sp5[] = {1, 495, 498, 501, 494, 649};
    const int* sp = g5 ? sp5 : sp4;
    const size_t nsp = g5 ? sizeof sp5 / sizeof *sp5 : sizeof sp4 / sizeof *sp4;
    for (size_t i = 0; i < nsp; i++) printf("species %d = \"%s\"\n", sp[i], pd_ds_species_name(a, sp[i]));
    const int mv[] = {33, 43, 108};
    for (size_t i = 0; i < sizeof mv / sizeof *mv; i++) printf("move %d = \"%s\"\n", mv[i], pd_ds_move_name(a, mv[i]));
    const int it[] = {1, 17};
    for (size_t i = 0; i < sizeof it / sizeof *it; i++) printf("item %d = \"%s\"\n", it[i], pd_ds_item_name(a, it[i]));
    double tNames = now();
    printf("names: all three tables %.2f ms (open + tables %.2f ms); RAM kept: species %u, moves %u, items %u bytes\n",
           tNames - tOpen, tNames - t0, pd_ds_names_ram(a, 0), pd_ds_names_ram(a, 1), pd_ds_names_ram(a, 2));

    CHECK(!strcmp(pd_ds_species_name(a, 1), "BULBASAUR") || !strcmp(pd_ds_species_name(a, 1), "Bulbasaur"), "species 1");
    for (size_t i = 0; i < (g5 ? nsp : nsp - 1); i++) CHECK(printable(pd_ds_species_name(a, sp[i])), "species %d", sp[i]);
    for (size_t i = 0; i < sizeof mv / sizeof *mv; i++) CHECK(printable(pd_ds_move_name(a, mv[i])), "move %d", mv[i]);
    for (size_t i = 0; i < sizeof it / sizeof *it; i++) CHECK(printable(pd_ds_item_name(a, it[i])), "item %d", it[i]);
    if (g5) {
        CHECK(!strcasecmp(pd_ds_species_name(a, 494), "VICTINI"), "494 is Victini");
        CHECK(!strcasecmp(pd_ds_species_name(a, 495), "SNIVY"), "495 is Snivy");
        CHECK(!strcasecmp(pd_ds_species_name(a, 498), "TEPIG"), "498 is Tepig");
        CHECK(!strcasecmp(pd_ds_species_name(a, 501), "OSHAWOTT"), "501 is Oshawott");
        CHECK(!strcasecmp(pd_ds_species_name(a, 649), "GENESECT"), "649 is Genesect");
        CHECK(!strcasecmp(pd_ds_move_name(a, 33), "TACKLE"), "move 33");
        CHECK(!strcasecmp(pd_ds_item_name(a, 17), "POTION"), "item 17");
        CHECK(!strcasecmp(pd_ds_item_name(a, 1), "MASTER BALL"), "item 1");
        CHECK(pd_ds_growth(a, 25) == 0 && pd_ds_growth(a, 143) == 5 && pd_ds_growth(a, 1) == 3 && pd_ds_growth(a, 494) == 5 &&
                  pd_ds_growth(a, 649) == 5 && pd_ds_growth(a, 495) == 3,
              "growth rates %d %d %d %d %d %d", pd_ds_growth(a, 25), pd_ds_growth(a, 143), pd_ds_growth(a, 1), pd_ds_growth(a, 494),
              pd_ds_growth(a, 649), pd_ds_growth(a, 495));
        CHECK(pd_ds_growth(a, 0) == -1 && pd_ds_growth(a, 650) == -1, "growth out of range");
        CHECK(pd_ds_level_from_exp(a, 25, 1000) == 10 && pd_ds_level_from_exp(a, 1, 1059860) == 100 && pd_ds_level_from_exp(a, 143, 1249999) == 99,
              "levels from EXP");
    } else {
        CHECK(!strcasecmp(pd_ds_species_name(a, 155), "CYNDAQUIL"), "155 is Cyndaquil");
        CHECK(!strcasecmp(pd_ds_species_name(a, 16), "PIDGEY"), "16 is Pidgey");
        CHECK(!strcasecmp(pd_ds_move_name(a, 33), "TACKLE"), "move 33");
        CHECK(!strcasecmp(pd_ds_move_name(a, 108), "SMOKESCREEN"), "move 108");
        CHECK(!strcasecmp(pd_ds_item_name(a, 1), "MASTER BALL"), "item 1");
        CHECK(!strcasecmp(pd_ds_item_name(a, 17), "POTION"), "item 17");

        CHECK(pd_ds_growth(a, 25) == 0 && pd_ds_growth(a, 143) == 5 && pd_ds_growth(a, 94) == 3 && pd_ds_growth(a, 1) == 3,
              "growth rates %d %d %d %d", pd_ds_growth(a, 25), pd_ds_growth(a, 143), pd_ds_growth(a, 94), pd_ds_growth(a, 1));
        CHECK(pd_ds_growth(a, 0) == -1 && pd_ds_growth(a, 494) == -1, "growth out of range");
    }

    double t1 = now();
    uint32_t icon[PD_DS_ICON * PD_DS_ICON];
    const char* dir = getenv("PD_DS_ICONS");
    const int ic4[] = {16, 155, 1, 493};
    const int ic5[] = {495, 498, 501, 649, 494, 1, 16};
    const int* ic = g5 ? ic5 : ic4;
    const size_t nic = g5 ? sizeof ic5 / sizeof *ic5 : sizeof ic4 / sizeof *ic4;
    for (size_t i = 0; i < nic; i++) {
        bool got = pd_ds_icon(a, ic[i], false, icon);
        CHECK(got, "icon %d", ic[i]);
        int opaque = 0;
        for (int k = 0; k < PD_DS_ICON * PD_DS_ICON; k++) opaque += (icon[k] >> 24) != 0;
        CHECK(!got || opaque > 100, "icon %d has %d opaque pixels", ic[i], opaque);
        if (got && dir && (g5 || ic[i] == 16 || ic[i] == 155)) {
            char tag[32];
            snprintf(tag, sizeof tag, "icon_%d", ic[i]);
            write_icon(dir, tag, icon);
        }
    }
    CHECK(pd_ds_icon(a, 0, true, icon), "egg icon");
    if (dir) write_icon(dir, "icon_egg", icon);
    CHECK(!pd_ds_icon(a, 0, false, icon) && !pd_ds_icon(a, g5 ? 651 : 495, false, icon), "out of range refused");
    printf("%zu icons: %.2f ms\n", nic + 1, now() - t1);

    const char* savePath = getenv("PD_DS_SAVE");
    if (savePath && *savePath) {
        FILE* sf = fopen(savePath, "rb");
        uint8_t* buf = malloc(PD_DS_SAVE_SIZE + 0x1000);
        struct pd_ds_save* s = malloc(sizeof *s);
        size_t n = sf ? fread(buf, 1, PD_DS_SAVE_SIZE + 0x1000, sf) : 0;
        if (sf) fclose(sf);
        if (pd_ds_save_read(buf, n, game, s)) {
            printf("party of %d (%s):\n", s->partyCount, s->trainer);
            for (int i = 0; i < s->partyCount; i++) {
                const struct pd_ds_mon* m = &s->party[i];
                printf("  %s \"%s\" Lv%d item=%s moves:", m->egg ? "EGG" : pd_ds_species_name(a, m->species), m->nickname, m->level,
                       m->heldItem ? pd_ds_item_name(a, m->heldItem) : "-");
                for (int k = 0; k < 4; k++)
                    if (m->moves[k]) printf(" %s", pd_ds_move_name(a, m->moves[k]));
                printf("\n");
                CHECK(pd_ds_icon(a, m->species, m->egg, icon), "party icon %d", i);
                if (!m->egg) {
                    int lv = pd_ds_level_from_exp(a, m->species, m->exp);
                    printf("    exp %u growth %d -> Lv%d\n", m->exp, pd_ds_growth(a, m->species), lv);
                    CHECK(lv == m->level, "party %d: level from EXP %d, saved %d", i, lv, m->level);
                }
            }
        } else {
            printf("save not read\n");
            fails++;
        }
        for (int b = 0; b < s->boxCount; b++)
            for (int k = 0; k < PD_DS_BOX_SLOTS; k++) {
                const struct pd_ds_mon* m = &s->boxes[b].mons[k];
                if (m->empty || m->egg) continue;
                int lv = pd_ds_level_from_exp(a, m->species, m->exp);
                CHECK(lv >= 1 && lv <= 100, "box %d slot %d level %d", b + 1, k + 1, lv);
                for (int i = 0; i < s->partyCount; i++)
                    if (s->party[i].personality == m->personality)
                        CHECK(lv == s->party[i].level, "box %d slot %d: Lv%d from EXP, its party twin is Lv%d", b + 1, k + 1, lv, s->party[i].level);
            }
        free(buf);
        free(s);
    }

    pd_ds_art_close(a);
    free(a);
    fclose(f);
    printf(fails ? "FAILED: %d\n" : "ok\n", fails);
    return fails ? 1 : 0;
}
