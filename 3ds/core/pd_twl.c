#include "pd_twl.h"

#include <stdio.h>
#include <string.h>

#define SECTION "SRLOADER"

struct kv {
    const char* key;
    const char* val;
};

struct buf {
    char* p;
    size_t cap, len;
    int over;
};

static void put(struct buf* b, const char* s, size_t n) {
    if (b->len + n + 1 > b->cap) {
        b->over = 1;
        return;
    }
    memcpy(b->p + b->len, s, n);
    b->len += n;
}

static void puts_(struct buf* b, const char* s) {
    put(b, s, strlen(s));
}

// The line [ls, le) as "KEY = value": where the key ends and the value starts, -1 when it isn't one.
static int split_line(const char* ls, const char* le, size_t* keyLen, size_t* valAt) {
    const char* p = ls;
    while (p < le && (*p == ' ' || *p == '\t')) p++;
    const char* k = p;
    while (p < le && *p != '=' && *p != ' ' && *p != '\t') p++;
    size_t kl = (size_t) (p - k);
    while (p < le && (*p == ' ' || *p == '\t')) p++;
    if (p >= le || *p != '=' || !kl) return -1;
    p++;
    while (p < le && (*p == ' ' || *p == '\t')) p++;
    *keyLen = kl;
    *valAt = (size_t) (p - ls);
    return (int) (k - ls);
}

static int match(const char* ls, int keyAt, size_t keyLen, const struct kv* kvs, int n) {
    for (int i = 0; i < n; i++)
        if (strlen(kvs[i].key) == keyLen && !strncmp(ls + keyAt, kvs[i].key, keyLen)) return i;
    return -1;
}

// What a line is: end of its text (before \r\n) and where the next starts.
static const char* line_end(const char* ls, const char** next) {
    const char* nl = strchr(ls, '\n');
    const char* end = nl ? nl : ls + strlen(ls);
    *next = nl ? nl + 1 : end;
    if (end > ls && end[-1] == '\r') end--;
    return end;
}

static int in_section(const char* ls, const char* le, int* isHeader) {
    const char* p = ls;
    while (p < le && (*p == ' ' || *p == '\t')) p++;
    *isHeader = p < le && *p == '[';
    if (!*isHeader) return 0;
    size_t n = strlen(SECTION);
    return (size_t) (le - p) >= n + 2 && !strncmp(p + 1, SECTION, n) && p[n + 1] == ']';
}

static int set_keys(const char* ini, const struct kv* kvs, int n, char* out, size_t cap, char* old, size_t oldCap) {
    int seen[8] = { 0 };
    int found = 0;
    size_t insertAt = 0;
    int crlf = strstr(ini, "\r\n") != NULL;
    const char* eol = crlf ? "\r\n" : "\n";
    if (old && oldCap) old[0] = 0;

    int inSec = 0;
    for (const char* ls = ini; *ls;) {
        const char* next;
        const char* le = line_end(ls, &next);
        int header;
        int is = in_section(ls, le, &header);
        if (header) {
            inSec = is;
            if (is) {
                found = 1;
                insertAt = (size_t) (next - ini);
            }
        } else if (inSec) {
            size_t kl, va;
            int ka = split_line(ls, le, &kl, &va);
            int hit = ka >= 0 ? match(ls, ka, kl, kvs, n) : -1;
            if (hit >= 0) {
                seen[hit] = 1;
                if (hit == 0 && old && oldCap) {
                    size_t vl = (size_t) (le - ls) - va;
                    while (vl && (ls[va + vl - 1] == ' ' || ls[va + vl - 1] == '\t')) vl--;
                    if (vl + 1 > oldCap) vl = oldCap - 1;
                    memcpy(old, ls + va, vl);
                    old[vl] = 0;
                }
            }
            for (const char* q = ls; q < le; q++)
                if (*q != ' ' && *q != '\t') {
                    insertAt = (size_t) (next - ini);
                    break;
                }
        }
        ls = next;
    }

    struct buf b = { out, cap, 0, 0 };
    size_t total = strlen(ini);
    int inserted = 0;
    inSec = 0;
    const char* ls = ini;
    for (;;) {
        if (found && !inserted && (size_t) (ls - ini) == insertAt) {
            inserted = 1;
            if (insertAt && ini[insertAt - 1] != '\n') puts_(&b, eol);
            for (int i = 0; i < n; i++) {
                if (seen[i]) continue;
                puts_(&b, kvs[i].key);
                puts_(&b, " = ");
                puts_(&b, kvs[i].val);
                puts_(&b, eol);
            }
        }
        if (!*ls) break;
        const char* next;
        const char* le = line_end(ls, &next);
        int header;
        int is = in_section(ls, le, &header);
        if (header) inSec = is;
        size_t kl, va;
        int ka = inSec && !header ? split_line(ls, le, &kl, &va) : -1;
        int hit = ka >= 0 ? match(ls, ka, kl, kvs, n) : -1;
        if (hit >= 0) {
            put(&b, ls, va);
            puts_(&b, kvs[hit].val);
            put(&b, le, (size_t) (next - le));
        } else {
            put(&b, ls, (size_t) (next - ls));
        }
        ls = next;
    }
    if (!found) {
        if (total && ini[total - 1] != '\n') puts_(&b, eol);
        puts_(&b, "[" SECTION "]");
        puts_(&b, eol);
        for (int i = 0; i < n; i++) {
            puts_(&b, kvs[i].key);
            puts_(&b, " = ");
            puts_(&b, kvs[i].val);
            puts_(&b, eol);
        }
    }
    if (b.over || b.len + 1 > b.cap) return -1;
    b.p[b.len] = 0;
    return (int) b.len;
}

int pd_twl_rom_path(const char* path, char* out, size_t cap) {
    if (strncmp(path, "sdmc:/", 6)) return 0;
    int n = snprintf(out, cap, "sd:/%s", path + 6);
    return n > 0 && (size_t) n < cap;
}

int pd_twl_launch_ini(const char* ini, const char* romPath, char* out, size_t cap, char* oldAuto, size_t oldCap) {
    struct kv kvs[] = { { "AUTORUNGAME", "1" }, { "ROM_PATH", romPath }, { "PREVIOUS_USED_DEVICE", "0" }, { "LAUNCH_TYPE", "1" } };
    return set_keys(ini, kvs, 4, out, cap, oldAuto, oldCap);
}

int pd_twl_restore_ini(const char* ini, const char* oldAuto, char* out, size_t cap) {
    struct kv kvs[] = { { "AUTORUNGAME", oldAuto && oldAuto[0] ? oldAuto : "0" } };
    return set_keys(ini, kvs, 1, out, cap, NULL, 0);
}
