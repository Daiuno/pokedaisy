// Gen 4 save reader (core/pd_save_ds.c). Set PD_DS_SAVE to a real save to read it; PD_DS_GAME is its game code (IPKE).
#include "../core/pd_save_ds.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

static int fails;

#define CHECK(c, ...) \
    do { \
        if (!(c)) { \
            printf("FAIL line %d: ", __LINE__); \
            printf(__VA_ARGS__); \
            printf("\n"); \
            fails++; \
        } \
    } while (0)

static void put16(uint8_t* b, size_t o, uint32_t v) { b[o] = (uint8_t) v; b[o + 1] = (uint8_t) (v >> 8); }

static void unit_checks(void) {
    CHECK(pd_ds_crc16((const uint8_t*) "123456789", 9) == 0x29B1, "crc16 vector");
    CHECK(pd_ds_crc16((const uint8_t*) "", 0) == 0xFFFF, "crc16 empty");

    CHECK(!strcmp(pd_ds_block_order(0), "ABCD"), "order 0");
    CHECK(!strcmp(pd_ds_block_order(23u << 13), "DCBA"), "order 23");
    CHECK(!strcmp(pd_ds_block_order(24u << 13), "ABCD"), "order wraps at 24");
    for (uint32_t i = 0; i < 24; i++) {
        const char* o = pd_ds_block_order(i << 13);
        int seen = 0;
        for (int k = 0; k < 4; k++) seen |= 1 << (o[k] - 'A');
        CHECK(seen == 15, "order %u is a permutation", i);
    }

    CHECK(pd_ds_game_from_code("IPKE") == PD_DS_HEARTGOLD, "IPKE");
    CHECK(pd_ds_game_from_code("IPGE") == PD_DS_SOULSILVER, "IPGE");
    CHECK(pd_ds_game_from_code("CPUE") == PD_DS_PLATINUM, "CPUE");
    CHECK(pd_ds_game_from_code("AGBE") == PD_DS_NONE, "foreign code");

    uint8_t src[40], enc[40], dec[40];
    for (int i = 0; i < 40; i++) src[i] = (uint8_t) (i * 7 + 1);
    pd_ds_crypt(src, 40, 0x1234, enc);
    CHECK(memcmp(src, enc, 40), "crypt changes the bytes");
    pd_ds_crypt(enc, 40, 0x1234, dec);
    CHECK(!memcmp(src, dec, 40), "crypt round trip");

    uint8_t logical[128] = { 0 }, rec[0x88] = { 0 }, stored[128];
    uint32_t pid = 0x5C1DA000u;
    put16(logical, 0, 25);
    put16(logical, 2, 17);
    put16(logical, 4, 12345);
    put16(logical, 6, 54321);
    put16(logical, 32, 85);
    put16(logical, 34, 98);
    logical[32 + 8] = 15;
    logical[32 + 9] = 30;
    logical[32 + 0x13] = 0x40;
    put16(logical, 64, 0x12C);
    put16(logical, 66, 0x12D);
    put16(logical, 68, 0xFFFF);
    uint32_t sum = 0;
    for (int i = 0; i < 64; i++) sum += (uint32_t) (logical[i * 2] | (logical[i * 2 + 1] << 8));
    sum &= 0xFFFF;
    const char* order = pd_ds_block_order(pid);
    CHECK(strcmp(order, "ABCD"), "test record uses a shuffled order");
    for (int s = 0; s < 4; s++) memcpy(stored + s * 32, logical + (order[s] - 'A') * 32, 32);
    put16(rec, 0, pid & 0xFFFF);
    put16(rec, 2, pid >> 16);
    put16(rec, 6, sum);
    pd_ds_crypt(stored, 128, sum, rec + 8);
    struct pd_ds_mon m;
    pd_ds_decode_mon(rec, &m);
    CHECK(m.checksumOk && !m.empty, "built record decodes");
    CHECK(m.species == 25 && m.heldItem == 17 && m.otId == 12345 && m.otSecret == 54321, "block A fields");
    CHECK(m.moves[0] == 85 && m.moves[1] == 98 && m.pp[0] == 15 && m.pp[1] == 30, "block B fields");
    CHECK(m.egg, "egg bit");
    CHECK(!strcmp(m.nickname, "BC"), "nickname '%s'", m.nickname);
    rec[20] ^= 1;
    pd_ds_decode_mon(rec, &m);
    CHECK(!m.checksumOk, "a flipped bit fails the checksum");
    memset(rec, 0, sizeof rec);
    pd_ds_decode_mon(rec, &m);
    CHECK(m.empty, "zero record is empty");

    uint8_t* junk = calloc(1, PD_DS_SAVE_SIZE);
    struct pd_ds_save* s = calloc(1, sizeof *s);
    CHECK(!pd_ds_save_read(junk, PD_DS_SAVE_SIZE, PD_DS_HEARTGOLD, s), "blank file refused");
    CHECK(!pd_ds_save_read(junk, PD_DS_SAVE_SIZE, PD_DS_PLATINUM, s), "blank file refused as Platinum");
    CHECK(!pd_ds_save_read(junk, 100, PD_DS_HEARTGOLD, s), "short file refused");
    CHECK(!pd_ds_save_read(junk, PD_DS_SAVE_SIZE, PD_DS_NONE, s), "no game refused");
    free(junk);
    free(s);
}

static void put32(uint8_t* b, size_t o, uint32_t v) {
    put16(b, o, v & 0xFFFF);
    put16(b, o + 2, v >> 16);
}

