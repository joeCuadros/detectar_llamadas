#include "dsp_frontend.h"
#include <math.h>
#include <string.h>
#define PI 3.14159265358979323846

bool dsp_frontend_init(dsp_frontend_t *s, dsp_fft_fn fft, void *context) {
    if (!s || !fft) return false;
    memset(s, 0, sizeof(*s)); s->transform=fft; s->fft_context=context;
    for (int n=0;n<DSP_WINDOW;n++) s->hann[n]=(float)(0.5-0.5*cos(2*PI*n/(DSP_WINDOW-1)));
    double edge[DSP_MEL+2];
    double top=2595*log10(1+4000.0/700);
    for(int m=0;m<DSP_MEL+2;m++) edge[m]=700*(pow(10,top*m/((DSP_MEL+1)*2595))-1);
    for(int k=0;k<DSP_BINS;k++) {
        s->mel[k].band[0]=s->mel[k].band[1]=-1;
        double hz=(double)k*DSP_RATE/DSP_FFT;
        int slot=0;
        for(int m=0;m<DSP_MEL;m++) {
            double w=hz<=edge[m+1] ? (hz-edge[m])/(edge[m+1]-edge[m]) : (edge[m+2]-hz)/(edge[m+2]-edge[m+1]);
            if(w>0 && slot<2) { s->mel[k].band[slot]=m; s->mel[k].weight[slot++]=(float)w; }
        }
    }
    for(int c=0;c<DSP_MFCC;c++) for(int m=0;m<DSP_MEL;m++)
        s->dct[c][m]=(float)(sqrt((c?2.0:1.0)/DSP_MEL)*cos(PI*c*(m+0.5)/DSP_MEL));
    return true;
}
void dsp_frontend_reset(dsp_frontend_t *s) {
    s->used=0; s->stream_valid=false; ++s->resets;
}
bool dsp_frontend_compute(dsp_frontend_t *s, const float samples[DSP_WINDOW], dsp_features_t *out) {
    uint32_t started=s->clock_us?s->clock_us(s->clock_context):0;
    memset(out,0,sizeof(*out)); memset(s->fft,0,sizeof(s->fft));
    float square=0;
    for(int n=0;n<DSP_WINDOW;n++) { square+=samples[n]*samples[n]; s->fft[2*n]=samples[n]*s->hann[n]; }
    out->rms=sqrtf(square/DSP_WINDOW);
    if(s->transform(s->fft,s->fft_context)!=0) return false;
    for(int k=0;k<DSP_BINS;k++) {
        float re=s->fft[2*k],im=s->fft[2*k+1],power=(re*re+im*im)/DSP_FFT;
        if(!isfinite(power)) return false;
        for(int j=0;j<2;j++) if(s->mel[k].band[j]>=0)
            out->logmel[(unsigned)s->mel[k].band[j]]+=power*s->mel[k].weight[j];
    }
    for(int m=0;m<DSP_MEL;m++) out->logmel[m]=logf(fmaxf(out->logmel[m],DSP_LOG_EPS));
    for(int c=0;c<DSP_MFCC;c++) {
        for(int m=0;m<DSP_MEL;m++) out->mfcc[c]+=s->dct[c][m]*out->logmel[m];
        if(!isfinite(out->mfcc[c])) return false;
    }
    if(s->clock_us) out->compute_us=s->clock_us(s->clock_context)-started;
    return isfinite(out->rms);
}
int dsp_frontend_push(dsp_frontend_t *s, uint32_t session, uint32_t peer, uint32_t offset,
    const uint8_t *pcm,unsigned bytes,bool eos,dsp_features_fn emit,void *context) {
    if(eos) { dsp_frontend_reset(s); return 0; }
    if(!pcm || !bytes || bytes>480 || (bytes&1)) { dsp_frontend_reset(s); return -1; }
    if(!s->stream_valid || s->session!=session || s->peer_epoch!=peer || s->expected_offset!=offset) {
        dsp_frontend_reset(s); s->stream_valid=true; s->session=session; s->peer_epoch=peer; s->window_offset=offset;
    }
    int frames=0;
    for(unsigned i=0;i<bytes;i+=2) {
        int raw=(int)pcm[i]|((int)pcm[i+1]<<8); if(raw>=32768) raw-=65536;
        s->window[s->used++]=raw/32768.0f;
        if(s->used==DSP_WINDOW) {
            dsp_features_t feature;
            if(!dsp_frontend_compute(s,s->window,&feature)) { dsp_frontend_reset(s); return -1; }
            feature.session=session; feature.peer_epoch=peer; feature.sample_offset=s->window_offset;
            if(emit) emit(&feature,context);
            ++frames; memmove(s->window,s->window+DSP_HOP,(DSP_WINDOW-DSP_HOP)*sizeof(float));
            s->used=DSP_WINDOW-DSP_HOP; s->window_offset+=DSP_HOP;
        }
    }
    s->expected_offset=offset+bytes/2;
    return frames;
}
