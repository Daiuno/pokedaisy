// SPRITE PACK: reads the app's pack format (a zip: pokedaisy-sprites.txt plus rom-art/look's .bin files) with puff, so
// the desktop can keep the makeover's graphics without zlib or a zip library. The pack's manifest is the authority: a
// file whose path isn't one of the makeover's, or whose size / CRC32 don't match its line, is refused.
#include "sprite_pack.h"

#include <ctype.h>
#include <errno.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>

#include "puff.h"
#include "pd_fs.h"

#define SP_MAX_FILES 4000
#define SP_MAX_FILE 65536
#define SP_MAX_TOTAL (48u * 1024u * 1024u)
#define SP_NAME 128

struct zip_entry {
  char name[SP_NAME];
  uint16_t method, flags;
  uint32_t crc, comp, uncomp, local;
};

struct manifest_file {
  char path[SP_NAME];
  unsigned long long size;
  uint32_t crc;
};

static uint32_t crc_table[256];
static bool crc_ready;
static void crc_init(void) {
  if (crc_ready) return;
  for (uint32_t i = 0; i < 256; i++) {
    uint32_t c = i;
    for (int k = 0; k < 8; k++) c = c & 1 ? 0xEDB88320u ^ (c >> 1) : c >> 1;
    crc_table[i] = c;
  }
  crc_ready = true;
}
static uint32_t crc32_bytes(const uint8_t* p, size_t n) {
  crc_init();
  uint32_t c = 0xFFFFFFFFu;
  while (n--) c = crc_table[(c ^ *p++) & 0xFF] ^ (c >> 8);
  return c ^ 0xFFFFFFFFu;
}
static unsigned le16(const uint8_t* p) { return (unsigned) p[0] | (unsigned) p[1] << 8; }
static uint32_t le32(const uint8_t* p) { return (uint32_t) le16(p) | (uint32_t) le16(p + 2) << 16; }

static bool known_path(const char* path) {
  if (!path[0] || path[0] == '/' || path[0] == '\\' || strstr(path, "..") || strchr(path, '\\')) return false;
  char copy[SP_NAME];
  snprintf(copy, sizeof copy, "%s", path);
  char* part[4] = {0};
  int n = 0;
  for (char* p = strtok(copy, "/"); p && n < 4; p = strtok(NULL, "/")) part[n++] = p;
  if (n < 2) return false;
  const char* file = part[n - 1];
  size_t flen = strlen(file);
  if (flen < 5 || strcmp(file + flen - 4, ".bin")) return false;
  for (int i = 0; i < n; i++) if (!*part[i] || !strcmp(part[i], ".")) return false;
  if (n == 3 && !strcmp(part[0], "text")) {
    static const char* const styles[] = {"firered", "emerald", "ruby", "heart_and_soul"};
    static const char* const parts[] = {"box", "box_pal", "font", "font_widths"};
    bool style = false, piece = false;
    for (unsigned i = 0; i < sizeof styles / sizeof *styles; i++) style |= !strcmp(part[1], styles[i]);
    char name[64];
    snprintf(name, sizeof name, "%s", file);
    name[flen - 4] = 0;
    for (unsigned i = 0; i < sizeof parts / sizeof *parts; i++) piece |= !strcmp(name, parts[i]);
    return style && piece;
  }
  if (n == 3 && !strcmp(part[0], "mon")) {
    static const char* const tags[] = {"HNS", "ROWE", "RY", "SGL"};
    bool tag = false;
    for (unsigned i = 0; i < sizeof tags / sizeof *tags; i++) tag |= !strcmp(part[1], tags[i]);
    char name[64];
    snprintf(name, sizeof name, "%s", file);
    name[flen - 4] = 0;
    char* end = NULL;
    long number = strtol(name, &end, 10);
    return tag && end && !*end && number >= 1 && number <= 386;
  }
  if (n == 2) {
    static const char* const chars[] = {"red", "leaf", "brendan", "may", "rs_brendan", "rs_may", "gold", "kris"};
    static const char* const parts[] = {
        "fr_normal", "fr_surf_run", "fr_bike", "fr_item", "fr_fish", "fr_vs_seeker_bike", "em_walking", "em_running",
        "em_mach_bike", "em_acro_bike", "em_surfing", "em_field_move", "em_fishing", "em_underwater", "em_watering",
        "em_decorating", "rs_normal", "ow_pal", "ow_reflection_pal", "underwater_pal", "back", "back_pal", "front",
        "front_pal", "map_head", "map_head_pal"};
    bool character = false, piece = false;
    for (unsigned i = 0; i < sizeof chars / sizeof *chars; i++) character |= !strcmp(part[0], chars[i]);
    char name[64];
    snprintf(name, sizeof name, "%s", file);
    name[flen - 4] = 0;
    for (unsigned i = 0; i < sizeof parts / sizeof *parts; i++) piece |= !strcmp(name, parts[i]);
    return character && piece;
  }
  return false;
}

