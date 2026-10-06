#ifndef WHISPER_FRONTEND_H
#define WHISPER_FRONTEND_H
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#define WHISPER_BANDS 80
#define WHISPER_WINDOW 400
#define WHISPER_FFT 1024
#define WHISPER_SOURCE_HOP 80
#define WHISPER_RING 512

/* FFT backend: in-place forward complex FFT1024, natural-order output,
 * unnormalized, re/im interleaved. Initialized before calling init. */
typedef int (*whisper_fft_fn)(float *, void *);
typedef struct {
    uint32_t session, peer_epoch, sample_offset;
    uint32_t wall_us;
    bool segment_start;
    uint8_t q[WHISPER_BANDS];
    float logmel[WHISPER_BANDS];
} whisper_features_t;
typedef void (*whisper_emit_fn)(const whisper_features_t *, void *);
typedef struct {
    float fft[WHISPER_FFT * 2];
    float kernel[WHISPER_FFT * 2];
    float chirp[WHISPER_WINDOW * 2];
    float hann[WHISPER_WINDOW];
    float source[WHISPER_RING];
    whisper_fft_fn backend;
    void *backend_context;
    uint32_t (*clock_us)(void *);
    uint32_t session, peer_epoch, start_offset, next_input, samples, center;
    uint32_t resets, windows, clipped;
    bool active, first;
} whisper_frontend_t;

bool whisper_frontend_init(whisper_frontend_t *, whisper_fft_fn, void *);
void whisper_frontend_reset(whisper_frontend_t *);
/* At most480 bytes, even length. Arbitrary chunk boundaries; discontinuities
 * start a new segment rather than joining samples across missing source PCM. */
int whisper_frontend_push(whisper_frontend_t *, uint32_t session, uint32_t peer_epoch,
    uint32_t source_offset, const uint8_t *pcm, size_t bytes, whisper_emit_fn, void *);
/* EOS offset is the final source cursor. If tail is missing, no fabricated PCM
 * is inserted: only locally received segment is padded and emitted. */
int whisper_frontend_flush(whisper_frontend_t *, uint32_t session, uint32_t peer_epoch,
    uint32_t source_end, whisper_emit_fn, void *);
/* Explicit window API for independent DFT400 and numerical target selftest.
 * samples are already remapped16k normalized float, before Hann. */
bool whisper_frontend_compute(whisper_frontend_t *, const float samples[400],
    whisper_features_t *);
#endif
