// Gen 4 / Gen 5 saves for COLLECTION, PAL PARK and POKé TRANSFER. The block layouts,
// checksums and record codecs are the app's Gen4Save.kt / Gen5Save.kt, ported to C.
#include "pd_ds_save.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

#include "pd_ds_tables_gen.h"
#include "pd_experience.h"
#include "pd_save.h"
#include "pd_tables.h"

#define HALF 0x40000
#define DS_RECORD 136
#define DS_PARTY_MAX 236
static int party_size(const struct pd_ds_save* s) { return s->l.gen5 ? 220 : 236; }
#define DS_LAST_SPECIES 649

static uint16_t u16(const uint8_t* b) { return (uint16_t) (b[0] | b[1] << 8); }
static uint8_t* pc_data(const struct pd_ds_save* s);
static uint32_t u32(const uint8_t* b) { return (uint32_t) b[0] | (uint32_t) b[1] << 8 | (uint32_t) b[2] << 16 | (uint32_t) b[3] << 24; }
static void put16(uint8_t* b, int o, unsigned v) { b[o] = (uint8_t) v; b[o + 1] = (uint8_t) (v >> 8); }
static void put32(uint8_t* b, int o, uint32_t v) { b[o] = (uint8_t) v; b[o + 1] = (uint8_t) (v >> 8); b[o + 2] = (uint8_t) (v >> 16); b[o + 3] = (uint8_t) (v >> 24); }

static uint16_t crc16(const uint8_t* b, int len) {
    uint16_t crc = 0xFFFF;
    for (int i = 0; i < len; i++) {
        crc ^= (uint16_t) b[i] << 8;
        for (int k = 0; k < 8; k++) crc = (uint16_t) ((crc & 0x8000) ? (crc << 1) ^ 0x1021 : crc << 1);
    }
    return crc;
}

static const struct pd_ds_layout GEN4[] = {
    {PD_DS_HGSS, "HEARTGOLD / SOULSILVER", 0x80000, 0, 0xF628, 0xF700, 0x12310, HALF,
     18, 0x1000, 0x12000, 0x12008, 0x12004, 0x64, 0x90, 0x98, 0x337, 0x1E,
     0x12B8, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, false},
    {PD_DS_PLATINUM, "PLATINUM", 0x80000, 0xCF2C, 0xCF2C, 0xCF2C, 0x121E4, HALF,
     18, 0xFF0, 0, 0x11EE4, -1, 0x68, 0x98, 0xA0, 0x319, 0x1E,
     0x1328, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, false},
    {PD_DS_DP, "DIAMOND / PEARL", 0x80000, 0xC100, 0xC100, 0xC100, 0x121E0, HALF,
     18, 0xFF0, 0, 0x11EE4, -1, 0x64, 0x90, 0x98, 0x139, 0x1E,
     0x12DC, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, false},
};

static const struct pd_ds_layout GEN5[] = {
    {PD_DS_BW, "BLACK / WHITE", 0x24000, 0, 0, 0, 0, 0, 24, 0x1000, 0, 0, -1, 0x19400, 0x18E00, 0x18E08, 0, 0,
     0x21600, 0x4D4, 55, 0x23F00, 0x8C, 0, 0x9C0, 0x68, 0x21200, 0xEC, 0x534, true},
    {PD_DS_B2W2, "BLACK 2 / WHITE 2", 0x26000, 0, 0, 0, 0, 0, 24, 0x1000, 0, 0, -1, 0x19400, 0x18E00, 0x18E08, 0, 0,
     0x21400, 0x4DC, 54, 0x25F00, 0x94, 0, 0x9EC, 0xB0, 0x21100, 0xF0, 0x534, true},
};

static const uint8_t ORDER_ABCD[24][4] = {
    {0, 1, 2, 3}, {0, 1, 3, 2}, {0, 2, 1, 3}, {0, 2, 3, 1}, {0, 3, 1, 2}, {0, 3, 2, 1},
    {1, 0, 2, 3}, {1, 0, 3, 2}, {1, 2, 0, 3}, {1, 2, 3, 0}, {1, 3, 0, 2}, {1, 3, 2, 0},
    {2, 0, 1, 3}, {2, 0, 3, 1}, {2, 1, 0, 3}, {2, 1, 3, 0}, {2, 3, 0, 1}, {2, 3, 1, 0},
    {3, 0, 1, 2}, {3, 0, 2, 1}, {3, 1, 0, 2}, {3, 1, 2, 0}, {3, 2, 0, 1}, {3, 2, 1, 0},
};

static void crypt(uint8_t* buf, int len, uint32_t seed) {
    uint32_t s = seed;
    for (int i = 0; i < len; i += 2) {
        s = s * 0x41C64E6D + 0x6073;
        uint16_t w = (uint16_t) (u16(buf + i) ^ (s >> 16));
        buf[i] = (uint8_t) w;
        buf[i + 1] = (uint8_t) (w >> 8);
    }
}

static bool all_zero(const uint8_t* p, int n) {
    for (int i = 0; i < n; i++) if (p[i]) return false;
    return true;
}

