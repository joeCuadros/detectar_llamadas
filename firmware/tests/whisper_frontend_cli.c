/* Host numerical fixture runner. No transcription, playback or remote upload. */
#include "whisper_frontend.h"
#include "dsps_fft2r.h"
#include <stdio.h>
#include <stdlib.h>
static int fft(float *data,void *context) {
    (void)context;int rc=dsps_fft2r_fc32_ansi(data,1024);
    return rc?rc:dsps_bit_rev_fc32_ansi(data,1024);
}
static FILE *output;
static void emit(const whisper_features_t *f,void *context) {
    (void)context;
    if(fwrite(f->logmel,sizeof(float),80,output)!=80)exit(3);
}
int main(int argc,char **argv) {
    if(argc!=3)return 2;
    FILE *in=fopen(argv[1],"rb");output=fopen(argv[2],"wb");if(!in||!output)return 2;
    static whisper_frontend_t state;
    if(dsps_fft2r_init_fc32(NULL,1024)!=ESP_OK||!whisper_frontend_init(&state,fft,NULL))return 3;
    uint8_t bytes[480];size_t count;uint32_t offset=0;
    while((count=fread(bytes,1,sizeof(bytes),in))) {
        if(whisper_frontend_push(&state,1,1,offset,bytes,count,emit,NULL)<0)return 4;
        offset+=count/2;
    }
    if(whisper_frontend_flush(&state,1,1,offset,emit,NULL)<0)return 4;
    fclose(in);fclose(output);dsps_fft2r_deinit_fc32();return 0;
}