static uint8_t* read_file(const char* path, size_t* out) {
  FILE* f = fopen(path, "rb");
  if (!f) return NULL;
  if (fseek(f, 0, SEEK_END) || ftell(f) <= 0) { fclose(f); return NULL; }
  long n = ftell(f);
  if (n > 64 * 1024 * 1024) { fclose(f); return NULL; }
  rewind(f);
  uint8_t* b = malloc((size_t) n);
  if (!b || fread(b, 1, (size_t) n, f) != (size_t) n) { free(b); fclose(f); return NULL; }
  fclose(f);
  *out = (size_t) n;
  return b;
}

static bool unzip(const uint8_t* zip, size_t len, const struct zip_entry* e, uint8_t* out, size_t* outLen) {
  if (e->local + 30 > len || memcmp(zip + e->local, "PK\x03\x04", 4)) return false;
  size_t start = (size_t) e->local + 30 + le16(zip + e->local + 26) + le16(zip + e->local + 28);
  if (start + e->comp > len) return false;
  if (e->method == 0) {
    if (e->comp != e->uncomp || e->uncomp > *outLen) return false;
    memcpy(out, zip + start, e->uncomp);
    *outLen = e->uncomp;
    return true;
  }
  if (e->method != 8) return false;
  unsigned long dest = (unsigned long) *outLen, src = e->comp;
  if (puff(out, &dest, zip + start, &src)) return false;
  *outLen = dest;
  return true;
}

static bool make_parents(const char* path) {
  char copy[1024];
  const size_t len = strlen(path);
  if (len >= sizeof copy) return false; // longer than any settings folder we write into
  memcpy(copy, path, len + 1);
  for (char* p = copy + 1; *p; p++) {
    if (*p != '/' && *p != '\\') continue;
    char save = *p;
    *p = 0;
    if (!*copy || (strlen(copy) == 2 && copy[1] == ':')) { *p = save; continue; }
    if (pd_mkdir(copy) && errno != EEXIST) return false;
    *p = save;
  }
  return true;
}

static bool write_file(const char* path, const uint8_t* data, size_t len) {
  if (!make_parents(path)) return false;
  char temp[1200];
  const size_t pathLen = strlen(path);
  if (pathLen + 4 >= sizeof temp) return false;
  memcpy(temp, path, pathLen);
  memcpy(temp + pathLen, ".new", 5);
  FILE* f = fopen(temp, "wb");
  bool ok = f && fwrite(data, 1, len, f) == len;
  if (f && fclose(f)) ok = false;
  if (!ok) { remove(temp); return false; }
  remove(path);
  if (rename(temp, path)) { remove(temp); return false; }
  return true;
}

