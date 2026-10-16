#include "whisper_wire.h"
#include <assert.h>
#include <stdio.h>
#include <string.h>
static uint32_t random_state=0x92da81;
/* Kinds 0-3 synthetic, 4-21 uniform noise, 22-25 speech-like smooth spectra. */
static void fill(uint8_t *q,unsigned frames,unsigned kind) {
    for(unsigned i=0;i<frames*80;++i) {
        random_state=random_state*1664525u+1013904223u;
        unsigned band=i%80,frame=i/80,noise=random_state>>29;
        q[i]=kind==0?0:kind==1?255:kind==2?band*3:kind==3?frame*17:
            kind>=22?(uint8_t)(90+(band*7)%60+frame*3+noise+kind):(uint8_t)(random_state>>24);
    }
}
/* Byte-exact output of the pre-shift encoder over every fill() vector. */
#define LEGACY_ENCODER_CRC 0x7bb613d0u
/* Golden shared with the app (MelShiftGoldenTest.kt): speech-like 2-frame block, shift 2. */
static const uint8_t SHIFT2_GOLDEN[]={
    0x4a,0xff,0xcf,0x48,0x45,0x2a,0x52,0x81,0x88,0x7f,0x67,0x28,0x43,0xa9,0x48,0x45,0xfe,0x3b,0x02,
    0xa1,0x0c,0x65,0x28,0xe3,0xdf,0x81,0x08,0x44,0x20,0x02,0xa1,0xbf,0x02,0x11,0x88,0x40,0x20,0x02,
    0x7f,0xa7,0x22,0x15,0x88,0x20,0x05,0x0a,0xec,0xa4,0x40,0x08,0x54,0x0d,0x81,0x02,0x05,0x38,0x40,
    0x81,0x02,0x55,0x09,0x00,0x00,0x00,0x07,0x28,0x0a,0x14,0x1c,0x00,0x00,0x0a,0xec,0xa4,0x40};
