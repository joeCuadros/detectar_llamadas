/* Host-only deterministic full source cross-language verification, no devices. */
#include "vad_wire.h"
#include <stdio.h>
#include <stdlib.h>
int main(int argc,char **argv){
    if(argc!=6)return 2;
    FILE *in=fopen(argv[1],"rb"),*wire=fopen(argv[2],"wb"),*decoded=fopen(argv[3],"wb");
    if(!in||!wire||!decoded)return 3;
    uint32_t boot=(uint32_t)strtoul(argv[4],NULL,10),session=(uint32_t)strtoul(argv[5],NULL,10),offset=0;
    unsigned index=0;uint8_t pcm[480],packet[156];int16_t output[240];size_t size;
    while((size=fread(pcm,1,sizeof(pcm),in))){
        if(size%2)return 4;
        vad_block_t b={.session=session,.offset=offset};
        if(!vad_ima_encode(&b,pcm,size/2,&index)||!vad_ima_decode(output,240,b.payload,b.length,b.samples))return 5;
        size_t bytes=vad_packet(packet,sizeof(packet),&b,boot);if(!bytes||fwrite(packet,1,bytes,wire)!=bytes)return 6;
        for(unsigned i=0;i<b.samples;i++){pcm[2*i]=(uint16_t)output[i];pcm[2*i+1]=(uint16_t)output[i]>>8;}
        if(fwrite(pcm,1,size,decoded)!=size)return 7;
        offset+=b.samples;
    }
    if(ferror(in))return 8;
    vad_block_t end={.session=session,.offset=offset,.flags=1};size=vad_packet(packet,sizeof(packet),&end,boot);
    if(size!=32||fwrite(packet,1,size,wire)!=size)return 9;
    fclose(in);fclose(wire);fclose(decoded);printf("samples=%u final_index=%u\n",offset,index);return 0;
}
