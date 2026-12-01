#include "pd_save_ds.h"

#include <string.h>

struct layout {
    uint32_t generalSize, pcOff, pcSize, trainer, party;
    uint32_t boxes, boxStride, curBox, boxNames;
    int boxCount;
    bool sinnoh;
    bool kanto;
};

static const struct layout HGSS = { 0xF628, 0xF700, 0x12310, 0x64, 0x90, 0, 0x1000, 0x12000, 0x12008, 18, false, true };
static const struct layout PLATINUM = { 0xCF2C, 0xCF2C, 0x121E4, 0x68, 0x98, 4, 30 * 0x88, 0, 4 + 18 * 30 * 0x88, 18, true, false };
static const struct layout DIAMOND = { 0xC100, 0xC100, 0x121E0, 0x64, 0x90, 4, 30 * 0x88, 0, 4 + 18 * 30 * 0x88, 18, true, false };

#define HALF 0x40000
#define HGSS_FOOTER 16
#define PT_FOOTER 20
#define SIGNATURE 0x20060623u
#define MON_SIZE 0x88
#define PARTY_SIZE 0xEC
#define BOX_NAME_CHARS 20

// Western codes 0x100..0x1FF as UTF-8; "" = no character.
static const char* const CHARS[256] = {
    "○", "□", "△", "◇", "＠", "♫", "％", "☼",
    "☔", "☰", "❄", "☋", "♔", "♕", "☊", "⇗",
    "⇘", "☾", "¥", "♈", "♉", "♊", "♋", "♌",
    "♍", "♎", "♏", "←", "↑", "↓", "→", "‣",
    "＆", "0", "1", "2", "3", "4", "5", "6",
    "7", "8", "9", "A", "B", "C", "D", "E",
    "F", "G", "H", "I", "J", "K", "L", "M",
    "N", "O", "P", "Q", "R", "S", "T", "U",
    "V", "W", "X", "Y", "Z", "a", "b", "c",
    "d", "e", "f", "g", "h", "i", "j", "k",
    "l", "m", "n", "o", "p", "q", "r", "s",
    "t", "u", "v", "w", "x", "y", "z", "À",
    "Á", "Â", "Ã", "Ä", "Å", "Æ", "Ç", "È",
    "É", "Ê", "Ë", "Ì", "Í", "Î", "Ï", "Ð",
    "Ñ", "Ò", "Ó", "Ô", "Õ", "Ö", "×", "Ø",
    "Ù", "Ú", "Û", "Ü", "Ý", "Þ", "ß", "à",
    "á", "â", "ã", "ä", "å", "æ", "ç", "è",
    "é", "ê", "ë", "ì", "í", "î", "ï", "ð",
    "ñ", "ò", "ó", "ô", "õ", "ö", "÷", "ø",
    "ù", "ú", "û", "ü", "ý", "þ", "ÿ", "Œ",
    "œ", "Ş", "ş", "ª", "º", "¹", "²", "³",
    "$", "¡", "¿", "!", "?", ",", ".", "…",
    "·", "/", "‘", "’", "“", "”", "„", "《",
    "》", "(", ")", "♂", "♀", "+", "-", "*",
    "#", "=", "&", "~", ":", ";", "♠", "♣",
    "♥", "♦", "★", "◉", "●", "■", "▲", "◆",
    "@", "♪", "%", "☀", "☁", "☂", "☃", "☺",
    "♚", "♛", "☹", "↗", "↘", "☽", " ", "⁴",
    "₧", "₦", " ", "", "", "", "", "",
    "°", "_", "＿", "", "", "", "", "",
    "", "", "", "", "", "", "", "",
    "", "", "", "", "", "", "", "",
};

static const char ORDERS[24][5] = {
    "ABCD", "ABDC", "ACBD", "ACDB", "ADBC", "ADCB", "BACD", "BADC", "BCAD", "BCDA", "BDAC", "BDCA",
    "CABD", "CADB", "CBAD", "CBDA", "CDAB", "CDBA", "DABC", "DACB", "DBAC", "DBCA", "DCAB", "DCBA",
};

static uint16_t u16(const uint8_t* b, size_t o) { return (uint16_t) (b[o] | (b[o + 1] << 8)); }
static uint32_t u32(const uint8_t* b, size_t o) { return u16(b, o) | ((uint32_t) u16(b, o + 2) << 16); }

enum pd_ds_game pd_ds_game_from_code(const char* c) {
    if (!c[0] || !c[1] || !c[2] || !c[3]) return PD_DS_NONE;
    if (!memcmp(c, "IPK", 3)) return PD_DS_HEARTGOLD;
    if (!memcmp(c, "IPG", 3)) return PD_DS_SOULSILVER;
    if (!memcmp(c, "CPU", 3)) return PD_DS_PLATINUM;
    if (!memcmp(c, "ADA", 3)) return PD_DS_DIAMOND;
    if (!memcmp(c, "APA", 3)) return PD_DS_PEARL;
    return PD_DS_NONE;
}