static void golden_matrix(uint8_t *q) {
    for(unsigned i=0;i<160;++i)q[i]=(uint8_t)(100+(i%80)*5%70+(i/80)*4+(i*37%11));
}
int main(void) {
    uint8_t q[640],decoded[640],packet[952];mel_block_t block={.session=7,.offset=1600},legacy;
    unsigned tests=0,lossy=0;uint32_t crc=0;
    for(unsigned frames=1;frames<=8;++frames)for(unsigned kind=0;kind<26;++kind) {
        fill(q,frames,kind);
        assert(mel_encode(&block,q,frames));
        assert(block.length<=frames*80);
        if(kind>=22)assert(block.codec==3);
        uint8_t h[3]={block.codec,(uint8_t)block.length,(uint8_t)(block.length>>8)};
        crc=mel_crc32(crc,h,3);crc=mel_crc32(crc,block.payload,block.length);
        assert(mel_decode(decoded,sizeof(decoded),block.payload,block.length,frames,block.codec));
        assert(!memcmp(q,decoded,frames*80));++tests;
        if(block.length>1)assert(!mel_decode(decoded,sizeof(decoded),block.payload,block.length-1,frames,block.codec));
        legacy=block;
        assert(mel_encode_shift(&block,q,frames,0));
        assert(block.codec==legacy.codec&&block.length==legacy.length&&!memcmp(block.payload,legacy.payload,block.length));
        if(block.codec==3) {
            /* Decoder maps shifted values back: same stream with shift bits => min(v<<s,255). */
            for(unsigned s=1;s<3;++s) {
                block.payload[0]=legacy.payload[0]|(s<<5);
                assert(mel_decode(decoded,sizeof(decoded),block.payload,block.length,frames,3));
                for(unsigned i=0;i<frames*80;++i)assert(decoded[i]==(q[i]<<s>255?255:q[i]<<s));
            }
            block.payload[0]=legacy.payload[0]|0x60;assert(!mel_decode(decoded,sizeof(decoded),block.payload,block.length,frames,3));
            block.payload[0]=legacy.payload[0]|0x80;assert(!mel_decode(decoded,sizeof(decoded),block.payload,block.length,frames,3));
        }
        for(unsigned s=1;s<3;++s) {
            assert(mel_encode_shift(&block,q,frames,s));
            assert(block.frames==frames&&block.length<=frames*80);
            assert(mel_decode(decoded,sizeof(decoded),block.payload,block.length,frames,block.codec));
            if(block.codec==1) {assert(!memcmp(block.payload,q,frames*80)&&!memcmp(decoded,q,frames*80));continue;}
            assert(block.codec==3&&((block.payload[0]>>5)&3)==s&&!(block.payload[0]&0x80));
            for(unsigned i=0;i<frames*80;++i) {
                int error=(int)decoded[i]-(int)q[i];
                assert(error<=(1<<(s-1))&&-error<=(1<<(s-1)));
                if(q[i]==255)assert(decoded[i]==255);
            }
            if(kind>=22&&s==2)assert(block.length<legacy.length);
            ++lossy;
        }
    }
    assert(crc==LEGACY_ENCODER_CRC);
    assert(!mel_encode_shift(&block,q,1,3));
    golden_matrix(q);
    assert(mel_encode_shift(&block,q,2,2)&&block.codec==3);
    assert(block.length==sizeof(SHIFT2_GOLDEN)&&!memcmp(block.payload,SHIFT2_GOLDEN,sizeof(SHIFT2_GOLDEN)));
    /* Shift policy from backlog fill: <35% lossless, <70% shift 1, else shift 2. */
    assert(mel_shift_for_backlog(0,1000)==0&&mel_shift_for_backlog(349,1000)==0);
    assert(mel_shift_for_backlog(350,1000)==1&&mel_shift_for_backlog(699,1000)==1);
    assert(mel_shift_for_backlog(700,1000)==2&&mel_shift_for_backlog(1000,1000)==2);
    assert(mel_shift_for_backlog(5,0)==2);
    /* Overflow hysteresis: once a block is dropped, keep dropping until the ring drains below 50%. */
    assert(!mel_overflow_keeps_dropping(false,1000,1000)&&!mel_overflow_keeps_dropping(false,0,1000));
    assert(mel_overflow_keeps_dropping(true,1000,1000)&&mel_overflow_keeps_dropping(true,500,1000));
    assert(!mel_overflow_keeps_dropping(true,499,1000)&&!mel_overflow_keeps_dropping(true,0,1000));
    assert(mel_overflow_keeps_dropping(true,0,0));
    assert(mel_crc32(0,(const uint8_t*)"123456789",9)==0xcbf43926);
    crc=mel_crc32(0,(const uint8_t*)"1234",4);
    assert(mel_crc32(crc,(const uint8_t*)"56789",5)==0xcbf43926);
    block=(mel_block_t){.session=7,.offset=1600,.flags=1,.codec=1};
    assert(mel_packet(packet,sizeof(packet),&block,0x11223344)==32);
    assert(!memcmp(packet,"MEL1",4)&&packet[4]==0x44&&packet[8]==7&&packet[16]==0x40&&packet[17]==0x1f);
    block.flags=3;assert(!mel_packet(packet,sizeof(packet),&block,1));
    block.flags=1;block.frames=1;assert(!mel_packet(packet,sizeof(packet),&block,1));
    assert(!mel_encode(&block,q,0)&&!mel_encode(&block,q,9));
    uint8_t invalid[2]={0x80,0};assert(!mel_decode(decoded,sizeof(decoded),invalid,2,1,3));
    assert(!mel_end_precedes_data(true,1,3,true,1,3)); /* drain same-call tail first */
    assert(mel_end_precedes_data(true,1,3,true,2,3)); /* EOS1 before call2 data */
    assert(mel_end_precedes_data(true,1,3,false,0,0));
    assert(mel_end_precedes_data(true,1,3,true,1,4)); /* never mix peers */
    assert(!mel_end_precedes_data(false,1,3,true,2,3));
    printf("MEL1 Rice/raw lossless %u matrices, shift1/2 bounded %u, legacy bytes, golden, policy, overflow hysteresis, truncation, bounds, CRC, EOS controls PASS\n",tests,lossy);
    return 0;
}
