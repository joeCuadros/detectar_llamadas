#include "whisper_frontend.h"
#include "whisper_selftest.h"
#include "whisper_slaney80.h"
#include "dsps_fft2r.h"
#include <assert.h>
#include <math.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
static int fft(float *data, void *context) {
    (void)context;
    int rc=dsps_fft2r_fc32_ansi(data,1024);
    return rc?rc:dsps_bit_rev_fc32_ansi(data,1024);
}
static whisper_features_t result[40]; static unsigned count;
static void emit(const whisper_features_t *f, void *context) {
    (void)context; assert(count<40); result[count++]=*f;
}
static uint8_t signal[2400];
static void fill(void) {
    for(unsigned i=0;i<1200;++i) {
        int16_t x=(int16_t)(12000*sin(2*3.141592653589793*317*i/8000)+2000*cos(2*3.141592653589793*923*i/8000));
        signal[2*i]=(uint16_t)x; signal[2*i+1]=(uint16_t)x>>8;
    }
}
/* independent double DFT400 + independently indexed linear2x/reference pads */
static void check_frame(const whisper_features_t *frame, unsigned start, unsigned samples) {
    double window[400], power[201], energy[80]={0};
    for(unsigned i=0;i<400;++i) {
        long t=(long)(frame->sample_offset-start)*2-200+i; if(t<0)t=-t;
        unsigned n=(unsigned)(t/2); double value=0;
        if(n<samples) {
            int16_t a=(int16_t)((uint16_t)signal[2*(start+n)]|((uint16_t)signal[2*(start+n)+1]<<8));
            value=a/32768.0;
            if(t&1) {
                double b=0;
                if(n+1<samples) { int16_t x=(int16_t)((uint16_t)signal[2*(start+n+1)]|((uint16_t)signal[2*(start+n+1)+1]<<8)); b=x/32768.0; }
                value=(value+b)/2;
            }
        }
        window[i]=value*(.5-.5*cos(2*3.141592653589793*i/400));
    }
    for(unsigned k=0;k<201;++k) {
        double re=0,im=0;
        for(unsigned i=0;i<400;++i) { double t=2*3.141592653589793*k*i/400; re+=window[i]*cos(t); im-=window[i]*sin(t); }
        power[k]=re*re+im*im;
        for(unsigned j=0;j<2;++j) if(whisper_slaney_band[k][j]<80)
            energy[whisper_slaney_band[k][j]]+=power[k]*whisper_slaney_weight[k][j];
    }
    for(unsigned m=0;m<80;++m) {
        float ref=log10(fmax(energy[m],1e-10));
        assert(fabsf(ref-frame->logmel[m])<.015f);
        int q=(int)fmin(255,fmax(0,floor((ref+10)*16+.5)));
        assert(abs(q-frame->q[m])<=1);
    }
}
int main(void) {
    assert(dsps_fft2r_init_fc32(NULL,1024)==ESP_OK);
    whisper_frontend_t s; assert(whisper_frontend_init(&s,fft,NULL));
    whisper_test_errors_t errors; assert(whisper_frontend_selftest(&s,&errors));
    printf("Bluestein400 ESP-DSP ANSI1024 doubleDFT goldens PASS FFTerr=%.8g logmelerr=%.8g state=%zu\n",errors.fft_error,errors.logmel_error,sizeof(s));
    fill(); count=0;
    for(unsigned offset=0;offset<1200;offset+=240)
        assert(whisper_frontend_push(&s,1,1,offset,signal+2*offset,480,emit,NULL)>=0);
    assert(count==14); assert(whisper_frontend_flush(&s,1,1,1200,emit,NULL)==1); assert(count==15);
    for(unsigned i=0;i<count;++i) { assert(result[i].sample_offset==i*80); assert(result[i].segment_start==(i==0)); check_frame(&result[i],0,1200); }
    whisper_features_t expected[15]; memcpy(expected,result,sizeof(expected));
    count=0; const unsigned sizes[]={1,3,17,80,2,137,5,240}; unsigned ci=0;
    for(unsigned offset=0;offset<1200;) {
        unsigned n=sizes[ci++%8]; if(n>1200-offset)n=1200-offset;
        assert(whisper_frontend_push(&s,1,1,offset,signal+2*offset,n*2,emit,NULL)>=0); offset+=n;
    }
    whisper_frontend_flush(&s,1,1,1200,emit,NULL);
    assert(count==15 && !memcmp(expected,result,sizeof(expected)));
    /* gap resets context; no sample crosses old overlap. */
    count=0; whisper_frontend_push(&s,2,1,0,signal,200,emit,NULL); assert(count==0);
    whisper_frontend_push(&s,2,1,400,signal+800,480,emit,NULL); assert(count==2);
    whisper_frontend_flush(&s,2,1,640,emit,NULL); assert(count==3);
    assert(result[0].segment_start && result[0].sample_offset==400);
    for(unsigned i=0;i<count;++i)check_frame(&result[i],400,240);
    /* stale EOS cannot flush a new session/peer, nor fabricate absent tail. */
    count=0; whisper_frontend_push(&s,3,2,0,signal,160,emit,NULL);
    assert(whisper_frontend_flush(&s,2,1,80,emit,NULL)==0 && count==0);
    assert(s.active&&s.session==3&&s.samples==80); /* stale EOS must not erase new audio */
    whisper_frontend_push(&s,4,2,0,signal,160,emit,NULL);
    assert(whisper_frontend_flush(&s,4,2,800,emit,NULL)==1 && count==1);
    assert(result[0].sample_offset==0); check_frame(&result[0],0,80);
    assert(whisper_frontend_push(&s,5,2,0,signal,1,emit,NULL)==-1);
    assert(whisper_frontend_push(&s,5,2,0,signal,482,emit,NULL)==-1);
    float bad[400]={0}; bad[10]=NAN; whisper_features_t output;
    assert(!whisper_frontend_compute(&s,bad,&output));
    puts("stream centered-reflect/zero-EOS/linear2x/chunks/gap/session/peer/missing-tail/finite PASS");
    dsps_fft2r_deinit_fc32(); return 0;
}
