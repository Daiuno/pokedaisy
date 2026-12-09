// pk_susanoo_state_file.h - where a Susanoo save state lives on disk (pk_susanoo_state_file.c).
//
// The blob itself is the core's and stays opaque: this file wraps it, it never looks inside. The wrapper is small and strict,
// so that a damaged file is refused instead of half-loaded:
//
//   "PDSUSST1"          8 bytes, the magic
//   version             4 bytes, little-endian: 1
//   flags               4 bytes, little-endian: 0
//   length              8 bytes, little-endian: the blob's own length (what the core wrote)
//   payload             a zlib stream (deflate) of exactly that many bytes
//
// A save is written to "<path>.tmp", flushed, and renamed over <path> in one step: a failed save leaves an existing state
// untouched, and a reader never sees half a file. A read takes the blob into the caller's buffer, bounded by its capacity: a
// truncated stream, a corrupt one, a length over the capacity, a wrong magic or trailing bytes after the stream are all refused.
// No JNI, no GL: the app's JNI calls these, and the desktop harness tests them on plain files.
#ifndef PK_SUSANOO_STATE_FILE_H
#define PK_SUSANOO_STATE_FILE_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

/** The wrapper's version this build writes and reads. */
#define SUSANOO_STATE_FILE_VERSION 1u
/**
 * Writes [blob] ([len] bytes, at most SUSANOO_STATE_MAX) to [path], atomically: "<path>.tmp" first, flushed, then renamed. False
 * when [len] is 0 or over SUSANOO_STATE_MAX, the path can't be written or a byte fails; the temporary goes, and [path] is only
 * replaced by a complete file.
 */
bool susanoo_state_file_write(const char *path, const void *blob, size_t len);

/** The blob length [path]'s header names (what susanoo_state_file_read would return), or 0 for a missing or damaged header. */
size_t susanoo_state_file_length(const char *path);

/**
 * Reads the blob in [path] into [buf] ([cap] bytes; at most SUSANOO_STATE_MAX), its length into [outLen]. False (and [outLen]
 * untouched) for a missing file, a wrong magic or version, a length over [cap], a truncated or corrupt stream, or bytes after
 * the stream.
 */
bool susanoo_state_file_read(const char *path, void *buf, size_t cap, size_t *outLen);

#endif
