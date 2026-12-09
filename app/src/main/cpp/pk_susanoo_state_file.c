// pk_susanoo_state_file.c - the wrapper a Susanoo save state is stored in (pk_susanoo_state_file.h). zlib only; no JNI, no GL.
#include "pk_susanoo_state_file.h"

#include <stdio.h>
#include <string.h>
#include <unistd.h>
#include <zlib.h>

#include "pk_susanoo.h"

static const char MAGIC[8] = {'P', 'D', 'S', 'U', 'S', 'S', 'T', '1'};

static void put32(unsigned char *p, uint32_t v) {
    p[0] = (unsigned char) v;
    p[1] = (unsigned char) (v >> 8);
    p[2] = (unsigned char) (v >> 16);
    p[3] = (unsigned char) (v >> 24);
}

static uint32_t get32(const unsigned char *p) {
    return (uint32_t) p[0] | (uint32_t) p[1] << 8 | (uint32_t) p[2] << 16 | (uint32_t) p[3] << 24;
}

static void put64(unsigned char *p, uint64_t v) {
    put32(p, (uint32_t) v);
    put32(p + 4, (uint32_t) (v >> 32));
}

static uint64_t get64(const unsigned char *p) { return (uint64_t) get32(p) | (uint64_t) get32(p + 4) << 32; }

/** One zlib stream (deflate, with zlib's own header and adler32 trailer) of [len] bytes at [in]. */
static bool deflate_all(FILE *out, const unsigned char *in, size_t len) {
    z_stream s;
    memset(&s, 0, sizeof s);
    if (deflateInit(&s, Z_DEFAULT_COMPRESSION) != Z_OK) return false;
    static unsigned char chunk[64 * 1024];
    size_t queued = 0;
    bool ok = true;
    int r = Z_OK;
    while (r != Z_STREAM_END) {
        if (s.avail_in == 0 && queued < len) {
            size_t take = len - queued > sizeof chunk ? sizeof chunk : len - queued;
            s.next_in = (unsigned char *) (uintptr_t) (in + queued);
            s.avail_in = (uInt) take;
            queued += take;
        }
        int flush = queued >= len ? Z_FINISH : Z_NO_FLUSH;
        s.next_out = chunk;
        s.avail_out = (uInt) sizeof chunk;
        r = deflate(&s, flush);
        if (r != Z_OK && r != Z_STREAM_END) { // Z_BUF_ERROR and up: zlib is stuck
            ok = false;
            break;
        }
        size_t have = sizeof chunk - s.avail_out;
        if (have && fwrite(chunk, 1, have, out) != have) {
            ok = false;
            break;
        }
    }
    deflateEnd(&s);
    return ok;
}

bool susanoo_state_file_write(const char *path, const void *blob, size_t len) {
    if (!path || !blob || len == 0 || len > SUSANOO_STATE_MAX) return false;
    char tmp[1024];
    if (snprintf(tmp, sizeof tmp, "%s.tmp", path) >= (int) sizeof tmp) return false;
    unlink(tmp); // a leftover from an interrupted write, never a file anyone reads
    FILE *f = fopen(tmp, "wb");
    if (!f) return false;
    unsigned char head[24];
    memcpy(head, MAGIC, 8);
    put32(head + 8, SUSANOO_STATE_FILE_VERSION);
    put32(head + 12, 0);
    put64(head + 16, (uint64_t) len);
    bool ok = fwrite(head, 1, sizeof head, f) == sizeof head && deflate_all(f, blob, len);
    if (ok) ok = fflush(f) == 0; // and the bytes reach the disk before the rename
    if (ok) ok = fsync(fileno(f)) == 0;
    if (fclose(f) != 0) ok = false;
    if (ok) ok = rename(tmp, path) == 0; // atomically: an existing state stays until this succeeds
    if (!ok) {
        unlink(tmp);
        return false;
    }
    return true;
}

size_t susanoo_state_file_length(const char *path) {
    if (!path) return 0;
    FILE *f = fopen(path, "rb");
    if (!f) return 0;
    unsigned char head[24];
    bool header = fread(head, 1, sizeof head, f) == sizeof head &&
                  memcmp(head, MAGIC, 8) == 0 && get32(head + 8) == SUSANOO_STATE_FILE_VERSION && get32(head + 12) == 0;
    fclose(f);
    uint64_t len = header ? get64(head + 16) : 0;
    return len > SUSANOO_STATE_MAX ? 0 : (size_t) len;
}

bool susanoo_state_file_read(const char *path, void *buf, size_t cap, size_t *outLen) {
    if (!path || !buf || !outLen || cap == 0) return false;
    if (cap > SUSANOO_STATE_MAX) cap = SUSANOO_STATE_MAX; // the host's ceiling, never moved by a file
    FILE *f = fopen(path, "rb");
    if (!f) return false;
    unsigned char head[24];
    bool header = fread(head, 1, sizeof head, f) == sizeof head &&
                  memcmp(head, MAGIC, 8) == 0 && get32(head + 8) == SUSANOO_STATE_FILE_VERSION && get32(head + 12) == 0;
    uint64_t len = header ? get64(head + 16) : 0;
    if (!header || len == 0 || len > cap) { // over the buffer: nothing is trimmed or guessed
        fclose(f);
        return false;
    }
    z_stream s;
    memset(&s, 0, sizeof s);
    if (inflateInit(&s) != Z_OK) {
        fclose(f);
        return false;
    }
    static unsigned char chunk[64 * 1024];
    unsigned char *out = buf;
    size_t done = 0;
    bool ok = true;
    int r = Z_OK;
    while (r != Z_STREAM_END) {
        if (s.avail_in == 0) {
            size_t got = fread(chunk, 1, sizeof chunk, f);
            if (got == 0) { // the file ended before the stream did: truncated
                ok = false;
                break;
            }
            s.next_in = chunk;
            s.avail_in = (uInt) got;
        }
        size_t room = cap - done;
        s.next_out = out + done;
        s.avail_out = (uInt) (room > sizeof chunk ? sizeof chunk : room);
        if (s.avail_out == 0) { // the stream holds more than its header says
            ok = false;
            break;
        }
        r = inflate(&s, Z_NO_FLUSH);
        done = (size_t) (s.next_out - out);
        if (r == Z_STREAM_END) {
            if (done != len) ok = false;              // the header's length and the stream's disagree
            else if (s.avail_in != 0) ok = false;     // bytes after the stream, in this read
            else if (fgetc(f) != EOF) ok = false;     // ... or after it in the file
            break;
        }
        if (r != Z_OK) { // Z_DATA_ERROR (corrupt, bad adler), Z_MEM_ERROR, Z_NEED_DICT
            ok = false;
            break;
        }
    }
    inflateEnd(&s);
    fclose(f);
    if (!ok || r != Z_STREAM_END) return false;
    *outLen = done;
    return true;
}
