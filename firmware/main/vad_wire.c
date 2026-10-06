#include "vad_wire.h"
#include "whisper_wire.h"
#include <string.h>
static const int steps[89]={7,8,9,10,11,12,13,14,16,17,19,21,23,25,28,31,34,37,41,45,50,55,60,66,73,80,88,97,107,118,130,143,157,173,190,209,230,253,279,307,337,371,408,449,494,544,598,658,724,796,876,963,1060,1166,1282,1411,1552,1707,1878,2066,2272,2499,2749,3024,3327,3660,4026,4428,4871,5358,5894,6484,7132,7845,8630,9493,10442,11487,12635,13899,15289,16818,18500,20350,22385,24623,27086,29794,32767};
static const int increments[8]={-1,-1,-1,-1,2,4,6,8};
static int clip(int n,int low,int high){return n<low?low:n>high?high:n;}
static void put16(uint8_t *p,uint16_t n){p[0]=n;p[1]=n>>8;}
static void put32(uint8_t *p,uint32_t n){put16(p,n);put16(p+2,n>>16);}
static int sample(const uint8_t *p){unsigned v=p[0]|((unsigned)p[1]<<8);return v>=32768?(int)v-65536:(int)v;}
static void advance(unsigned nibble,int *predictor,unsigned *index){
    int step=steps[*index],diff=step>>3;
    if(nibble&4)diff+=step;
    if(nibble&2)diff+=step>>1;
    if(nibble&1)diff+=step>>2;
    *predictor=clip(*predictor+((nibble&8)?-diff:diff),-32768,32767);
    *index=(unsigned)clip((int)*index+increments[nibble&7],0,88);
}
bool vad_ima_encode(vad_block_t *b,const uint8_t *pcm,unsigned n,unsigned *index){
    if(!b||!pcm||!index||*index>88||!n||n>240)return false;
    unsigned idx=*index;int predictor=sample(pcm);
    b->samples=n;b->flags=0;b->length=4+n/2;memset(b->payload,0,b->length);
    put16(b->payload,(uint16_t)predictor);b->payload[2]=idx;
    for(unsigned i=1;i<n;i++){
        int residual=sample(pcm+2*i)-predictor,step=steps[idx];unsigned nibble=0;
        if(residual<0){nibble=8;residual=-residual;}
        if(residual>=step){nibble|=4;residual-=step;}
        if(residual>=step>>1){nibble|=2;residual-=step>>1;}
        if(residual>=step>>2)nibble|=1;
        b->payload[4+(i-1)/2]|=nibble<<(((i-1)%2)*4);
        advance(nibble,&predictor,&idx);
    }
    *index=idx;return true;
}
bool vad_ima_decode(int16_t *out,size_t cap,const uint8_t *p,size_t bytes,unsigned n){
    if(!out||!p||!n||n>240||cap<n||bytes!=4+n/2||p[2]>88||p[3])return false;
    if(n%2==0&&(p[bytes-1]&0xf0))return false;
    int predictor=sample(p);unsigned idx=p[2];out[0]=predictor;
    for(unsigned i=1;i<n;i++){unsigned nibble=(p[4+(i-1)/2]>>(((i-1)%2)*4))&15;advance(nibble,&predictor,&idx);out[i]=predictor;}
    return true;
}
size_t vad_packet(uint8_t *out,size_t cap,const vad_block_t *b,uint32_t boot){
    if(!out||!b||b->length>124||cap<32u+b->length)return 0;
    if(b->flags==1||b->flags==2){if(b->samples||b->length)return 0;}
    else if(b->flags||!b->samples||b->samples>240||b->length!=4+b->samples/2||b->payload[2]>88||b->payload[3]||
            (b->samples%2==0&&(b->payload[b->length-1]&0xf0)))return 0;
    memcpy(out,"VAD1",4);put32(out+4,boot);put32(out+8,b->session);put32(out+12,b->offset);
    put16(out+16,8000);put16(out+18,b->samples);put16(out+20,b->length);out[22]=1;out[23]=1;
    put16(out+24,b->flags);put16(out+26,1);memcpy(out+32,b->payload,b->length);
    uint32_t crc=mel_crc32(0,out,28);crc=mel_crc32(crc,out+32,b->length);put32(out+28,crc);return 32+b->length;
}
