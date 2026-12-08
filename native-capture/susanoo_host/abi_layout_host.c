/* Prints the companion ABI's facts from the AUTHORITATIVE header (Susanoo's crates/susanoo-app/include/susanoo_companion.h).
 * Compared with abi_layout_host.c's output by run.sh: any difference is a layout or constant mismatch. */
#include <stddef.h>
#include <stdio.h>
#include "pk_susanoo.h"
#define P(name, value) printf("%s %lld\n", name, (long long) (value))
int main(void) {
    P("snapshot.size", sizeof(SusanooCompanionSnapshot));
    P("snapshot.seq", offsetof(SusanooCompanionSnapshot, seq));
    P("snapshot.token", offsetof(SusanooCompanionSnapshot, token));
    P("snapshot.battle_id", offsetof(SusanooCompanionSnapshot, battle_id));
    P("snapshot.len", offsetof(SusanooCompanionSnapshot, len));
    P("snapshot.battler", offsetof(SusanooCompanionSnapshot, battler));
    P("snapshot.has_battle", offsetof(SusanooCompanionSnapshot, has_battle));
    P("snapshot.menu", offsetof(SusanooCompanionSnapshot, menu));
    P("pick.size", sizeof(SusanooCompanionPick));
    P("pick.kind", offsetof(SusanooCompanionPick, kind));
    P("pick.index", offsetof(SusanooCompanionPick, index));
    P("pick.battler", offsetof(SusanooCompanionPick, battler));
    P("pick.menu", offsetof(SusanooCompanionPick, menu));
    P("pick.battle_id", offsetof(SusanooCompanionPick, battle_id));
    P("pick.token", offsetof(SusanooCompanionPick, token));
    P("kind.action", SUSANOO_PICK_ACTION);
    P("kind.fight", SUSANOO_PICK_FIGHT);
    P("kind.switch", SUSANOO_PICK_SWITCH);
    P("kind.back", SUSANOO_PICK_BACK);
    P("menu.none", SUSANOO_MENU_NONE);
    P("menu.command", SUSANOO_MENU_COMMAND);
    P("menu.fight", SUSANOO_MENU_FIGHT);
    P("menu.party", SUSANOO_MENU_PARTY);
    P("menu.bag", SUSANOO_MENU_BAG);
    P("battler.none", SUSANOO_NO_BATTLER);
    P("read.copied", SUSANOO_READ_COPIED);
    P("read.unchanged", SUSANOO_READ_UNCHANGED);
    P("read.too_small", SUSANOO_READ_TOO_SMALL);
    P("read.none", SUSANOO_READ_NONE);
    P("submit.accepted", SUSANOO_SUBMIT_ACCEPTED);
    P("refused.no_snapshot", SUSANOO_REFUSED_NO_SNAPSHOT);
    P("refused.stale", SUSANOO_REFUSED_STALE);
    P("refused.no_battle", SUSANOO_REFUSED_NO_BATTLE);
    P("refused.battle_changed", SUSANOO_REFUSED_BATTLE_CHANGED);
    P("refused.menu_changed", SUSANOO_REFUSED_MENU_CHANGED);
    P("refused.wrong_menu", SUSANOO_REFUSED_WRONG_MENU);
    P("refused.bad_index", SUSANOO_REFUSED_BAD_INDEX);
    P("refused.protocol", SUSANOO_REFUSED_PROTOCOL);
    P("refused.incarnation", SUSANOO_REFUSED_INCARNATION);
    P("refused.battler_changed", SUSANOO_REFUSED_BATTLER_CHANGED);
    P("request.save", SUSANOO_REQUEST_SAVE);
    P("request.accepted", SUSANOO_REQUEST_OK);
    P("request.bad_argument", SUSANOO_REQUEST_BAD_ARG);
    P("request.bad_code", SUSANOO_REQUEST_BAD_CODE);
    P("request.busy", SUSANOO_REQUEST_BUSY);
    P("request.no_game", SUSANOO_REQUEST_NO_GAME);
    P("result.pending", SUSANOO_REQUEST_PENDING);
    P("result.answered", SUSANOO_REQUEST_ANSWERED);
    P("result.unknown", SUSANOO_REQUEST_UNKNOWN_ID);
    P("answer.ok", SUSANOO_ANSWER_OK);
    P("answer.not_now", SUSANOO_ANSWER_NOT_NOW);
    P("answer.unsupported", SUSANOO_ANSWER_UNSUPPORTED);
    P("answer.failed", SUSANOO_ANSWER_FAILED);
    P("answer.expired", SUSANOO_ANSWER_EXPIRED);
    P("protocol", SUSANOO_PROTOCOL);
    return 0;
}