static const char* decode_record(const uint8_t* raw, uint8_t* logical, bool* ok) {
    if (all_zero(raw, DS_RECORD)) return NULL;
    uint32_t pid = u32(raw);
    uint16_t sum = u16(raw + 6);
    uint8_t stored[128];
    memcpy(stored, raw + 8, 128);
    crypt(stored, 128, sum);
    const uint8_t* order = ORDER_ABCD[((pid >> 13) & 0x1F) % 24];
    memset(logical, 0, 128);
    for (int slot = 0; slot < 4; slot++) memcpy(logical + order[slot] * 32, stored + slot * 32, 32);
    uint16_t check = 0;
    for (int i = 0; i < 64; i++) check = (uint16_t) (check + u16(logical + i * 2));
    *ok = check == sum;
    return NULL;
}

static void encode_record(uint32_t pid, uint16_t flags, const uint8_t* logical, uint8_t out[DS_RECORD]) {
    uint16_t sum = 0;
    for (int i = 0; i < 64; i++) sum = (uint16_t) (sum + u16(logical + i * 2));
    const uint8_t* order = ORDER_ABCD[((pid >> 13) & 0x1F) % 24];
    uint8_t stored[128];
    for (int slot = 0; slot < 4; slot++) memcpy(stored + slot * 32, logical + order[slot] * 32, 32);
    put32(out, 0, pid);
    put16(out, 4, flags);
    put16(out, 6, sum);
    memcpy(out + 8, stored, 128);
    crypt(out + 8, 128, sum);
}

static int level_for(int species, uint32_t exp) {
    static uint8_t national_rate[DS_LAST_SPECIES + 1];
    static bool ready;
    if (!ready) {
        for (int i = 1; i < PD_SAVE_SPECIES && i < pd_growth_rates_count; i++) {
            int n = pd_species_national[i];
            if (n > 0 && n <= DS_LAST_SPECIES) national_rate[n] = pd_growth_rates[i];
        }
        ready = true;
    }
    int rate = species > 0 && species <= DS_LAST_SPECIES ? national_rate[species] : 0;
    if (rate < 0 || rate > 5) rate = 0;
    int level = 1;
    while (level < 100 && exp >= pd_experience_tables[rate][level + 1]) level++;
    return level;
}

const char* pd_ds_save_species_name(int species) {
    if (species > 0 && species < pd_ds_species_names_count && pd_ds_species_names[species]) return pd_ds_species_names[species];
    return "?";
}

static void decode_name4(const uint8_t* b, int off, int chars, char* out, size_t len) {
    size_t n = 0;
    for (int i = 0; i < chars && n + 1 < len; i++) {
        uint16_t code = u16(b + off + i * 2);
        if (code == 0xFFFF || code == 0) break;
        char ch = '?';
        if (code >= 32 && code < 127) ch = (char) code;
        else for (int a = 0; a < 128; a++) if (pd_ds_char_codes[a] == code) { ch = (char) a; break; }
        if (ch == ' ' || (ch >= 32 && ch < 127)) out[n++] = ch;
    }
    out[n] = 0;
}

static void decode_name5(const uint8_t* b, int off, int chars, char* out, size_t len) {
    size_t n = 0;
    for (int i = 0; i < chars && n + 1 < len; i++) {
        uint16_t code = u16(b + off + i * 2);
        if (code == 0xFFFF || code == 0) break;
        if (code == 0x246D || code == 0x246E) out[n++] = code == 0x246D ? 'M' : 'F';
        else if (code >= 32 && code < 127) out[n++] = (char) code;
    }
    out[n] = 0;
}

static void encode_name4(const char* text, uint8_t* out, int chars) {
    memset(out, 0, (size_t) chars * 2);
    int i = 0;
    for (; text[i] && i < chars - 1; i++) {
        unsigned char c = (unsigned char) text[i];
        put16(out, i * 2, pd_ds_char_codes[c < 128 ? c : '?']);
    }
    if (i < chars) put16(out, i * 2, 0xFFFF);
}

static void encode_name5(const char* text, uint8_t* out, int chars) {
    memset(out, 0, (size_t) chars * 2);
    int i = 0;
    for (; text[i] && i < chars - 1; i++) put16(out, i * 2, (unsigned char) text[i]);
    if (i < chars) put16(out, i * 2, 0xFFFF);
}

void pd_ds_read_record(const uint8_t raw[136], bool party, const uint8_t* partyBytes, struct pd_ds_mon* out) {
    memset(out, 0, sizeof *out);
    memcpy(out->raw, raw, DS_RECORD);
    bool ok = false;
    if (all_zero(raw, DS_RECORD)) {
        out->empty = true;
        out->checksumOk = true;
        return;
    }
    decode_record(raw, out->logical, &ok);
    out->checksumOk = ok;
    out->empty = ok && u16(out->logical) == 0;
    out->badEgg = !ok || (u16(raw + 4) & 4);
    out->pid = u32(raw);
    out->otId = u32(out->logical + 4);
    out->otTid = out->otId & 0xFFFF;
    out->otSid = (out->otId >> 16) & 0xFFFF;
    const uint8_t* a = out->logical;
    const uint8_t* b = out->logical + 32;
    const uint8_t* c = out->logical + 64;
    const uint8_t* d = out->logical + 96;
    out->species = u16(a);
    out->heldItem = u16(a + 2);
    out->exp = u32(a + 8);
    out->friendship = a[0x0C];
    out->ability = a[0x0D];
    out->language = a[0x0F];
    for (int i = 0; i < 6; i++) out->evs[i] = a[0x10 + i];
    for (int i = 0; i < 6; i++) out->contest[i] = a[0x16 + i];
    for (int i = 0; i < 4; i++) out->moves[i] = u16(b + i * 2);
    for (int i = 0; i < 4; i++) out->pp[i] = b[8 + i];
    out->ppBonuses = 0;
    for (int i = 0; i < 4; i++) out->ppBonuses |= ((b[0x0C + i] & 3) << (i * 2));
    uint32_t ivw = u32(b + 0x10);
    for (int i = 0; i < 6; i++) out->ivs[i] = (ivw >> (i * 5)) & 0x1F;
    out->egg = (ivw >> 30) & 1;
    out->nature = b[0x19];
    out->gender = (b[0x18] >> 1) & 3;
    out->form = b[0x18] >> 3;
    out->pokerus = d[0x1A];
    out->metLevel = d[0x1C] & 0x7F;
    out->metLocation = u16(d + 0x18);
    out->ball = d[0x1B];
    if (out->ball == 0) out->ball = d[0x1E];
    decode_name4(c, 0, 11, out->nickname, sizeof out->nickname);
    decode_name4(d, 0, 8, out->otName, sizeof out->otName);
    if (out->language == 0) out->language = 2;
    out->level = party && partyBytes ? partyBytes[4] : level_for(out->species, out->exp);
    if (out->level < 1 || out->level > 100) out->level = level_for(out->species, out->exp);
    if (out->level < 1) out->level = 1;
    if (out->level > 100) out->level = 100;
}

