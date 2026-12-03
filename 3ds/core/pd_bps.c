#include "pd_bps.h"

#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <limits.h>

#define BPS_MAX_FILE (64u * 1024u * 1024u)

static uint32_t crc32(const uint8_t* p, size_t n) {
    uint32_t c = 0xFFFFFFFFu;
    for (size_t i = 0; i < n; i++) {
        c ^= p[i];
        for (int k = 0; k < 8; k++) c = (c >> 1) ^ (0xEDB88320u & (0u - (c & 1u)));
    }
    return ~c;
}

static uint32_t le32(const uint8_t* p) {
    return (uint32_t) p[0] | (uint32_t) p[1] << 8 | (uint32_t) p[2] << 16 | (uint32_t) p[3] << 24;
}

static bool number(const uint8_t* p, size_t n, size_t* at, uint64_t* out) {
    uint64_t data = 0, shift = 1;
    while (*at < n) {
        uint8_t x = p[(*at)++];
        data += (uint64_t) (x & 0x7F) * shift;
        if (x & 0x80) {
            *out = data;
            return true;
        }
        shift <<= 7;
        data += shift;
        if (shift > (1ull << 56)) break;
    }
    return false;
}

static bool offset(const uint8_t* p, size_t n, size_t* at, int64_t* out) {
    uint64_t data = 0, shift = 1;
    while (*at < n) {
        uint8_t x = p[(*at)++];
        data += (uint64_t) (x & 0x7F) * shift;
        if (x & 0x80) {
            *out = (data & 1) ? -(int64_t) (data >> 1) : (int64_t) (data >> 1);
            return true;
        }
        shift <<= 7;
        data += shift;
        if (shift > (1ull << 56)) break;
    }
    return false;
}

static uint8_t* read_file(const char* path, size_t* len, char* err, size_t errLen) {
    FILE* f = fopen(path, "rb");
    if (!f) {
        snprintf(err, errLen, "Couldn't open %s", path);
        return NULL;
    }
    if (fseek(f, 0, SEEK_END) || (*len = (size_t) ftell(f)) > BPS_MAX_FILE || fseek(f, 0, SEEK_SET)) {
        fclose(f);
        snprintf(err, errLen, "%s is too big", path);
        return NULL;
    }
    uint8_t* p = malloc(*len ? *len : 1);
    if (!p || (*len && fread(p, 1, *len, f) != *len)) {
        free(p);
        fclose(f);
        snprintf(err, errLen, "Couldn't read %s", path);
        return NULL;
    }
    fclose(f);
    return p;
}

static bool write_file(const char* path, const uint8_t* p, size_t n, char* err, size_t errLen) {
    FILE* f = fopen(path, "wb");
    bool ok = f && fwrite(p, 1, n, f) == n;
    if (f && fclose(f)) ok = false;
    if (!ok) snprintf(err, errLen, "Couldn't write %s", path);
    return ok;
}

// The name of the ROM's extension, dot included, or none.
static const char* extension_of(const char* path) {
    const char* slash = strrchr(path, '/'), *back = strrchr(path, '\\');
    if (back && (!slash || back > slash)) slash = back;
    const char* dot = strrchr(slash ? slash + 1 : path, '.');
    return dot && dot != (slash ? slash + 1 : path) ? dot : NULL;
}

// "<patch without its extension><the ROM's extension>", so the patched copy is named after the patch and the library sees
// it as a ROM of the same console. [outDir] NULL or empty: the old name beside the ROM.
static void patched_name(const char* romPath, const char* patchPath, const char* outDir, char* out, size_t outLen) {
    const char* ext = extension_of(romPath);
    if (!outDir || !*outDir) {
        if (!ext) {
            snprintf(out, outLen, "%s.patched", romPath);
            return;
        }
        snprintf(out, outLen, "%.*s.patched%s", (int) (ext - romPath), romPath, ext);
        return;
    }
    const char* slash = strrchr(patchPath, '/'), *back = strrchr(patchPath, '\\');
    if (back && (!slash || back > slash)) slash = back;
    const char* name = slash ? slash + 1 : patchPath;
    const char* pdot = strrchr(name, '.');
    size_t stem = pdot && pdot != name ? (size_t) (pdot - name) : strlen(name);
    size_t n = strlen(outDir);
    snprintf(out, outLen, "%s%s%.*s%s", outDir, n && outDir[n - 1] == '/' ? "" : "/", (int) stem, name, ext ? ext : "");
}

// Finds a name that isn't taken yet: the name itself, else " (2)", " (3)" ... before the extension.
static void free_name(const char* wanted, char* out, size_t outLen) {
    FILE* f = fopen(wanted, "rb");
    if (!f) {
        snprintf(out, outLen, "%s", wanted);
        return;
    }
    fclose(f);
    const char* dot = extension_of(wanted);
    size_t stem = dot ? (size_t) (dot - wanted) : strlen(wanted);
    for (int n = 2; n < 100; n++) {
        snprintf(out, outLen, "%.*s (%d)%s", (int) stem, wanted, n, dot ? dot : "");
        f = fopen(out, "rb");
        if (!f) return;
        fclose(f);
    }
    snprintf(out, outLen, "%s", wanted);
}

