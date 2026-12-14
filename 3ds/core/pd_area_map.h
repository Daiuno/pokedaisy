// AREA maps (the app's AreaMap.kt / AreaMarkers.kt): the map the player is in (a cave, a building, a town or a route)
// drawn whole from the ROM, with the area's other floors (the maps joined to it by warps that share its map section and
// aren't outdoors), and the item balls / hidden items its events hold. A ROM needs only its row of
// gamedata/gen3/area_maps.toml (pd_area_maps_gen.c, by its CRC32); nothing is bundled. GBA games only for now (the app's
// Gen1AreaMap / Gen2AreaMap aren't ported).
#ifndef PD_AREA_MAP_H
#define PD_AREA_MAP_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

struct pd_game;
struct pd_snapshot;

// Where a layout's secondary tiles and metatiles start, and the palettes its primary tileset loads.
struct pd_area_numbers { int tiles, metatiles, palettes; };

// One ROM's row (AreaMapTables).
struct pd_area_tables {
    uint32_t crc, mapGroups, mapGroupsXor;
    const uint16_t* groupSizes;
    int groupCount;
    struct pd_area_numbers primary, alt; // alt: a layout whose byte +0x18 isn't 0 (Heart and Soul); tiles 0 = none
    int floorNumOff;                     // MapHeader's floor byte, -1 = none
    int metatileSize;                    // 16, 24 for three layers (Lazarus)
    int metatileMask;                    // a cell's metatile id bits, also its undefined square
    bool mapSecWide;                     // the map section a u16 at +0x14, the type at +0x18 (SoulGold)
    uint32_t itemBallScript;             // the shared item ball script, 0 = classic balls only
    int hiddenFlagBase;                  // a hidden item's flag base, -1 = unknown (never greyed)
    bool hiddenIdWide;                   // its id a u16 at +10 of the event, else a u8
};
extern const struct pd_area_tables pd_area_tables[];
extern const int pd_area_tables_count;

// The row for a ROM's CRC32 when its map table reads as one in this ROM (checked once per ROM), else NULL.
const struct pd_area_tables* pd_area_tables_for(const struct pd_game* g, uint32_t crc);

#define PD_AREA_MAX_FLOORS 64
#define PD_AREA_SCREEN_W 15 // the GBA's screen, in metatiles
#define PD_AREA_SCREEN_H 10

struct pd_area_floor {
    int group, num, width, height; // its size in metatiles
    int floorNum;                  // the header's floor number, 0 = none
    char label[8];                 // its chip: 1F, B1F, RF, 1F-2, or 1, 2, 3 where no floor is numbered
};
struct pd_area {
    int group, num, mapsec; // where it was asked from
    bool outdoor;           // a town or a route: one floor, no label
    int count;
    struct pd_area_floor floors[PD_AREA_MAX_FLOORS];
};

// The area around map (group, num), or false where it can't be read.
bool pd_area_find(const struct pd_game* g, const struct pd_area_tables* t, int group, int num, struct pd_area* out);
// The map a place (a map section) opens its AREA map on (AreaMap.placeMap): its outdoor map, else the one a warp from
// outdoors leads into, else its first. Every header is read once per ROM (the first ask). False = no map of it.
bool pd_area_place_map(const struct pd_game* g, const struct pd_area_tables* t, int mapsec, int* group, int* num);
// Its floor that is map (group, num), -1 if none.
int pd_area_index(const struct pd_area* a, int group, int num);
// Worth a map of its own: a town or route, or a cave / building with a floor read.
bool pd_area_worth(const struct pd_area* a);
// The AREA map is what that floor opens on: an indoor floor bigger than the screen.
bool pd_area_opens_on(const struct pd_area* a, int group, int num);

// Map (group, num) drawn whole, a metatile 16 x 16 pixels, both layers, in its tilesets' palettes; undefined squares
// black. A malloc'd 0xRRGGBB picture (*w x *h) the caller frees, NULL when it can't be read.
uint32_t* pd_area_render(const struct pd_game* g, const struct pd_area_tables* t, int group, int num, int* w, int* h);

// [px] (w x h) [f] times smaller, each pixel the average of its f x f block (the HUD minimap's floor: a metatile 4
// pixels). A malloc'd picture the caller frees, NULL if out of memory.
uint32_t* pd_area_shrink(const uint32_t* px, int w, int h, int f, int* outW, int* outH);

// The item balls, then the hidden items, of map (group, num).
struct pd_area_marker {
    bool hidden;
    int x, y, item;
    int flag; // the event flag the game sets once it's taken, 0 = unknown
};
#define PD_AREA_MAX_MARKERS 128
int pd_area_markers(const struct pd_game* g, const struct pd_area_tables* t, int group, int num,
                    struct pd_area_marker* out, int cap);
// The save has taken it (its flag is set); a marker without a flag, or no save read yet, never is.
bool pd_area_marker_taken(const struct pd_area_marker* m, const struct pd_snapshot* s);
// One of them is still there: a flag that isn't set (no save read = none).
bool pd_area_markers_left(const struct pd_area_marker* m, int n, const struct pd_snapshot* s);
// The marker nearest the point (tiles from the map's corner, a marker in its tile's middle) within [radius] tiles (the
// app's 0.75), -1 if none.
int pd_area_marker_hit(const struct pd_area_marker* m, int n, float tileX, float tileY, float radius);

#endif