bool pd_ds_shiny(const struct pd_ds_mon* m) { return pd_save_is_shiny(m->pid, m->otId); }

bool pd_ds_return_item(struct pd_ds_save* s, int item) {
    if (item == 0 || s->l.gen5) return true;
    static const int hgssPockets[] = {165, 50, 101, 12, 40, 64, 24, 30};
    static const int sinnohPockets[] = {165, 50, 100, 12, 40, 64, 15, 30};
    const int* sizes = s->l.kind == PD_DS_HGSS ? hgssPockets : sinnohPockets;
    int off = s->l.kind == PD_DS_HGSS ? 0x644 : s->l.kind == PD_DS_PLATINUM ? 0x630 : 0x624;
    int firstEmpty = -1;
    for (int p = 0; p < 8; p++) {
        for (int i = 0; i < sizes[p]; i++, off += 4) {
            int have = u16(s->general + off), qty = u16(s->general + off + 2);
            if (have == item && qty > 0 && qty < 999) { put16(s->general, off + 2, (unsigned) (qty + 1)); s->dirty = true; return true; }
            if (p == 0 && firstEmpty < 0 && (have == 0 || qty == 0)) firstEmpty = off;
        }
    }
    if (firstEmpty < 0) return false;
    put16(s->general, firstEmpty, (unsigned) item);
    put16(s->general, firstEmpty + 2, 1);
    s->dirty = true;
    return true;
}

static const char* parse_hgss(struct pd_ds_save* s, int half) {
    int base = half * HALF;
    int go = base + s->l.general, po = base + s->l.pc;
    const uint8_t* gf = s->raw + go + s->l.generalSize - 16;
    const uint8_t* pf = s->raw + po + s->l.pcSize - 16;
    uint32_t gm = u32(gf + 8), pm = u32(pf + 8);
    if (gm != 0x20060623 && gm != 0x20070903) return "no footer";
    if (gm != pm || u32(gf + 4) != (uint32_t) s->l.generalSize || u32(pf + 4) != (uint32_t) s->l.pcSize) return "bad size";
    if (crc16(s->raw + go, s->l.generalSize - 16) != u16(gf + 14)) return "bad checksum";
    if (crc16(s->raw + po, s->l.pcSize - 16) != u16(pf + 14)) return "bad checksum";
    if (u32(gf) != u32(pf)) return "counts differ";
    if (!s->general) {
        s->general = malloc((size_t) s->l.generalSize);
        s->pc = malloc((size_t) s->l.pcSize);
    }
    memcpy(s->general, s->raw + go, (size_t) s->l.generalSize);
    memcpy(s->pc, s->raw + po, (size_t) s->l.pcSize);
    s->half = s->pcHalf = half;
    s->counter = u32(gf);
    return NULL;
}

static const char* parse_sinnoh_block(struct pd_ds_save* s, int off, int size, int id, uint32_t* count, uint32_t* global) {
    const uint8_t* f = s->raw + off + size - 20;
    if (u32(f + 8) != (uint32_t) size || u32(f + 12) != 0x20060623 || f[16] != id) return "no footer";
    if (crc16(s->raw + off, size - 20) != u16(f + 18)) return "bad checksum";
    *count = u32(f + 4);
    *global = u32(f);
    return NULL;
}

static const char* parse_sinnoh(struct pd_ds_save* s) {
    uint32_t bestG = 0, bestP = 0;
    int gh = -1, ph = -1;
    for (int half = 0; half < 2; half++) {
        uint32_t c, g;
        if (!parse_sinnoh_block(s, half * HALF + s->l.general, s->l.generalSize, 0, &c, &g) &&
            (gh < 0 || c > bestG)) { bestG = c; gh = half; }
        if (!parse_sinnoh_block(s, half * HALF + s->l.pc, s->l.pcSize, 1, &c, &g) &&
            (ph < 0 || c > bestP)) { bestP = c; ph = half; }
    }
    if (gh < 0 || ph < 0) return "no save copy";
    s->general = malloc((size_t) s->l.generalSize);
    s->pc = malloc((size_t) s->l.pcSize);
    if (!s->general || !s->pc) return "out of memory";
    memcpy(s->general, s->raw + gh * HALF + s->l.general, (size_t) s->l.generalSize);
    memcpy(s->pc, s->raw + ph * HALF + s->l.pc, (size_t) s->l.pcSize);
    s->half = gh;
    s->pcHalf = ph;
    s->generalCount = bestG;
    s->pcCount = bestP;
    s->counter = bestG;
    return NULL;
}

