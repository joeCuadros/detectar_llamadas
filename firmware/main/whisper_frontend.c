#include "whisper_frontend.h"
#include "whisper_slaney80.h"
#include <math.h>
#include <string.h>

bool whisper_frontend_init(whisper_frontend_t *s, whisper_fft_fn backend, void *context) {
    if (!s || !backend) return false;
    memset(s, 0, sizeof(*s)); s->backend = backend; s->backend_context = context;
    const double pi = 3.14159265358979323846;
    for (unsigned n = 0; n < WHISPER_WINDOW; ++n) {
        /* Reduce phase in double before conversion to avoid chirp phase error. */
        double phase = pi * ((n * n) % (2 * WHISPER_WINDOW)) / WHISPER_WINDOW;
        float re = (float)cos(phase), im = (float)sin(phase);
        s->chirp[2*n] = re; s->chirp[2*n+1] = -im;
        s->hann[n] = (float)(0.5 - 0.5*cos(2*pi*n/WHISPER_WINDOW));
        s->kernel[2*n] = re; s->kernel[2*n+1] = im;
        if (n) { s->kernel[2*(WHISPER_FFT-n)] = re; s->kernel[2*(WHISPER_FFT-n)+1] = im; }
    }
    return backend(s->kernel, context) == 0;
}

void whisper_frontend_reset(whisper_frontend_t *s) {
    s->active = false; s->samples = s->center = 0; ++s->resets;
}

bool whisper_frontend_compute(whisper_frontend_t *s, const float samples[400], whisper_features_t *out) {
    if (!s || !samples || !out || !s->backend) return false;
    uint32_t start=s->clock_us?s->clock_us(s->backend_context):0;
    memset(s->fft, 0, sizeof(s->fft));
    for (unsigned n = 0; n < WHISPER_WINDOW; ++n) {
        if (!isfinite(samples[n])) return false;
        float v = samples[n] * s->hann[n];
        s->fft[2*n] = v*s->chirp[2*n]; s->fft[2*n+1] = v*s->chirp[2*n+1];
    }
    if (s->backend(s->fft, s->backend_context)) return false;
    for (unsigned k = 0; k < WHISPER_FFT; ++k) {
        float ar=s->fft[2*k], ai=s->fft[2*k+1], br=s->kernel[2*k], bi=s->kernel[2*k+1];
        s->fft[2*k]=ar*br-ai*bi;
        /* conjugate before a forward FFT to implement inverse */
        s->fft[2*k+1]=-(ar*bi+ai*br);
    }
    if (s->backend(s->fft, s->backend_context)) return false;
    float energy[WHISPER_BANDS] = {0};
    for (unsigned k = 0; k <= WHISPER_WINDOW/2; ++k) {
        float ar=s->fft[2*k]/WHISPER_FFT, ai=-s->fft[2*k+1]/WHISPER_FFT;
        float re=ar*s->chirp[2*k]-ai*s->chirp[2*k+1];
        float im=ar*s->chirp[2*k+1]+ai*s->chirp[2*k];
        s->fft[2*k]=re; s->fft[2*k+1]=im;
        float power = re*re + im*im;
        if (!isfinite(power)) return false;
        for (unsigned j=0; j<2; ++j) {
            unsigned band=whisper_slaney_band[k][j];
            if (band < WHISPER_BANDS) energy[band] += power*whisper_slaney_weight[k][j];
        }
    }
    for (unsigned m=0; m<WHISPER_BANDS; ++m) {
        float logmel=log10f(fmaxf(energy[m], 1e-10f));
        if (!isfinite(logmel)) return false;
        float q=floorf((logmel+10)*16+0.5f);
        if (q<0 || q>255) ++s->clipped;
        out->logmel[m]=logmel; out->q[m]=(uint8_t)fminf(255, fmaxf(0,q));
    }
    ++s->windows;
    out->wall_us=s->clock_us?s->clock_us(s->backend_context)-start:0;
    return true;
}

static float upsample(const whisper_frontend_t *s, int64_t position, bool end) {
    if (position < 0) position = -position; /* reflect16k, not edge replication */
    uint32_t n=(uint32_t)(position/2);
    if (n>=s->samples) return 0; /* finite EOS waveform padding */
    float a=s->source[n % WHISPER_RING];
    if (!(position & 1)) return a;
    float b=(n+1<s->samples)?s->source[(n+1)%WHISPER_RING]:0;
    (void)end;
    return (a+b)*0.5f;
}

static int emit_ready(whisper_frontend_t *s, bool end, whisper_emit_fn emit, void *context) {
    int count=0;
    /* Online frames require source center+100 for interpolation lookahead.
     * EOS produces floor(N/80) frames, matching padded finite reference. */
    while (end ? s->center < (s->samples/80)*80 : s->center+100 < s->samples) {
        float window[WHISPER_WINDOW]; whisper_features_t out = {0};
        for (unsigned i=0; i<WHISPER_WINDOW; ++i)
            window[i]=upsample(s, (int64_t)s->center*2-200+i, end);
        out.session=s->session; out.peer_epoch=s->peer_epoch;
        out.sample_offset=s->start_offset+s->center; out.segment_start=s->first;
        if (!whisper_frontend_compute(s, window, &out)) return -1;
        if (emit) emit(&out, context);
        s->first=false; s->center+=80; ++count;
    }
    return count;
}

int whisper_frontend_push(whisper_frontend_t *s, uint32_t session, uint32_t peer_epoch,
    uint32_t offset, const uint8_t *pcm, size_t bytes, whisper_emit_fn emit, void *context) {
    if (!s || !pcm || !bytes || (bytes&1) || bytes>480) return -1;
    if (!s->active || s->session!=session || s->peer_epoch!=peer_epoch || offset!=s->next_input) {
        whisper_frontend_reset(s); s->active=true; s->first=true;
        s->session=session; s->peer_epoch=peer_epoch; s->start_offset=offset; s->next_input=offset;
    }
    int count=0;
    for (size_t i=0; i<bytes; i+=2) {
        int16_t sample=(int16_t)((uint16_t)pcm[i] | ((uint16_t)pcm[i+1]<<8));
        s->source[s->samples++ % WHISPER_RING]=sample/32768.0f; ++s->next_input;
        int emitted=emit_ready(s,false,emit,context);
        if (emitted<0) return -1;
        count+=emitted;
    }
    return count;
}

int whisper_frontend_flush(whisper_frontend_t *s, uint32_t session, uint32_t peer_epoch,
    uint32_t end_offset, whisper_emit_fn emit, void *context) {
    if (!s || !s->active) return 0;
    if (s->session!=session || s->peer_epoch!=peer_epoch || end_offset<s->next_input) return 0;
    int count=emit_ready(s,true,emit,context);
    whisper_frontend_reset(s); return count;
}