uint16_t pd_ds_crc16(const uint8_t* p, size_t len) {
    uint32_t c = 0xFFFF;
    for (size_t i = 0; i < len; i++) {
        c ^= (uint32_t) p[i] << 8;
        for (int k = 0; k < 8; k++) c = (c & 0x8000) ? ((c << 1) ^ 0x1021) & 0xFFFF : (c << 1) & 0xFFFF;
    }
    return (uint16_t) c;
}

void pd_ds_crypt(const uint8_t* src, size_t len, uint32_t seed, uint8_t* dst) {
    uint32_t s = seed;
    for (size_t i = 0; i + 1 < len; i += 2) {
        s = s * 0x41C64E6Du + 0x6073u;
        uint16_t w = (uint16_t) (u16(src, i) ^ (s >> 16));
        dst[i] = (uint8_t) w;
        dst[i + 1] = (uint8_t) (w >> 8);
    }
}

const char* pd_ds_block_order(uint32_t personality) { return ORDERS[((personality >> 13) & 0x1F) % 24]; }

const char* pd_ds_char_utf8(unsigned code) { return code >= 0x100 && code <= 0x1FF ? CHARS[code - 0x100] : ""; }

// Up to max chars of u16 codes to UTF-8; stops at 0xFFFF or 0.
static void text(const uint8_t* b, size_t off, int max, char* out) {
    size_t n = 0;
    for (int i = 0; i < max; i++) {
        uint16_t c = u16(b, off + (size_t) i * 2);
        if (c == 0xFFFF || c == 0) break;
        if (c < 0x100 || c > 0x1FF) continue;
        const char* s = CHARS[c - 0x100];
        size_t l = strlen(s);
        if (n + l >= PD_DS_NAME_BYTES) break;
        memcpy(out + n, s, l);
        n += l;
    }
    out[n] = 0;
}

void pd_ds_decode_mon(const uint8_t* rec, struct pd_ds_mon* m) {
    memset(m, 0, sizeof *m);
    size_t i = 0;
    while (i < MON_SIZE && !rec[i]) i++;
    if (i == MON_SIZE) {
        m->empty = true;
        m->checksumOk = true;
        return;
    }
    uint32_t pid = u32(rec, 0);
    uint16_t sum = u16(rec, 6);
    uint8_t stored[128], logical[128];
    pd_ds_crypt(rec + 8, 128, sum, stored);
    const char* order = pd_ds_block_order(pid);
    for (int slot = 0; slot < 4; slot++) memcpy(logical + (order[slot] - 'A') * 32, stored + slot * 32, 32);
    uint32_t t = 0;
    for (int k = 0; k < 64; k++) t = (t + u16(logical, (size_t) k * 2)) & 0xFFFF;
    m->checksumOk = t == sum;
    if (m->checksumOk && !u16(logical, 0)) {
        memset(m, 0, sizeof *m);
        m->empty = m->checksumOk = true;
        return;
    }
    m->personality = pid;
    m->species = u16(logical, 0);
    m->heldItem = u16(logical, 2);
    m->otId = u16(logical, 4);
    m->otSecret = u16(logical, 6);
    m->exp = u32(logical, 8);
    for (int k = 0; k < 4; k++) {
        m->moves[k] = u16(logical, 32 + (size_t) k * 2);
        m->pp[k] = logical[32 + 8 + k];
    }
    uint32_t iv = u32(logical, 32 + 0x10);
    m->egg = (iv >> 30) & 1;
    m->shiny = ((m->otId ^ m->otSecret ^ (pid >> 16) ^ (pid & 0xFFFF)) < 8);
    text(logical, 64, 11, m->nickname);
}

static bool party_mon(const uint8_t* g, size_t off, struct pd_ds_mon* m) {
    pd_ds_decode_mon(g + off, m);
    if (m->empty) return false;
    uint8_t ext[PARTY_SIZE - MON_SIZE];
    pd_ds_crypt(g + off + MON_SIZE, sizeof ext, m->personality, ext);
    m->level = ext[4];
    m->hp = u16(ext, 6);
    m->maxHp = u16(ext, 8);
    return true;
}

// SaveCounterCompare: 1 if a is newer, -1 if older; 0 is newer than 0xFFFFFFFF.
static int compare(uint32_t a, uint32_t b) {
    if (a == 0xFFFFFFFFu && b == 0) return -1;
    if (a == 0 && b == 0xFFFFFFFFu) return 1;
    return a > b ? 1 : a < b ? -1 : 0;
}

struct check {
    bool valid;
    uint32_t global, count;
};

static struct check hgss_check(const uint8_t* f, size_t off, uint32_t size, int slot) {
    struct check c = { false, 0, 0 };
    size_t o = off + size - HGSS_FOOTER;
    uint32_t magic = u32(f, o + 8);
    c.count = c.global = u32(f, o);
    c.valid = u32(f, o + 4) == size && (magic == 0x20060623u || magic == 0x20070903u) && u16(f, o + 12) == slot &&
              pd_ds_crc16(f + off, size - HGSS_FOOTER) == u16(f, o + 14);
    return c;
}