static const char* open_gen4(struct pd_ds_save* s) {
    if (s->rawLen < 0x80000) return "not a DS save";
    for (size_t i = 0; i < sizeof GEN4 / sizeof GEN4[0]; i++) {
        struct pd_ds_save attempt = *s;
        attempt.general = attempt.pc = NULL;
        attempt.l = GEN4[i];
        const char* why;
        if (attempt.l.kind == PD_DS_HGSS) {
            struct pd_ds_save a = *s, b = *s;
            a.general = a.pc = b.general = b.pc = NULL;
            a.l = b.l = attempt.l;
            const char* ea = parse_hgss(&a, 0);
            if (ea) { free(a.general); free(a.pc); a.general = a.pc = NULL; }
            const char* eb = parse_hgss(&b, 1);
            if (eb) { free(b.general); free(b.pc); b.general = b.pc = NULL; }
            if (ea && eb) { free(a.general); free(a.pc); free(b.general); free(b.pc); continue; }
            bool bNewer = false;
            if (!ea && !eb)
                bNewer = (b.counter == 0 && a.counter == 0xFFFFFFFF) ||
                         (!(a.counter == 0 && b.counter == 0xFFFFFFFF) && b.counter > a.counter);
            else if (!eb) bNewer = true;
            attempt = bNewer ? b : a;
            struct pd_ds_save* other = bNewer ? &a : &b;
            free(other->general);
            free(other->pc);
            why = NULL;
        } else {
            why = parse_sinnoh(&attempt);
        }
        if (!why) {
            *s = attempt;
            return NULL;
        }
        free(attempt.general);
        free(attempt.pc);
    }
    return "not a Gen 4 save";
}

static const char* open_gen5(struct pd_ds_save* s) {
    if (s->rawLen < 0x80000) return "not a DS save";
    for (size_t i = 0; i < sizeof GEN5 / sizeof GEN5[0]; i++) {
        struct pd_ds_layout l = GEN5[i];
        int footer = l.checksums + l.checksumsLen + 8;
        if (u32(s->raw + footer) != 0x31053527) continue;
        if (crc16(s->raw + l.checksums, l.checksumsLen) != u16(s->raw + l.checksums + l.checksumsLen + 0x0E)) return "bad checksums";
        if (u32(s->raw + l.dex) != 0xBEEFCAFE) return "bad Pokédex";
        s->l = l;
        s->general = malloc((size_t) l.size);
        if (!s->general) return "out of memory";
        memcpy(s->general, s->raw, (size_t) l.size);
        s->pc = s->general;
        return NULL;
    }
    return "not a Gen 5 save";
}

const char* pd_ds_open(struct pd_ds_save* s, const uint8_t* bytes, size_t len) {
    memset(s, 0, sizeof *s);
    if (len < 0x80000) return "not a DS save";
    s->raw = malloc(len);
    if (!s->raw) return "out of memory";
    memcpy(s->raw, bytes, len);
    s->rawLen = len;
    if (!open_gen5(s)) return NULL;
    free(s->general);
    s->general = s->pc = NULL;
    if (!open_gen4(s)) return NULL;
    free(s->raw);
    memset(s, 0, sizeof *s);
    return "not a Gen 4 or Gen 5 save";
}

void pd_ds_close(struct pd_ds_save* s) {
    if (!s) return;
    free(s->raw);
    if (s->pc != s->general) free(s->pc);
    free(s->general);
    memset(s, 0, sizeof *s);
}

