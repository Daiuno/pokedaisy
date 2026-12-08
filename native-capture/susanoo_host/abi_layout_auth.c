/* Prints the companion ABI's facts from the AUTHORITATIVE header (Susanoo's crates/susanoo-app/include/susanoo_companion.h).
 * Compared with abi_layout_host.c's output by run.sh: any difference is a layout or constant mismatch. */
#include <stddef.h>
#include <stdio.h>
#include "susanoo_companion.h"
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
    P("kind.action", SUSANOO_COMPANION_ACTION);
    P("kind.fight", SUSANOO_COMPANION_FIGHT);
    P("kind.switch", SUSANOO_COMPANION_SWITCH);
    P("kind.back", SUSANOO_COMPANION_BACK);
    P("menu.none", SUSANOO_COMPANION_MENU_NONE);
    P("menu.command", SUSANOO_COMPANION_MENU_COMMAND);
    P("menu.fight", SUSANOO_COMPANION_MENU_FIGHT);
    P("menu.party", SUSANOO_COMPANION_MENU_PARTY);
    P("menu.bag", SUSANOO_COMPANION_MENU_BAG);
    P("battler.none", SUSANOO_COMPANION_NO_BATTLER);
    P("read.copied", SUSANOO_COMPANION_READ_COPIED);
    P("read.unchanged", SUSANOO_COMPANION_READ_UNCHANGED);
    P("read.too_small", SUSANOO_COMPANION_READ_TOO_SMALL);
    P("read.none", SUSANOO_COMPANION_READ_NONE);
    P("submit.accepted", SUSANOO_COMPANION_SUBMIT_ACCEPTED);
    P("refused.no_snapshot", SUSANOO_COMPANION_REFUSED_NO_SNAPSHOT);
    P("refused.stale", SUSANOO_COMPANION_REFUSED_STALE);
    P("refused.no_battle", SUSANOO_COMPANION_REFUSED_NO_BATTLE);
    P("refused.battle_changed", SUSANOO_COMPANION_REFUSED_BATTLE_CHANGED);
    P("refused.menu_changed", SUSANOO_COMPANION_REFUSED_MENU_CHANGED);
    P("refused.wrong_menu", SUSANOO_COMPANION_REFUSED_WRONG_MENU);
    P("refused.bad_index", SUSANOO_COMPANION_REFUSED_BAD_INDEX);
    P("refused.protocol", SUSANOO_COMPANION_REFUSED_PROTOCOL);
    P("refused.incarnation", SUSANOO_COMPANION_REFUSED_INCARNATION);
    P("refused.battler_changed", SUSANOO_COMPANION_REFUSED_BATTLER_CHANGED);
    P("request.save", SUSANOO_COMPANION_REQUEST_SAVE);
    P("request.accepted", SUSANOO_COMPANION_REQUEST_ACCEPTED);
    P("request.bad_argument", SUSANOO_COMPANION_BAD_ARGUMENT);
    P("request.bad_code", SUSANOO_COMPANION_BAD_CODE);
    P("request.busy", SUSANOO_COMPANION_REQUEST_BUSY);
    P("request.no_game", SUSANOO_COMPANION_REQUEST_NO_GAME);
    P("result.pending", SUSANOO_COMPANION_REQUEST_PENDING);
    P("result.answered", SUSANOO_COMPANION_REQUEST_ANSWERED);
    P("result.unknown", SUSANOO_COMPANION_REQUEST_UNKNOWN);
    P("answer.ok", SUSANOO_COMPANION_ANSWER_OK);
    P("answer.not_now", SUSANOO_COMPANION_ANSWER_NOT_NOW);
    P("answer.unsupported", SUSANOO_COMPANION_ANSWER_UNSUPPORTED);
    P("answer.failed", SUSANOO_COMPANION_ANSWER_FAILED);
    P("answer.expired", SUSANOO_COMPANION_ANSWER_EXPIRED);
    P("protocol", SUSANOO_COMPANION_PROTOCOL);
    return 0;
}
