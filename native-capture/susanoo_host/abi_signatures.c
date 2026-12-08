/* abi_signatures.c - compiles against the AUTHORITATIVE header (Susanoo's susanoo_companion.h) with the prototypes the host
 * uses. A mismatch in a parameter or return type is a compile error (run.sh with SUSANOO_INCLUDE set). */
#include <stdint.h>
#include <stddef.h>
#include "susanoo_companion.h"

uint32_t susanoo_companion_protocol(void);
int32_t susanoo_companion_read(uint64_t after_seq, uint8_t *buf, size_t cap, SusanooCompanionSnapshot *out);
int32_t susanoo_companion_submit(const SusanooCompanionPick *pick);
int32_t susanoo_companion_request(uint32_t request, int32_t arg, uint64_t *out_id);
int32_t susanoo_companion_request_result(uint64_t id, int32_t *out_code);

/* The function pointer types the host resolves them as, too. */
static uint32_t (*protocolFn)(void) = susanoo_companion_protocol;
static int32_t (*readFn)(uint64_t, uint8_t *, size_t, SusanooCompanionSnapshot *) = susanoo_companion_read;
static int32_t (*submitFn)(const SusanooCompanionPick *) = susanoo_companion_submit;
static int32_t (*requestFn)(uint32_t, int32_t, uint64_t *) = susanoo_companion_request;
static int32_t (*resultFn)(uint64_t, int32_t *) = susanoo_companion_request_result;

int main(void) { return (protocolFn && readFn && submitFn && requestFn && resultFn) ? 0 : 1; }