const char* pd_ds_build(struct pd_ds_save* s, uint8_t** out, size_t* len) {
    *out = NULL;
    *len = 0;
    uint8_t* o = malloc(s->rawLen);
    if (!o) return "out of memory";
    memcpy(o, s->raw, s->rawLen);
    if (s->l.gen5) {
        memcpy(o, s->general, (size_t) s->l.size);
        struct block { int off, len, idx; } blocks[30];
        int n = 0;
        blocks[n++] = (struct block){0, 0x3E0, 0};
        for (int i = 0; i < s->l.boxes; i++) blocks[n++] = (struct block){0x400 + i * 0x1000, 0xFF0, i + 1};
        blocks[n++] = (struct block){0x18400, s->l.itemsLen, 25};
        blocks[n++] = (struct block){0x18E00, s->l.partyLen, 26};
        blocks[n++] = (struct block){0x19400, s->l.trainerLen, 27};
        blocks[n++] = (struct block){s->l.money, s->l.moneyLen, 52};
        blocks[n++] = (struct block){s->l.dex, s->l.dexLen, s->l.dexIndex};
        for (int i = 0; i < n; i++) {
            if (!memcmp(o + blocks[i].off, s->raw + blocks[i].off, (size_t) blocks[i].len)) continue;
            uint16_t c = crc16(o + blocks[i].off, blocks[i].len);
            put16(o, blocks[i].off + blocks[i].len + 2, c);
            put16(o, s->l.checksums + 2 * blocks[i].idx, c);
        }
        put16(o, s->l.checksums + s->l.checksumsLen + 0x0E, crc16(o + s->l.checksums, s->l.checksumsLen));
        memcpy(o + s->l.size, o, (size_t) s->l.size);
        *out = o;
        *len = s->rawLen;
        return NULL;
    }
    // Gen 4: the other copies, the way the games save.
    int go = (1 - s->half) * HALF + s->l.general;
    int po = (1 - s->pcHalf) * HALF + s->l.pc;
    uint8_t* g = malloc((size_t) s->l.generalSize);
    uint8_t* p = malloc((size_t) s->l.pcSize);
    if (!g || !p) { free(g); free(p); free(o); return "out of memory"; }
    memcpy(g, s->general, (size_t) s->l.generalSize);
    memcpy(p, s->pc, (size_t) s->l.pcSize);
    if (s->l.kind == PD_DS_HGSS) {
        uint32_t next = s->counter + 1;
        int gf = s->l.generalSize - 16, pf = s->l.pcSize - 16;
        put32(g, gf, next); put32(g, gf + 4, (uint32_t) s->l.generalSize); put32(g, gf + 8, 0x20060623);
        put16(g, gf + 12, 0); put16(g, gf + 14, crc16(g, gf));
        if (s->l.modifiedFlags >= 0) put32(p, s->l.modifiedFlags, (1u << 18) - 1);
        put32(p, pf, next); put32(p, pf + 4, (uint32_t) s->l.pcSize); put32(p, pf + 8, 0x20060623);
        put16(p, pf + 12, 1); put16(p, pf + 14, crc16(p, pf));
    } else {
        int gf = s->l.generalSize - 20, pf = s->l.pcSize - 20;
        uint32_t global = s->generalCount + 1;
        put32(g, gf, global); put32(g, gf + 4, s->generalCount + 1); put32(g, gf + 8, (uint32_t) s->l.generalSize);
        put32(g, gf + 12, 0x20060623); g[gf + 16] = 0; g[gf + 17] = 0; put16(g, gf + 18, crc16(g, gf));
        put32(p, pf, global); put32(p, pf + 4, s->pcCount + 1); put32(p, pf + 8, (uint32_t) s->l.pcSize);
        put32(p, pf + 12, 0x20060623); p[pf + 16] = 1; p[pf + 17] = 0; put16(p, pf + 18, crc16(p, pf));
    }
    memcpy(o + go, g, (size_t) s->l.generalSize);
    memcpy(o + po, p, (size_t) s->l.pcSize);
    free(g);
    free(p);
    *out = o;
    *len = s->rawLen;
    return NULL;
}

const char* pd_ds_trainer_name(const struct pd_ds_save* s, char* out, size_t len) {
    if (s->l.gen5) decode_name5(s->general + s->l.trainer + 4, 0, 8, out, len);
    else decode_name4(s->general + s->l.trainer, 0, 8, out, len);
    return out;
}

int pd_ds_trainer_language(const struct pd_ds_save* s) {
    return s->general[s->l.trainer + 0x1E];
}

bool pd_ds_national_dex(const struct pd_ds_save* s) {
    if (s->l.gen5) return (u32(s->general + s->l.dex + 4) & 1) != 0;
    return s->general[s->l.nationalDex] != 0;
}

int pd_ds_current_box(const struct pd_ds_save* s) {
    int box = s->l.gen5 ? s->general[0] : (s->l.curBox >= 0 ? (int) u32(pc_data(s) + s->l.curBox) : 0);
    if (box < 0 || box >= s->l.boxes) box = 0;
    return box;
}

static int box_off(const struct pd_ds_save* s, int box, int slot) {
    if (s->l.gen5) return 0x400 + box * 0x1000 + slot * 0x88;
    return (s->l.kind == PD_DS_HGSS ? 0 : 4) + box * s->l.boxStride + slot * 0x88;
}

static uint8_t* pc_data(const struct pd_ds_save* s) { return s->l.gen5 ? s->general : s->pc; }

int pd_ds_party_count(const struct pd_ds_save* s) {
    int n = (int) u32(s->general + s->l.party + 4);
    return n < 0 ? 0 : n > 6 ? 6 : n;
}

bool pd_ds_party_mon(const struct pd_ds_save* s, int i, struct pd_ds_mon* out) {
    if (i < 0 || i >= pd_ds_party_count(s)) return false;
    const int size = party_size(s);
    int off = s->l.partyMons + i * size;
    uint8_t ext[DS_PARTY_MAX - DS_RECORD] = {0};
    memcpy(ext, s->general + off + DS_RECORD, size - DS_RECORD);
    crypt(ext, size - DS_RECORD, u32(s->general + off));
    pd_ds_read_record(s->general + off, true, ext, out);
    return !out->empty;
}

bool pd_ds_box_mon(const struct pd_ds_save* s, int box, int slot, struct pd_ds_mon* out) {
    if (box < 0 || box >= s->l.boxes || slot < 0 || slot >= 30) return false;
    pd_ds_read_record(pc_data(s) + box_off(s, box, slot), false, NULL, out);
    return !out->empty;
}

bool pd_ds_slot_empty(const struct pd_ds_save* s, int box, int slot) {
    struct pd_ds_mon m;
    return !pd_ds_box_mon(s, box, slot, &m) || m.empty;
}

int pd_ds_box_count(const struct pd_ds_save* s, int box) {
    int n = 0;
    for (int i = 0; i < 30; i++) n += !pd_ds_slot_empty(s, box, i);
    return n;
}