bool sprite_pack_install(const char* zipPath, const char* destRoot, struct sprite_pack_result* out) {
  memset(out, 0, sizeof *out);
  size_t len = 0;
  uint8_t* zip = read_file(zipPath, &len);
  if (!zip) { snprintf(out->why, sizeof out->why, "This file couldn't be read"); return false; }
  if (len < 22) { snprintf(out->why, sizeof out->why, "This file isn't a sprite pack"); free(zip); return false; }
  // End of central directory: the last signature in the file's tail.
  size_t eocd = 0;
  for (size_t i = len - 22; ; i--) {
    if (le32(zip + i) == 0x06054b50u) { eocd = i; break; }
    if (i == 0) break;
  }
  if (!eocd) { snprintf(out->why, sizeof out->why, "This file isn't a sprite pack"); free(zip); return false; }
  unsigned count = le16(zip + eocd + 10), cdSize = le32(zip + eocd + 12), cdOff = le32(zip + eocd + 16);
  if (!count || count > SP_MAX_FILES || (size_t) cdOff + cdSize > len) {
    snprintf(out->why, sizeof out->why, "This file isn't a sprite pack");
    free(zip);
    return false;
  }
  struct zip_entry* entries = calloc(count, sizeof *entries);
  if (!entries) { free(zip); return false; }
  size_t at = cdOff;
  unsigned got = 0;
  for (; got < count; got++) {
    if (at + 46 > len || memcmp(zip + at, "PK\x01\x02", 4)) break;
    unsigned nameLen = le16(zip + at + 28), extra = le16(zip + at + 30), comment = le16(zip + at + 32);
    if (at + 46 + nameLen > len || nameLen >= SP_NAME) break;
    struct zip_entry* e = &entries[got];
    snprintf(e->name, sizeof e->name, "%.*s", (int) nameLen, zip + at + 46);
    e->flags = (uint16_t) le16(zip + at + 8);
    e->method = (uint16_t) le16(zip + at + 10);
    e->crc = le32(zip + at + 16);
    e->comp = le32(zip + at + 20);
    e->uncomp = le32(zip + at + 24);
    e->local = le32(zip + at + 42);
    at += 46 + nameLen + extra + comment;
  }
  const struct zip_entry* manifest = NULL;
  for (unsigned i = 0; i < got; i++)
    if (!strcmp(entries[i].name, "pokedaisy-sprites.txt")) manifest = &entries[i];
  if (!manifest) { snprintf(out->why, sizeof out->why, "This file isn't a sprite pack"); free(entries); free(zip); return false; }
  uint8_t* text = malloc(SP_MAX_FILE + 1);
  size_t textLen = SP_MAX_FILE;
  if (!text || !unzip(zip, len, manifest, text, &textLen) || textLen > SP_MAX_FILE) {
    snprintf(out->why, sizeof out->why, "This file isn't a sprite pack");
    free(text); free(entries); free(zip);
    return false;
  }
  text[textLen] = 0;
  char* line = (char*) text;
  char* first = strchr(line, '\n');
  if (first) *first++ = 0;
  unsigned format = 0;
  if (sscanf(line, "pokedaisy-sprite-pack %u", &format) != 1 || format > 1) {
    snprintf(out->why, sizeof out->why, format > 1 ? "This sprite pack needs a newer PokeDaisy" : "This file isn't a sprite pack");
    free(text); free(entries); free(zip);
    return false;
  }
  struct manifest_file* files = calloc(count, sizeof *files);
  unsigned fileCount = 0;
  line = first;
  while (line && *line && fileCount < count) {
    char* next = strchr(line, '\n');
    if (next) *next = 0;
    if (!strncmp(line, "made ", 5)) snprintf(out->made, sizeof out->made, "%s", line + 5);
    else if (line[0] != '#') {
      char path[SP_NAME];
      unsigned long long size = 0;
      unsigned crc = 0;
      if (sscanf(line, "%127s %llu %x", path, &size, &crc) == 3) {
        snprintf(files[fileCount].path, sizeof files[fileCount].path, "%s", path);
        files[fileCount].size = size;
        files[fileCount].crc = crc;
        fileCount++;
      }
    }
    line = next ? next + 1 : NULL;
  }
  unsigned long long total = 0;
  for (unsigned i = 0; i < got; i++) {
    struct zip_entry* e = &entries[i];
    if (!strcmp(e->name, "pokedaisy-sprites.txt")) continue;
    if (!known_path(e->name) || (e->flags & 1)) { out->refused++; continue; }
    const struct manifest_file* m = NULL;
    for (unsigned j = 0; j < fileCount; j++) if (!strcmp(files[j].path, e->name)) { m = &files[j]; break; }
    if (!m || m->size != e->uncomp || m->crc != e->crc || e->uncomp > SP_MAX_FILE) { out->refused++; continue; }
    total += e->uncomp;
    if (total > SP_MAX_TOTAL) { snprintf(out->why, sizeof out->why, "This file is too big to be a sprite pack"); out->ok = false; free(files); free(text); free(entries); free(zip); return false; }
    uint8_t* data = malloc(e->uncomp ? e->uncomp : 1);
    size_t gotLen = e->uncomp;
    if (!data || !unzip(zip, len, e, data, &gotLen) || gotLen != e->uncomp || crc32_bytes(data, gotLen) != m->crc) {
      free(data);
      out->refused++;
      continue;
    }
    char path[1200];
    snprintf(path, sizeof path, "%s/%s", destRoot, e->name);
    struct stat st;
    if (!stat(path, &st) && st.st_size == (long) gotLen) out->kept++;
    else if (write_file(path, data, gotLen)) out->added++;
    else out->refused++;
    free(data);
  }
  out->ok = true;
  free(files);
  free(text);
  free(entries);
  free(zip);
  return true;
}