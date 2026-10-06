#include "vad_wire.h"
#include "whisper_wire.h"
#include <assert.h>
#include <stdio.h>
#include <string.h>
static void golden(const int16_t *in,unsigned n,unsigned initial,const uint8_t *payload,const int16_t *decoded,unsigned final){
    uint8_t pcm[480],packet[156];int16_t out[240];unsigned idx=initial;
    for(unsigned i=0;i<n;i++){pcm[2*i]=(uint16_t)in[i];pcm[2*i+1]=(uint16_t)in[i]>>8;}
    vad_block_t b={.session=7};assert(vad_ima_encode(&b,pcm,n,&idx));assert(idx==final);
    assert(b.length==4+n/2);assert(!memcmp(b.payload,payload,b.length));
    assert(vad_ima_decode(out,240,b.payload,b.length,n));assert(!memcmp(out,decoded,n*2));
    size_t bytes=vad_packet(packet,sizeof(packet),&b,88);assert(bytes==32u+b.length);
    uint32_t crc=mel_crc32(mel_crc32(0,packet,28),packet+32,b.length);
    assert(packet[28]==(uint8_t)crc&&packet[29]==(uint8_t)(crc>>8)&&packet[30]==(uint8_t)(crc>>16)&&packet[31]==(uint8_t)(crc>>24));
    for(size_t i=0;i<bytes;i++)printf("%02x",packet[i]);
    puts("");
    b.payload[2]=89;assert(!vad_packet(packet,sizeof(packet),&b,88));assert(!vad_ima_decode(out,240,b.payload,b.length,n));
}
int main(void){
    const int16_t silence[]={0,0,0,0,0,0,0,0,0};const uint8_t ps[]={0,0,0,0,0,0,0,0};golden(silence,9,0,ps,silence,0);
    const int16_t ramp[]={-1200,-900,-600,-300,0,300,600,900,1200},dr[]={-1200,-1189,-1159,-1096,-960,-667,-36,959,1091};const uint8_t pr[]={0x50,0xfb,0,0,0x77,0x77,0x77,5};golden(ramp,9,0,pr,dr,51);
    const int16_t sat[]={32767,-32768,32767,-32768},ds[]={32767,-28669,32767,-28669};const uint8_t pt[]={0xff,0x7f,88,0,0x7f,0x0f};golden(sat,4,88,pt,ds,88);
    const int16_t st[]={100,200,-200,500},dt[]={100,226,-195,534};const uint8_t pi[]={100,0,40,0,0xd1,6};golden(st,4,40,pi,dt,49);
    const int16_t odd[]={1000,-1000},dd[]={1000,989};const uint8_t po[]={0xe8,3,0,0,15};golden(odd,2,0,po,dd,8);
    vad_block_t b={.session=7,.offset=100,.flags=1};uint8_t wire[156],pcm[480]={0};unsigned idx=0;int16_t out[240];
    assert(vad_packet(wire,sizeof(wire),&b,88)==32);b.samples=1;assert(!vad_packet(wire,sizeof(wire),&b,88));
    assert(!vad_ima_encode(&b,pcm,0,&idx));assert(!vad_ima_encode(&b,pcm,241,&idx));
    assert(vad_ima_encode(&b,pcm,240,&idx));assert(b.length==124);assert(vad_ima_decode(out,240,b.payload,b.length,240));
    b.payload[123]|=0xf0;assert(!vad_ima_decode(out,240,b.payload,b.length,240));assert(!vad_packet(wire,sizeof(wire),&b,88));
    assert(!vad_schedule_shadow(true,true,0));assert(!vad_schedule_shadow(true,true,1));assert(vad_schedule_shadow(true,true,2));
    assert(vad_schedule_shadow(false,true,0));assert(!vad_schedule_shadow(true,false,2));
    assert(!vad_ima_decode(out,0,po,sizeof(po),2));assert(!vad_ima_decode(out,240,po,sizeof(po)-1,2));
    puts("VAD1 IMA golden/CRC/malformed/boundary/fairness PASS");return 0;
}