const char* pd_ds_put_record(struct pd_ds_save* s, int box, int slot, const uint8_t record[136]) {
    if (box < 0 || box >= s->l.boxes || slot < 0 || slot >= 30) return "no such box slot";
    memcpy(pc_data(s) + box_off(s, box, slot), record, DS_RECORD);
    s->dirty = true;
    return NULL;
}

const char* pd_ds_take_out(struct pd_ds_save* s, int box, int slot) {
    if (box < 0 || box >= s->l.boxes || slot < 0 || slot >= 30) return "no such box slot";
    uint8_t empty[DS_RECORD] = {0};
    encode_record(0, 0, (const uint8_t[128]){0}, empty);
    memcpy(pc_data(s) + box_off(s, box, slot), empty, DS_RECORD);
    s->dirty = true;
    return NULL;
}

const char* pd_ds_live_attach(struct pd_ds_save* s, enum pd_ds_kind kind, uint8_t* general) {
    if (!s || !general) return "no save";
    const struct pd_ds_layout* found = NULL;
    for (size_t i = 0; i < sizeof GEN4 / sizeof GEN4[0]; i++) if (GEN4[i].kind == kind) found = &GEN4[i];
    for (size_t i = 0; i < sizeof GEN5 / sizeof GEN5[0]; i++) if (GEN5[i].kind == kind) found = &GEN5[i];
    if (!found) return "no layout";
    memset(s, 0, sizeof *s);
    s->l = *found;
    s->general = general;
    // Sinnoh / Johto: [general] is the save image's first block, which the layout's offsets are from, so the PC block
    // follows it at the layout's own offset. Gen 5 keeps the PC in the same image (pc == general), its box records at
    // their own offsets.
    s->pc = s->l.gen5 ? general : general + s->l.pc;
    return NULL;
}

const char* pd_ds_live_deposit(struct pd_ds_save* s, int partySlot, int box) {
    const int count = pd_ds_party_count(s);
    if (partySlot < 0 || partySlot >= count) return "no such party slot";
    if (box < 0 || box >= s->l.boxes) return "no such box";
    int target = -1;
    for (int i = 0; i < 30; i++) if (pd_ds_slot_empty(s, box, i)) { target = i; break; }
    if (target < 0) return "the box is full";
    uint8_t record[DS_RECORD];
    const int size = party_size(s);
    uint8_t* party = s->general + s->l.partyMons;
    memcpy(record, party + partySlot * size, DS_RECORD);
    const char* why = pd_ds_put_record(s, box, target, record);
    if (why) return why;
    uint8_t* last = party + (count - 1) * size;
    if (partySlot < count - 1) memmove(party + partySlot * size, party + (partySlot + 1) * size, (size_t) (count - 1 - partySlot) * size);
    memset(last, 0, size);
    put32(s->general + s->l.party, 4, (uint32_t) (count - 1));
    s->dirty = true;
    return NULL;
}

static void party_tail(uint8_t* tail, int len, int level, const int stats[6], uint32_t pid) {
    memset(tail, 0, len);
    level = level < 1 ? 1 : level > 100 ? 100 : level;
    const int hp = stats && stats[0] > 0 ? stats[0] : level * 2 + 10;
    tail[4] = (uint8_t) level;
    put16(tail, 6, (unsigned) hp);
    put16(tail, 8, (unsigned) hp);
    for (int i = 0; i < 6; i++) put16(tail, 10 + i * 2, (unsigned) (stats && stats[i] > 0 ? stats[i] : hp));
    crypt(tail, len, pid);
}

const char* pd_ds_live_swap(struct pd_ds_save* s, int partySlot, int box, int slot, const int stats[6]) {
    const int count = pd_ds_party_count(s);
    if (partySlot < 0 || partySlot >= count) return "no such party slot";
    if (box < 0 || box >= s->l.boxes || slot < 0 || slot >= 30) return "no such box slot";
    struct pd_ds_mon mon;
    if (!pd_ds_box_mon(s, box, slot, &mon) || mon.empty) return "nothing there";
    const int size = party_size(s), ext = size - DS_RECORD;
    uint8_t boxRecord[DS_RECORD], partyRecord[DS_RECORD], tail[DS_PARTY_MAX - DS_RECORD];
    uint8_t* party = s->general + s->l.partyMons + partySlot * size;
    memcpy(partyRecord, party, DS_RECORD);
    memcpy(boxRecord, s->pc + box_off(s, box, slot), DS_RECORD);
    party_tail(tail, ext, mon.level, stats, mon.pid);
    const char* why = pd_ds_put_record(s, box, slot, partyRecord);
    if (why) return why;
    memcpy(party, boxRecord, DS_RECORD);
    memcpy(party + DS_RECORD, tail, ext);
    s->dirty = true;
    return NULL;
}

const char* pd_ds_live_move(struct pd_ds_save* s, int fromBox, int fromSlot, int toBox, int toSlot) {
    if (!s) return "no save";
    if (fromBox < 0 || fromBox >= s->l.boxes || fromSlot < 0 || fromSlot >= 30) return "no such box slot";
    if (toBox < 0 || toBox >= s->l.boxes || toSlot < 0 || toSlot >= 30) return "no such box slot";
    if (fromBox == toBox && fromSlot == toSlot) return NULL;
    uint8_t* from = pc_data(s) + box_off(s, fromBox, fromSlot);
    uint8_t* to = pc_data(s) + box_off(s, toBox, toSlot);
    uint8_t a[DS_RECORD], b[DS_RECORD];
    memcpy(a, from, DS_RECORD);
    memcpy(b, to, DS_RECORD);
    memcpy(to, a, DS_RECORD);
    memcpy(from, b, DS_RECORD);
    s->dirty = true;
    return NULL;
}

