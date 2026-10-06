#include "dsp_selftest.h"
#include "dsp_reference_vectors.h"
#include <math.h>
#include <string.h>
bool dsp_frontend_selftest(dsp_frontend_t *s, dsp_test_errors_t *errors) {
    memset(errors,0,sizeof(*errors));
    float samples[DSP_WINDOW]; dsp_features_t out;
    for(int v=0;v<4;v++) {
        for(int n=0;n<DSP_WINDOW;n++) samples[n]=dsp_reference_pcm[v][n]/32768.0f;
        if(!dsp_frontend_compute(s,samples,&out)) return false;
        if(fabsf(out.rms-dsp_reference_rms[v])>1e-5f) return false;
        for(int k=0;k<DSP_BINS*2;k++) {
            float e=fabsf(s->fft[k]-dsp_reference_fft[v][k]); errors->fft_error=fmaxf(errors->fft_error,e);
            if(e>1e-4f+1e-4f*fabsf(dsp_reference_fft[v][k])) return false;
        }
        for(int m=0;m<DSP_MEL;m++) {
            float e=fabsf(out.logmel[m]-dsp_reference_logmel[v][m]); errors->logmel_error=fmaxf(errors->logmel_error,e);
            if(e>3e-3f+1e-4f*fabsf(dsp_reference_logmel[v][m])) return false;
        }
        for(int c=0;c<DSP_MFCC;c++) {
            float e=fabsf(out.mfcc[c]-dsp_reference_mfcc[v][c]); errors->mfcc_error=fmaxf(errors->mfcc_error,e);
            if(e>3e-3f+1e-4f*fabsf(dsp_reference_mfcc[v][c])) return false;
        }
    }
    dsp_frontend_reset(s); return true;
}
