// TWiLight Menu++'s settings.ini edits (core/pd_twl.c).
#include "../core/pd_twl.h"

#include <stdio.h>
#include <string.h>

static int fails;

static void check(const char* what, const char* got, const char* want) {
    if (strcmp(got, want)) {
        printf("FAIL %s\n--- got\n%s\n--- want\n%s\n", what, got, want);
        fails++;
    }
}

int main(void) {
    char out[1024], back[1024], old[16];
    const char* ini =
        "[NDS-BOOTSTRAP]\nROM_PATH = keep\nAUTORUNGAME = 7\n\n"
        "[SRLOADER]\nAUTORUNGAME = 0\nROM_PATH = sd:/old.nds\nLAUNCH_TYPE=3\nOTHER = x\n\n"
        "[GBARUNNER2]\nROM_PATH = gba\n";
    const char* want =
        "[NDS-BOOTSTRAP]\nROM_PATH = keep\nAUTORUNGAME = 7\n\n"
        "[SRLOADER]\nAUTORUNGAME = 1\nROM_PATH = sd:/roms/nds/A (b).nds\nLAUNCH_TYPE=1\nOTHER = x\nPREVIOUS_USED_DEVICE = 0\n\n"
        "[GBARUNNER2]\nROM_PATH = gba\n";
    int n = pd_twl_launch_ini(ini, "sd:/roms/nds/A (b).nds", out, sizeof out, old, sizeof old);
    check("launch", out, want);
    check("old value", old, "0");
    if (n != (int) strlen(out)) { printf("FAIL length\n"); fails++; }
    pd_twl_restore_ini(out, old, back, sizeof back);
    check("restore", back, "[NDS-BOOTSTRAP]\nROM_PATH = keep\nAUTORUNGAME = 7\n\n"
        "[SRLOADER]\nAUTORUNGAME = 0\nROM_PATH = sd:/roms/nds/A (b).nds\nLAUNCH_TYPE=1\nOTHER = x\nPREVIOUS_USED_DEVICE = 0\n\n"
        "[GBARUNNER2]\nROM_PATH = gba\n");

    // The key missing: added at the end of [SRLOADER] (before the blank line), and restored to 0.
    pd_twl_launch_ini("[SRLOADER]\nROM_PATH = a\n\n[NDS-BOOTSTRAP]\nX = 1\n", "sd:/g.nds", out, sizeof out, old, sizeof old);
    check("absent", out, "[SRLOADER]\nROM_PATH = sd:/g.nds\nAUTORUNGAME = 1\nPREVIOUS_USED_DEVICE = 0\nLAUNCH_TYPE = 1\n\n[NDS-BOOTSTRAP]\nX = 1\n");
    check("absent old", old, "");
    pd_twl_restore_ini(out, old, back, sizeof back);
    check("absent restore", back, "[SRLOADER]\nROM_PATH = sd:/g.nds\nAUTORUNGAME = 0\nPREVIOUS_USED_DEVICE = 0\nLAUNCH_TYPE = 1\n\n[NDS-BOOTSTRAP]\nX = 1\n");

    // CRLF and no final newline.
    pd_twl_launch_ini("[SRLOADER]\r\nAUTORUNGAME = 2\r\nROM_PATH = a", "sd:/g.nds", out, sizeof out, old, sizeof old);
    check("crlf", out, "[SRLOADER]\r\nAUTORUNGAME = 1\r\nROM_PATH = sd:/g.nds\r\nPREVIOUS_USED_DEVICE = 0\r\nLAUNCH_TYPE = 1\r\n");
    check("crlf old", old, "2");

    // No section at all, and an empty file.
    pd_twl_launch_ini("[OTHER]\nA = 1\n", "sd:/g.nds", out, sizeof out, old, sizeof old);
    check("no section", out, "[OTHER]\nA = 1\n[SRLOADER]\nAUTORUNGAME = 1\nROM_PATH = sd:/g.nds\nPREVIOUS_USED_DEVICE = 0\nLAUNCH_TYPE = 1\n");
    pd_twl_launch_ini("", "sd:/g.nds", out, sizeof out, old, sizeof old);
    check("empty", out, "[SRLOADER]\nAUTORUNGAME = 1\nROM_PATH = sd:/g.nds\nPREVIOUS_USED_DEVICE = 0\nLAUNCH_TYPE = 1\n");

    if (pd_twl_launch_ini(ini, "sd:/x.nds", out, 20, old, sizeof old) != -1) { printf("FAIL overflow\n"); fails++; }
    char p[64];
    if (!pd_twl_rom_path("sdmc:/roms/nds/a.nds", p, sizeof p)) fails++;
    check("path", p, "sd:/roms/nds/a.nds");
    if (pd_twl_rom_path("/x", p, sizeof p)) fails++;

    printf(fails ? "twl_test: %d failed\n" : "twl_test: ok\n", fails);
    return fails != 0;
}