const char* pd_ds_live_withdraw(struct pd_ds_save* s, int box, int slot, const int stats[6]) {
    const int count = pd_ds_party_count(s);
    if (count >= 6) return "the party is full";
    if (box < 0 || box >= s->l.boxes || slot < 0 || slot >= 30) return "no such box slot";
    struct pd_ds_mon mon;
    if (!pd_ds_box_mon(s, box, slot, &mon) || mon.empty) return "nothing there";
    uint8_t record[DS_RECORD];
    memcpy(record, s->pc + box_off(s, box, slot), DS_RECORD);
    const int size = party_size(s), ext = size - DS_RECORD;
    uint8_t* dest = s->general + s->l.partyMons + count * size;
    memset(dest, 0, size);
    memcpy(dest, record, DS_RECORD);
    // The party fields: status, level, HP and the six battle stats, encrypted as the game keeps them.
    uint8_t tail[DS_PARTY_MAX - DS_RECORD];
    party_tail(tail, ext, mon.level, stats, mon.pid);
    memcpy(dest + DS_RECORD, tail, ext);
    const char* why = pd_ds_take_out(s, box, slot);
    if (why) return why;
    put32(s->general + s->l.party, 4, (uint32_t) (count + 1));
    s->dirty = true;
    return NULL;
}

static bool in_set(const uint16_t* set, int n, int v) {
    for (int i = 0; i < n; i++) if (set[i] == v) return true;
    return false;
}

const char* pd_ds_palpark_blocker(const struct pd_box_mon* m) {
    if (pd_box_mon_empty(m)) return NULL;
    if (pd_box_mon_bad_egg(m)) return "A Bad Egg can't go to Pal Park";
    if (pd_box_mon_egg(m)) return "An egg can't go to Pal Park";
    for (int i = 0; i < 4; i++) if (in_set(pd_ds_palpark_hms, pd_ds_palpark_hms_count, pd_box_mon_move(m, i)))
        return "A Pokémon that knows an HM can't go to Pal Park";
    if (in_set(pd_ds_palpark_refused, pd_ds_palpark_refused_count, pd_box_mon_item(m)))
        return "A Pokémon holding mail or a key item can't go to Pal Park";
    int sp = pd_box_mon_species(m);
    if (sp <= 0 || sp >= PD_SAVE_SPECIES || !pd_species_national[sp]) return "This Pokémon can't go to Pal Park";
    return NULL;
}

static int gen3_gender(int species, uint32_t pid) {
    switch (pd_save_gender_of(species, pid)) {
        case PD_SAVE_FEMALE: return 1;
        case PD_SAVE_GENDERLESS: return 2;
        default: return 0;
    }
}

const char* pd_ds_palpark_record(const struct pd_box_mon* m, int gbaVersion, int language, uint8_t out[136]) {
    memset(out, 0, 136);
    int internal = pd_box_mon_species(m);
    int species = internal > 0 && internal < PD_SAVE_SPECIES ? pd_species_national[internal] : 0;
    if (species < 1) return "This Pokémon can't go to Pal Park";
    uint32_t pid = pd_box_mon_personality(m);
    uint8_t d[128] = {0};
    const uint8_t* h = m->header;
    const uint8_t* s = m->data;
    // Block A
    put16(d, 0, (unsigned) species);
    int item = pd_box_mon_item(m);
    int dsItem = item > 0 && item < pd_ds_palpark_items_count ? pd_ds_palpark_items[item] : 0;
    put16(d, 2, (unsigned) dsItem);
    put32(d, 4, pd_box_mon_ot_id(m));
    put32(d, 8, pd_box_mon_exp(m));
    d[0x0C] = 70;
    int abilityNum = pd_box_mon_ability_num(m);
    int ability = pd_save_ability(internal, abilityNum);
    if (pd_save_ability_count(internal) >= 2 && in_set(pd_ds_palpark_new_ability, pd_ds_palpark_new_ability_count, species)) ability = pd_save_ability(internal, 0);
    d[0x0D] = (uint8_t) ability;
    d[0x0E] = h[27];
    d[0x0F] = h[18];
    for (int i = 0; i < 6; i++) d[0x10 + i] = s[24 + i];
    for (int i = 0; i < 6; i++) d[0x16 + i] = s[30 + i];
    // Block B: the moves, PP Ups and full PP.
    int ppBonus = s[8];
    for (int i = 0; i < 4; i++) {
        int move = pd_box_mon_move(m, i);
        int ups = (ppBonus >> (i * 2)) & 3;
        put16(d, 32 + i * 2, (unsigned) move);
        d[32 + 0x0C + i] = (uint8_t) ups;
        int pp = move > 0 ? pd_move_max_pp(NULL, move) : 0;
        if (pp <= 0) pp = s[20 + i];
        d[32 + 8 + i] = (uint8_t) (pp <= 0 ? 0 : pp + pp * ups / 2);
    }
    uint32_t ivWord = u32(s + 40) & 0x3FFFFFFF;
    if (h[18] != language) ivWord |= 1u << 31;
    put32(d, 32 + 0x10, ivWord);
    uint32_t ribbons = u32(s + 44);
    uint32_t dsRibbons = 0;
    for (int cat = 0; cat < 5; cat++) {
        int rank = (ribbons >> (cat * 3)) & 7;
        if (rank <= 4) for (int i = 0; i < rank; i++) dsRibbons |= 1u << (cat * 4 + i);
    }
    for (int i = 0; i < 12; i++) if ((ribbons >> (15 + i)) & 1) dsRibbons |= 1u << (20 + i);
    put32(d, 32 + 0x14, dsRibbons);
    int gender = gen3_gender(internal, pid);
    int form = 0;
    if (species == 201) form = (int) (pid % 28);
    else if (species == 386) form = gbaVersion == 4 ? 1 : gbaVersion == 5 ? 2 : gbaVersion == 3 ? 3 : 0;
    d[32 + 0x18] = (uint8_t) ((pd_box_mon_fateful(m) ? 1 : 0) | (gender << 1) | (form << 3));
    put16(d, 32 + 0x1E, 55);
    // Block C
    char name[24], ot[24];
    pd_gen3_text(h + 8, 10, name, sizeof name);
    encode_name4(name, d + 64, 11);
    d[64 + 0x17] = (uint8_t) (((u16(s + 34) >> 7) & 0xF) ? ((u16(s + 34) >> 7) & 0xF) : 3);
    // Block D
    pd_gen3_text(h + 20, 7, ot, sizeof ot);
    encode_name4(ot, d + 96, 8);
    time_t now = time(NULL);
    struct tm tmv;
#ifdef _WIN32
    localtime_s(&tmv, &now);
#else
    localtime_r(&now, &tmv);
#endif
    d[96 + 0x13] = (uint8_t) (tmv.tm_year + 1900 - 2000);
    d[96 + 0x14] = (uint8_t) (tmv.tm_mon + 1);
    d[96 + 0x15] = (uint8_t) tmv.tm_mday;
    put16(d, 96 + 0x18, 55);
    d[96 + 0x1A] = s[0];
    int ball = (u16(s + 34) >> 11) & 0xF;
    d[96 + 0x1B] = (uint8_t) ball;
    d[96 + 0x1C] = (uint8_t) ((level_for(species, pd_box_mon_exp(m)) & 0x7F) | ((u16(s + 34) >> 15) << 7));
    d[96 + 0x1E] = (uint8_t) ball;
    encode_record(pid, 0, d, out);
    return NULL;
}

