#include "twl.h"

#include <3ds.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "../core/pd_twl.h"
#include "host.h"

#define TWL_TID 0x0004800453524C41ULL
#define SETTINGS_INI "sdmc:/_nds/TWiLightMenu/settings.ini"
#define RESTORE_FILE "sdmc:/pokedaisy/twl_autorun_restore.txt"
#define INI_MAX (64 * 1024)

static char* read_all(const char* path, size_t* len) {
    FILE* f = fopen(path, "rb");
    if (!f) return NULL;
    char* buf = malloc(INI_MAX);
    if (!buf) {
        fclose(f);
        return NULL;
    }
    size_t n = fread(buf, 1, INI_MAX - 1, f);
    int tooBig = !feof(f);
    fclose(f);
    if (tooBig) {
        free(buf);
        return NULL;
    }
    buf[n] = 0;
    if (len) *len = n;
    return buf;
}

static bool write_all(const char* path, const char* text, size_t len) {
    FILE* f = fopen(path, "wb");
    if (!f) return false;
    bool ok = fwrite(text, 1, len, f) == len;
    return fclose(f) == 0 && ok;
}

void twl_restore(void) {
    char* saved = read_all(RESTORE_FILE, NULL);
    if (!saved) return;
    char old[16];
    snprintf(old, sizeof old, "%s", saved);
    free(saved);
    for (char* p = old; *p; p++)
        if (*p == '\n' || *p == '\r') *p = 0;
    char* ini = read_all(SETTINGS_INI, NULL);
    char* out = malloc(INI_MAX + 256);
    if (ini && out) {
        int n = pd_twl_restore_ini(ini, old, out, INI_MAX + 256);
        if (n >= 0 && write_all(SETTINGS_INI, out, (size_t) n)) remove(RESTORE_FILE);
        else host_log("twl: couldn't put AUTORUNGAME back");
    } else if (!ini) {
        remove(RESTORE_FILE);
    }
    free(ini);
    free(out);
}

// The title's media type: NAND or SD, -1 = not installed.
static int title_media(void) {
    static const u8 MEDIA[] = { MEDIATYPE_NAND, MEDIATYPE_SD };
    u64 tid = TWL_TID;
    for (int i = 0; i < 2; i++) {
        AM_TitleEntry entry;
        if (R_SUCCEEDED(AM_GetTitleInfo(MEDIA[i], 1, &tid, &entry))) return MEDIA[i];
    }
    return -1;
}

bool twl_launch(const char* path, char* why, size_t whyLen) {
    char* ini = read_all(SETTINGS_INI, NULL);
    if (!ini) {
        snprintf(why, whyLen, "DS games need TWiLight Menu++ installed.");
        return false;
    }
    char rom[600], old[16];
    char* out = malloc(INI_MAX + 1024);
    if (!pd_twl_rom_path(path, rom, sizeof rom) || !out) {
        free(ini);
        free(out);
        snprintf(why, whyLen, "Can't start this game.");
        return false;
    }
    if (R_FAILED(amInit())) {
        free(ini);
        free(out);
        snprintf(why, whyLen, "Can't look for TWiLight Menu++.");
        return false;
    }
    int media = title_media();
    if (media < 0) {
        amExit();
        free(ini);
        free(out);
        snprintf(why, whyLen, "DS games need TWiLight Menu++ installed.");
        return false;
    }
    int n = pd_twl_launch_ini(ini, rom, out, INI_MAX + 1024, old, sizeof old);
    bool ok = n >= 0;
    // The first change remembers AUTORUNGAME as it was; a file left by an earlier launch already has the player's value.
    FILE* test = fopen(RESTORE_FILE, "rb");
    if (test) fclose(test);
    else ok = ok && write_all(RESTORE_FILE, old[0] ? old : "0", strlen(old[0] ? old : "0"));
    ok = ok && write_all(SETTINGS_INI, out, (size_t) n);
    if (!ok) {
        amExit();
        free(ini);
        free(out);
        snprintf(why, whyLen, "Couldn't change TWiLight Menu++'s settings.");
        return false;
    }
    Result r = APT_PrepareToDoApplicationJump(0, TWL_TID, (u8) media);
    if (R_SUCCEEDED(r)) {
        u8 param[0x300] = { 0 }, hmac[0x20] = { 0 };
        r = APT_DoApplicationJump(param, sizeof param, hmac);
    }
    if (R_FAILED(r) && R_SUCCEEDED(nsInit())) {
        r = NS_RebootToTitle((u8) media, TWL_TID, 0);
        nsExit();
    }
    amExit();
    if (R_FAILED(r)) {
        host_log("twl: jump failed (%08lX)", (unsigned long) r);
        twl_restore();
        free(ini);
        free(out);
        snprintf(why, whyLen, "Couldn't start TWiLight Menu++.");
        return false;
    }
    free(ini);
    free(out);
    return true;
}
