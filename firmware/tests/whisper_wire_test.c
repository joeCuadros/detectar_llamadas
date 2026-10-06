#include "whisper_wire.h"
#include <assert.h>
#include <stdio.h>
#include <string.h>
int main(void) {
    uint8_t q[640],decoded[640],packet[952];mel_block_t block={.session=7,.offset=1600};
    uint32_t random=0x92da81;
    unsigned tests=0;
    for(unsigned frames=1;frames<=8;++frames)for(unsigned kind=0;kind<22;++kind) {
        for(unsigned i=0;i<frames*80;++i) {
            random=random*1664525u+1013904223u;
            q[i]=kind==0?0:kind==1?255:kind==2?(i%80)*3:kind==3?(i/80)*17:(uint8_t)(random>>24);
        }
        assert(mel_encode(&block,q,frames));
        assert(block.length<=frames*80);
        assert(mel_decode(decoded,sizeof(decoded),block.payload,block.length,frames,block.codec));
        assert(!memcmp(q,decoded,frames*80));++tests;
        if(block.length>1)assert(!mel_decode(decoded,sizeof(decoded),block.payload,block.length-1,frames,block.codec));
    }
    assert(mel_crc32(0,(const uint8_t*)"123456789",9)==0xcbf43926);
    uint32_t crc=mel_crc32(0,(const uint8_t*)"1234",4);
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
    printf("MEL1 Rice/raw lossless %u matrices, truncation, bounds, CRC, EOS controls PASS\n",tests);
    return 0;
}