const char* pd_ds_transfer_blocker(const struct pd_ds_mon* m, bool johto) {
    if (m->empty) return NULL;
    if (m->badEgg) return "A Bad Egg can't be transferred";
    if (m->egg) return "An egg can't be transferred";
    if (m->species == 172 && m->form == 1) return "This Pichu can't be transferred";
    static const int sinnoh[] = {15, 19, 57, 70, 432, 249, 127, 431};
    static const int johtoHms[] = {15, 19, 57, 70, 250, 249, 127, 431};
    for (int i = 0; i < 4; i++) {
        int move = m->moves[i];
        for (size_t k = 0; k < sizeof sinnoh / sizeof sinnoh[0]; k++)
            if (move == (johto ? johtoHms[k] : sinnoh[k])) return "A Pokémon that knows an HM can't be transferred";
    }
    return NULL;
}

const char* pd_ds_transfer_record(const uint8_t in[136], uint8_t out[136]) {
    bool ok = false;
    uint8_t d[128];
    decode_record(in, d, &ok);
    if (!ok) return "an unreadable record";
    uint32_t pid = u32(in);
    put16(d, 0x0C, 70);
    put16(d, 2, 0);
    if (u16(d) == 493 || u16(d) == 487) d[32 + 0x18] &= 0x07;
    if (u16(d) == 292) d[32 + 0x18] = (uint8_t) ((d[32 + 0x18] & 0xF9) | (2 << 1));
    for (int i = 0; i < 4; i++) {
        int move = u16(d + 32 + i * 2);
        int pp = move > 0 ? pd_move_max_pp(NULL, move) : 0;
        if (pp > 0) {
            int ups = d[32 + 0x0C + i] & 3;
            d[32 + 8 + i] = (uint8_t) (pp + pp * ups / 2);
        }
    }
    d[32 + 0x19] = (uint8_t) (pid % 25);
    for (int i = 0x1A; i <= 0x1F; i++) d[32 + i] = 0;
    put16(d, 96 + 0x18, 30001);
    time_t now = time(NULL);
    struct tm tmv;
#ifdef _WIN32
    localtime_s(&tmv, &now);
#else
    localtime_r(&now, &tmv);
#endif
    d[96 + 0x13] = (uint8_t) (tmv.tm_year + 1900 - 2000);
    d[96 + 0x14] = (uint8_t) (tmv.tm_mon + 1);
    d[96 + 0x15] = (uint8_t) tmv.tm_mday;
    int level = level_for(u16(d), u32(d + 8));
    d[96 + 0x1C] = (uint8_t) ((d[96 + 0x1C] & 0x80) | (level & 0x7F));
    int ball = d[96 + 0x1B];
    if (d[96 + 0x1E] > ball) ball = d[96 + 0x1E];
    d[96 + 0x1B] = (uint8_t) ball;
    d[96 + 0x1E] = d[96 + 0x1F] = 0;
    char name[24];
    decode_name4(d + 64, 0, 11, name, sizeof name);
    encode_name5(name, d + 64, 11);
    decode_name4(d + 96, 0, 8, name, sizeof name);
    encode_name5(name, d + 96, 8);
    encode_record(pid, u16(in + 4) & ~7, d, out);
    return NULL;
}