static struct check pt_check(const uint8_t* f, size_t off, uint32_t size, int id) {
    struct check c = { false, 0, 0 };
    size_t o = off + size - PT_FOOTER;
    c.global = u32(f, o);
    c.count = u32(f, o + 4);
    c.valid = u32(f, o + 8) == size && u32(f, o + 12) == SIGNATURE && f[o + 16] == id &&
              pd_ds_crc16(f + off, size - PT_FOOTER) == u16(f, o + 18);
    return c;
}

static int pick(struct check a, struct check b) {
    if (a.valid && b.valid) {
        int gd = compare(a.global, b.global);
        if (gd) return gd > 0 ? 0 : 1;
        return compare(a.count, b.count) < 0 ? 1 : 0;
    }
    return a.valid ? 0 : b.valid ? 1 : -1;
}

static bool pick_blocks(const uint8_t* f, const struct layout* l, int* gh, int* ph, uint32_t* counter) {
    if (!l->sinnoh) {
        int best = -1;
        for (int h = 0; h < 2; h++) {
            struct check g = hgss_check(f, (size_t) h * HALF, l->generalSize, 0);
            struct check p = hgss_check(f, (size_t) h * HALF + l->pcOff, l->pcSize, 1);
            if (!g.valid || !p.valid || g.count != p.count) continue;
            if (best < 0 || compare(g.count, *counter) > 0) {
                best = h;
                *counter = g.count;
            }
        }
        *gh = *ph = best;
        return best >= 0;
    }
    struct check g[2], p[2];
    for (int h = 0; h < 2; h++) {
        g[h] = pt_check(f, (size_t) h * HALF, l->generalSize, 0);
        p[h] = pt_check(f, (size_t) h * HALF + l->pcOff, l->pcSize, 1);
    }
    *gh = pick(g[0], g[1]);
    *ph = pick(p[0], p[1]);
    if (*gh < 0 || *ph < 0 || g[*gh].global != p[*ph].global) return false;
    *counter = g[*gh].global;
    return true;
}

bool pd_ds_save_read(const uint8_t* file, size_t len, enum pd_ds_game game, struct pd_ds_save* out) {
    memset(out, 0, sizeof *out);
    const struct layout* l = game == PD_DS_HEARTGOLD || game == PD_DS_SOULSILVER ? &HGSS
                             : game == PD_DS_PLATINUM                            ? &PLATINUM
                             : game == PD_DS_DIAMOND || game == PD_DS_PEARL      ? &DIAMOND
                                                                                 : NULL;
    if (!l || !file || len < PD_DS_SAVE_SIZE) return false;
    int gh, ph;
    uint32_t counter = 0;
    if (!pick_blocks(file, l, &gh, &ph, &counter)) return false;
    const uint8_t* g = file + (size_t) gh * HALF;
    const uint8_t* pc = file + (size_t) ph * HALF + l->pcOff;
    out->game = game;
    out->half = gh;
    out->pcHalf = ph;
    out->counter = counter;
    out->generalOk = out->pcOk = true;
    text(g, l->trainer, 8, out->trainer);
    out->trainerId = u16(g, l->trainer + 0x10);
    out->secretId = u16(g, l->trainer + 0x12);
    out->money = u32(g, l->trainer + 0x14);
    out->gender = g[l->trainer + 0x18] & 1;
    out->badgeBits[0] = g[l->trainer + 0x1A];
    out->badgeBits[1] = l->kanto ? g[l->trainer + 0x1F] : 0;
    for (int i = 0; i < 2; i++)
        for (int b = 0; b < 8; b++) out->badgeCount += (out->badgeBits[i] >> b) & 1;
    out->playHours = u16(g, l->trainer + 0x22);
    out->playMinutes = g[l->trainer + 0x24];
    out->playSeconds = g[l->trainer + 0x25];
    uint32_t count = u32(g, l->party + 4);
    if (count > 6) return false;
    out->partyCount = (int) count;
    for (int i = 0; i < out->partyCount; i++) party_mon(g, l->party + 8 + (size_t) i * PARTY_SIZE, &out->party[i]);
    out->boxCount = l->boxCount;
    uint32_t cur = u32(pc, l->curBox);
    out->currentBox = cur < (uint32_t) l->boxCount ? (int) cur : 0;
    for (int b = 0; b < l->boxCount; b++) {
        text(pc, l->boxNames + (size_t) b * BOX_NAME_CHARS * 2, BOX_NAME_CHARS, out->boxes[b].name);
        for (int s = 0; s < PD_DS_BOX_SLOTS; s++)
            pd_ds_decode_mon(pc + l->boxes + (size_t) b * l->boxStride + (size_t) s * MON_SIZE, &out->boxes[b].mons[s]);
    }
    return true;
}
