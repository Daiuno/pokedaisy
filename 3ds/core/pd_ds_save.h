// Gen 4 / Gen 5 save files (HeartGold, SoulSilver, Platinum, Diamond, Pearl, Black, White,
// Black 2, White 2) read and written for the desktop TOOLS: COLLECTION, PAL PARK and
// POKé TRANSFER. The same block formats the app's Gen4Save / Gen5Save use, ported to C.
#ifndef PD_DS_SAVE_H
#define PD_DS_SAVE_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#include "pd_save.h"

enum pd_ds_kind {
    PD_DS_HGSS,
    PD_DS_PLATINUM,
    PD_DS_DP,
    PD_DS_BW,
    PD_DS_B2W2,
};

struct pd_ds_layout {
    enum pd_ds_kind kind;
    const char* label;
    int size;
    int general, generalSize, pc, pcSize, half;
    int boxes, boxStride, curBox, boxNames, modifiedFlags;
    int trainer, party, partyMons, nationalDex, language;
    int dex, dexLen, dexIndex, checksums, checksumsLen, boxNamesLen;
    int itemsLen, trainerLen, money, moneyLen, partyLen;
    bool gen5;
};

struct pd_ds_save {
    struct pd_ds_layout l;
    uint8_t* raw;
    size_t rawLen;
    uint8_t* general;
    uint8_t* pc;
    int half, pcHalf;
    uint32_t counter, generalCount, pcCount;
    bool dirty;
};

struct pd_ds_mon {
    bool empty, badEgg, egg, checksumOk;
    int species, level, heldItem, ability, language, nature, form, gender, ball;
    int moves[4], pp[4], ppBonuses, ivs[6], evs[6], contest[6];
    uint32_t pid, otId, exp;
    int otTid, otSid;
    int friendship, metLevel, metLocation, pokerus;
    char nickname[24], otName[24];
    uint8_t raw[136];
    uint8_t logical[128];
};

// Reads [bytes] as the newest valid copy of a Gen 4 / Gen 5 save. NULL = success, else why not.
const char* pd_ds_open(struct pd_ds_save* s, const uint8_t* bytes, size_t len);
void pd_ds_close(struct pd_ds_save* s);
// The whole file with the edits saved the games' way into the copy they didn't load. Allocates [out].
const char* pd_ds_build(struct pd_ds_save* s, uint8_t** out, size_t* len);

const char* pd_ds_save_species_name(int species);
const char* pd_ds_trainer_name(const struct pd_ds_save* s, char* out, size_t len);
int pd_ds_trainer_language(const struct pd_ds_save* s);
bool pd_ds_national_dex(const struct pd_ds_save* s);
int pd_ds_current_box(const struct pd_ds_save* s);
int pd_ds_party_count(const struct pd_ds_save* s);
bool pd_ds_party_mon(const struct pd_ds_save* s, int i, struct pd_ds_mon* out);
bool pd_ds_box_mon(const struct pd_ds_save* s, int box, int slot, struct pd_ds_mon* out);
bool pd_ds_slot_empty(const struct pd_ds_save* s, int box, int slot);
int pd_ds_box_count(const struct pd_ds_save* s, int box);
const char* pd_ds_put_record(struct pd_ds_save* s, int box, int slot, const uint8_t record[136]);
const char* pd_ds_take_out(struct pd_ds_save* s, int box, int slot);

// The running game's save, not a save file: [general] points at the save image's first block in RAM
// (the DS companion's reader knows where), [kind] picks the block layout. No copy is made and nothing
// is freed by pd_ds_close. The PC block follows the general one at its layout's offset.
const char* pd_ds_live_attach(struct pd_ds_save* s, enum pd_ds_kind kind, uint8_t* general);
// A party slot into [box]'s first free slot, and a box slot into the party's end. [stats] is the box
// Pokémon's six battle stats (HP first), worked out by the caller; NULL leaves it at its level's HP.
// Both edit the live save in place, as the game's PC would, and return NULL on success.
const char* pd_ds_live_deposit(struct pd_ds_save* s, int partySlot, int box);
const char* pd_ds_live_withdraw(struct pd_ds_save* s, int box, int slot, const int stats[6]);
// The party is full: the party's [partySlot] and the box's [box] / [slot] trade places, HP and status aside.
const char* pd_ds_live_swap(struct pd_ds_save* s, int partySlot, int box, int slot, const int stats[6]);
// Two box slots (empty ones included) trade their records, as a drag from one slot to another does.
const char* pd_ds_live_move(struct pd_ds_save* s, int fromBox, int fromSlot, int toBox, int toSlot);

// PAL PARK: a Gen 3 box record's 136-byte Gen 4 record.
const char* pd_ds_palpark_record(const struct pd_box_mon* m, int gbaVersion, int language, uint8_t out[136]);
// Why [m] can't migrate, or NULL.
const char* pd_ds_palpark_blocker(const struct pd_box_mon* m);
// POKé TRANSFER: a Gen 4 record's 136-byte Gen 5 record.
const char* pd_ds_transfer_record(const uint8_t in[136], uint8_t out[136]);
const char* pd_ds_transfer_blocker(const struct pd_ds_mon* m, bool johto);

// The Gen 4 record's fields as the tools show them.
void pd_ds_read_record(const uint8_t raw[136], bool party, const uint8_t* partyBytes, struct pd_ds_mon* out);
bool pd_ds_shiny(const struct pd_ds_mon* m);

// Puts a held item back into a Gen 4 save's bag (POKé TRANSFER). False when no pocket has room.
bool pd_ds_return_item(struct pd_ds_save* s, int item);

#endif
