#pragma once
#include <stdint.h>
#include <stdbool.h>
#define DSP_RATE 8000
#define DSP_WINDOW 200
#define DSP_HOP 80
#define DSP_FFT 256
#define DSP_BINS 129
#define DSP_MEL 26
#define DSP_MFCC 13
#define DSP_LOG_EPS 1.0e-12f

typedef int (*dsp_fft_fn)(float *interleaved, void *context);
typedef struct { int8_t band[2]; float weight[2]; } dsp_mel_bin_t;
typedef struct {
    uint32_t session, peer_epoch, sample_offset, compute_us;
    float rms, logmel[DSP_MEL], mfcc[DSP_MFCC];
} dsp_features_t;
typedef void (*dsp_features_fn)(const dsp_features_t *, void *context);
typedef struct {
    float hann[DSP_WINDOW], dct[DSP_MFCC][DSP_MEL];
    dsp_mel_bin_t mel[DSP_BINS];
    float fft[DSP_FFT*2], window[DSP_WINDOW];
    unsigned used;
    uint32_t session, peer_epoch, expected_offset, window_offset, resets;
    bool stream_valid;
    dsp_fft_fn transform;
    void *fft_context;
    uint32_t (*clock_us)(void *);
    void *clock_context;
} dsp_frontend_t;
/* Buffers/tables belong to caller; init is the only coefficient-generation path. */
bool dsp_frontend_init(dsp_frontend_t *, dsp_fft_fn, void *);
void dsp_frontend_reset(dsp_frontend_t *);
bool dsp_frontend_compute(dsp_frontend_t *, const float samples[DSP_WINDOW], dsp_features_t *);
/* PCM16LE chunks <=480B. Gaps/session/peer changes reset overlap, no padding. */
int dsp_frontend_push(dsp_frontend_t *, uint32_t session, uint32_t peer_epoch,
    uint32_t offset, const uint8_t *pcm, unsigned bytes, bool eos, dsp_features_fn, void *);

/* Returns whether this queued message belongs to the latest producer generation. */
static inline bool dsp_frontend_accept_generation(dsp_frontend_t *s, uint32_t *seen, uint32_t published, uint32_t message) {
    if(*seen!=published) { dsp_frontend_reset(s); *seen=published; }
    return message==published;
}
