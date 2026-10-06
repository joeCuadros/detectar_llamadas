#include "dsp_frontend.h"
#include "dsp_selftest.h"
#include "dsp_reference_vectors.h"
#include "dsps_fft2r.h"
#include <assert.h>
#include <math.h>
#include <stdio.h>
#include <string.h>
static int fft(float *data,void *context) {
    (void)context;
    int rc=dsps_fft2r_fc32_ansi(data,DSP_FFT);
    return rc?rc:dsps_bit_rev_fc32_ansi(data,DSP_FFT);
}
static dsp_features_t results[32]; static unsigned count;
static void emit(const dsp_features_t *f,void *ctx) { (void)ctx; assert(count<32); results[count++]=*f; }
static void bytes(const int16_t *pcm,unsigned n,uint8_t *out) {
    for(unsigned i=0;i<n;i++) { out[2*i]=(uint16_t)pcm[i]; out[2*i+1]=(uint16_t)pcm[i]>>8; }
}
int main(void) {
    assert(dsps_fft2r_init_fc32(NULL,DSP_FFT)==ESP_OK);
    dsp_frontend_t state; assert(dsp_frontend_init(&state,fft,NULL));
    dsp_test_errors_t e;
    bool valid=dsp_frontend_selftest(&state,&e);
    printf("ESP-DSP1.7.0 ANSI reference FFTerr=%.8g logmelerr=%.8g MFCCerr=%.8g PASS=%d frontend=%zu bytes\n",e.fft_error,e.logmel_error,e.mfcc_error,valid,sizeof(state));
    assert(valid);
    int16_t signal[1000]; for(unsigned i=0;i<1000;i++) signal[i]=dsp_reference_pcm[3][i%200];
    uint8_t pcm[480]; count=0;
    for(unsigned offset=0;offset<1000;) {
        unsigned n=1000-offset>240?240:1000-offset; bytes(signal+offset,n,pcm);
        assert(dsp_frontend_push(&state,1,1,offset,pcm,n*2,false,emit,NULL)>=0); offset+=n;
    }
    assert(count==11); dsp_features_t expected[11]; memcpy(expected,results,sizeof(expected));
    assert(results[0].sample_offset==0 && results[10].sample_offset==800);
    dsp_frontend_reset(&state); count=0;
    const unsigned chunks[]={1,3,17,80,2,137,5,240}; unsigned ci=0;
    for(unsigned offset=0;offset<1000;) {
        unsigned n=chunks[ci++%8]; if(n>1000-offset)n=1000-offset; bytes(signal+offset,n,pcm);
        assert(dsp_frontend_push(&state,1,1,offset,pcm,n*2,false,emit,NULL)>=0); offset+=n;
    }
    assert(count==11 && !memcmp(expected,results,sizeof(expected))); /* arbitrary aligned fragments */
    dsp_frontend_reset(&state); count=0; bytes(signal,199,pcm);
    assert(dsp_frontend_push(&state,7,1,0,pcm,398,false,emit,NULL)==0);
    bytes(signal,1,pcm); assert(dsp_frontend_push(&state,7,1,200,pcm,2,false,emit,NULL)==0); /* gap resets199 */
    bytes(signal,199,pcm); assert(dsp_frontend_push(&state,7,1,201,pcm,398,false,emit,NULL)==1);
    assert(count==1 && results[0].sample_offset==200);
    assert(dsp_frontend_push(&state,7,1,400,NULL,0,true,emit,NULL)==0);
    assert(!state.stream_valid && state.used==0); /* EOS no padded tail */
    bytes(signal,100,pcm); count=0;
    assert(dsp_frontend_push(&state,7,1,0,pcm,200,false,emit,NULL)==0);
    assert(dsp_frontend_push(&state,8,1,0,pcm,200,false,emit,NULL)==0); /* session isolates */
    assert(dsp_frontend_push(&state,8,2,100,pcm,200,false,emit,NULL)==0); /* peer isolates */
    assert(dsp_frontend_push(&state,8,2,200,pcm,1,false,emit,NULL)==-1); /* reject odd sample */
    assert(state.used==0 && count==0);
    uint32_t seen=1;
    bytes(signal,199,pcm); dsp_frontend_push(&state,9,1,0,pcm,398,false,emit,NULL);
    assert(!dsp_frontend_accept_generation(&state,&seen,2,1)); /* overflow/offline old queued frame */
    assert(seen==2 && state.used==0);
    assert(dsp_frontend_accept_generation(&state,&seen,2,2));
    bytes(signal,1,pcm); assert(dsp_frontend_push(&state,9,1,199,pcm,2,false,emit,NULL)==0);
    assert(count==0); /* no window crossing DSP drop */
    puts("DSP streaming chunk/gap/EOS/session/peer/odd-byte/generation PASS");
    dsps_fft2r_deinit_fc32(); return 0;
}