static void hgss_footer(uint8_t* f, size_t off, uint32_t size, int slot) {
    size_t o = off + size - 16;
    put32(f, o, 7);
    put32(f, o + 4, size);
    put32(f, o + 8, 0x20060623u);
    put16(f, o + 12, slot);
    put16(f, o + 14, pd_ds_crc16(f + off, size - 16));
}

static void play_time_check(void) {
    uint8_t* f = calloc(1, PD_DS_SAVE_SIZE);
    struct pd_ds_save* s = calloc(1, sizeof *s);
    put16(f, 0x64 + 0x22, 1234);
    f[0x64 + 0x24] = 56;
    f[0x64 + 0x25] = 7;
    hgss_footer(f, 0, 0xF628, 0);
    hgss_footer(f, 0xF700, 0x12310, 1);
    CHECK(pd_ds_save_read(f, PD_DS_SAVE_SIZE, PD_DS_HEARTGOLD, s), "synthetic HG save reads");
    CHECK(s->playHours == 1234 && s->playMinutes == 56 && s->playSeconds == 7, "play time %d:%d:%d", s->playHours, s->playMinutes,
          s->playSeconds);
    free(f);
    free(s);
}

static void real_save(const char* path, const char* code) {
    FILE* f = fopen(path, "rb");
    if (!f) {
        printf("skipped (no PD_DS_SAVE)\n");
        return;
    }
    uint8_t* buf = malloc(PD_DS_SAVE_SIZE + 0x1000);
    size_t n = fread(buf, 1, PD_DS_SAVE_SIZE + 0x1000, f);
    fclose(f);
    struct pd_ds_save* s = calloc(1, sizeof *s);
    enum pd_ds_game g = pd_ds_game_from_code(code);
    if (!pd_ds_save_read(buf, n, g, s)) {
        printf("FAIL: %s does not read as %s\n", path, code);
        fails++;
        return;
    }
    printf("%s: half %d counter %u\n", code, s->half, s->counter);
    printf("trainer %s  id %u/%u  gender %d  money %u  badges %d (%02X %02X)\n", s->trainer, s->trainerId, s->secretId,
           s->gender, s->money, s->badgeCount, s->badgeBits[0], s->badgeBits[1]);
    CHECK(s->generalOk && s->pcOk, "blocks valid");
    printf("play time %d:%02d:%02d\n", s->playHours, s->playMinutes, s->playSeconds);
    CHECK(s->playHours >= 0 && s->playHours < 1000 && s->playMinutes >= 0 && s->playMinutes < 60 && s->playSeconds >= 0 && s->playSeconds < 60,
          "play time plausible");
    const char* want = getenv("PD_DS_PLAYTIME");
    int wh, wm, ws;
    if (want && sscanf(want, "%d:%d:%d", &wh, &wm, &ws) == 3)
        CHECK(s->playHours == wh && s->playMinutes == wm && s->playSeconds == ws, "play time is %s", want);
    CHECK(s->partyCount >= 1 && s->partyCount <= 6, "party count %d", s->partyCount);
    for (int i = 0; i < s->partyCount; i++) {
        const struct pd_ds_mon* m = &s->party[i];
        printf("party %d: #%u %s Lv%u HP %u/%u item %u moves %u/%u/%u/%u pp %u/%u/%u/%u pid %08X ot %u%s%s ok=%d\n", i,
               m->species, m->nickname, m->level, m->hp, m->maxHp, m->heldItem, m->moves[0], m->moves[1], m->moves[2],
               m->moves[3], m->pp[0], m->pp[1], m->pp[2], m->pp[3], m->personality, m->otId, m->egg ? " EGG" : "",
               m->shiny ? " SHINY" : "", m->checksumOk);
        CHECK(m->checksumOk, "party %d checksum", i);
        CHECK(m->species >= 1 && m->species <= 493, "party %d species %u", i, m->species);
        CHECK(m->level >= 1 && m->level <= 100, "party %d level %u", i, m->level);
        CHECK(m->hp <= m->maxHp, "party %d hp", i);
    }
    int used = 0;
    for (int b = 0; b < s->boxCount; b++) {
        int in_box = 0;
        for (int k = 0; k < PD_DS_BOX_SLOTS; k++) in_box += !s->boxes[b].mons[k].empty;
        if (!in_box) continue;
        printf("box %d \"%s\"%s:\n", b + 1, s->boxes[b].name, b == s->currentBox ? " (current)" : "");
        for (int k = 0; k < PD_DS_BOX_SLOTS; k++) {
            const struct pd_ds_mon* m = &s->boxes[b].mons[k];
            if (m->empty) continue;
            used++;
            printf("  %2d: #%u %s item %u exp %u%s%s ok=%d\n", k + 1, m->species, m->nickname, m->heldItem, m->exp,
                   m->egg ? " EGG" : "", m->shiny ? " SHINY" : "", m->checksumOk);
            CHECK(m->checksumOk, "box %d slot %d checksum", b + 1, k + 1);
        }
    }
    printf("%d box Pokemon\n", used);
    free(buf);
    free(s);
}

int main(void) {
    unit_checks();
    play_time_check();
    const char* path = getenv("PD_DS_SAVE");
    const char* code = getenv("PD_DS_GAME");
    if (path && *path) real_save(path, code && *code ? code : "IPKE");
    else printf("skipped (no PD_DS_SAVE)\n");
    if (fails) {
        printf("%d failure(s)\n", fails);
        return 1;
    }
    printf("ds_save_test: ok\n");
    return 0;
}