bool pd_bps_apply_to(const char* romPath, const char* patchPath, const char* outDir, char* outPath, size_t outLen,
                     char* err, size_t errLen) {
    if (errLen) err[0] = 0;
    if (outLen) outPath[0] = 0;
    size_t romLen = 0, patchLen = 0;
    uint8_t* rom = read_file(romPath, &romLen, err, errLen);
    if (!rom) return false;
    uint8_t* patch = read_file(patchPath, &patchLen, err, errLen);
    if (!patch) {
        free(rom);
        return false;
    }
    bool ok = false;
    uint8_t* target = NULL;
    if (patchLen < 19 || memcmp(patch, "BPS1", 4)) {
        snprintf(err, errLen, "%s isn't a BPS patch", patchPath);
        goto done;
    }
    size_t at = 4;
    uint64_t sourceSize = 0, targetSize = 0, metadataSize = 0;
    if (!number(patch, patchLen - 12, &at, &sourceSize) || !number(patch, patchLen - 12, &at, &targetSize) ||
        !number(patch, patchLen - 12, &at, &metadataSize) || metadataSize > patchLen - 12 - at ||
        sourceSize != romLen || targetSize > BPS_MAX_FILE) {
        snprintf(err, errLen, "The patch doesn't fit this ROM");
        goto done;
    }
    at += (size_t) metadataSize;
    const uint32_t wantSource = le32(patch + patchLen - 12);
    const uint32_t wantTarget = le32(patch + patchLen - 8);
    const uint32_t wantPatch = le32(patch + patchLen - 4);
    if (crc32(rom, romLen) != wantSource) {
        snprintf(err, errLen, "This patch is for another ROM");
        goto done;
    }
    if (crc32(patch, patchLen - 12) != wantPatch) {
        snprintf(err, errLen, "The patch is damaged");
        goto done;
    }
    target = calloc((size_t) targetSize ? (size_t) targetSize : 1, 1);
    if (!target) {
        snprintf(err, errLen, "Not enough memory for the patched ROM");
        goto done;
    }
    size_t out = 0, sourceAt = 0;
    while (at + 2 <= patchLen - 12) {
        uint16_t tag = (uint16_t) (patch[at] | patch[at + 1] << 8);
        at += 2;
        size_t len = tag >> 3;
        int type = tag & 7;
        if (len > (size_t) targetSize - out) {
            snprintf(err, errLen, "The patch is damaged");
            goto done;
        }
        if (type == 0) { // SourceRead
            if (len > romLen - sourceAt) goto damaged;
            memcpy(target + out, rom + sourceAt, len);
            out += len;
            sourceAt += len;
        } else if (type == 1) { // TargetRead
            if (len > (size_t) (patchLen - 12 - at)) goto damaged;
            memcpy(target + out, patch + at, len);
            at += len;
            out += len;
        } else if (type == 2) { // SourceCopy
            int64_t off;
            if (!offset(patch, patchLen - 12, &at, &off)) goto damaged;
            int64_t from = (int64_t) sourceAt + off;
            if (from < 0 || (uint64_t) from + len > romLen) goto damaged;
            memcpy(target + out, rom + from, len);
            sourceAt = (size_t) from + len;
            out += len;
        } else if (type == 3) { // TargetCopy
            int64_t off;
            if (!offset(patch, patchLen - 12, &at, &off)) goto damaged;
            int64_t from = (int64_t) out + off;
            if (from < 0 || (uint64_t) from >= out) goto damaged;
            for (size_t i = 0; i < len; i++) target[out + i] = target[from + (int64_t) i];
            out += len;
        } else {
            goto damaged;
        }
        continue;
    damaged:
        snprintf(err, errLen, "The patch is damaged");
        goto done;
    }
    if (out != targetSize || crc32(target, (size_t) targetSize) != wantTarget) {
        snprintf(err, errLen, "The patched ROM didn't check out");
        goto done;
    }
    char wanted[PATH_MAX + 16];
    patched_name(romPath, patchPath, outDir, wanted, sizeof wanted);
    free_name(wanted, outPath, outLen);
    if (!write_file(outPath, target, (size_t) targetSize, err, errLen)) {
        outPath[0] = 0;
        goto done;
    }
    ok = true;
done:
    free(target);
    free(patch);
    free(rom);
    return ok;
}

bool pd_bps_apply(const char* romPath, const char* patchPath, char* outPath, size_t outLen, char* err, size_t errLen) {
    return pd_bps_apply_to(romPath, patchPath, NULL, outPath, outLen, err, errLen);
}