#include "whisper_wire.h"
#include <string.h>
static void put16(uint8_t *p,uint16_t v) {p[0]=v;p[1]=v>>8;}
static void put32(uint8_t *p,uint32_t v) {for(unsigned i=0;i<4;++i)p[i]=v>>(8*i);}
bool mel_end_precedes_data(bool has_end,uint32_t es,uint32_t ep,bool has_data,uint32_t ds,uint32_t dp) {
    return has_end&&(!has_data||es!=ds||ep!=dp);
}
uint32_t mel_crc32(uint32_t previous,const uint8_t *data,size_t n) {
    uint32_t crc=~previous;
    while(n--) {crc^=*data++;for(unsigned j=0;j<8;++j)crc=(crc>>1)^((0u-(crc&1))&0xedb88320u);}
    return ~crc;
}
static int predict(const uint8_t *q,unsigned i,unsigned mode) {
    unsigned col=i%80;
    int left=col?q[i-1]:0, up=i>=80?q[i-80]:0, ul=i>=80&&col?q[i-81]:0;
    int plane=left+up-ul;
    if(mode==0)return left;
    if(mode==1)return up;
    if(mode==2)return plane<0?0:plane>255?255:plane;
    int low=left<up?left:up, high=left>up?left:up;
    return plane<low?low:plane>high?high:plane;
}
static unsigned zigzag(int r) {return r<0?(unsigned)(-2*r-1):(unsigned)(2*r);}
static void bits(uint8_t *data,size_t *cursor,unsigned v,unsigned count) {
    for(unsigned j=0;j<count;++j) {if(v&(1u<<j))data[*cursor/8]|=1u<<(*cursor%8);++*cursor;}
}
unsigned mel_shift_for_backlog(size_t used,size_t capacity) {
    if(used*100<capacity*MEL_SHIFT1_FILL_PCT)return 0;
    return used*100<capacity*MEL_SHIFT2_FILL_PCT?1:2;
}
bool mel_overflow_keeps_dropping(bool overflowing,size_t used,size_t capacity) {
    return overflowing&&used*100>=capacity*MEL_OVERFLOW_RESUME_FILL_PCT;
}
bool mel_encode(mel_block_t *block,const uint8_t *q,unsigned frames) {return mel_encode_shift(block,q,frames,0);}
bool mel_encode_shift(mel_block_t *block,const uint8_t *full,unsigned frames,unsigned shift) {
    if(!block||!full||!frames||frames>8||shift>MEL_MAX_SHIFT)return false;
    unsigned count=frames*80, best_mode=0,best_k=0; size_t best_bits=(size_t)-1;
    /* Round to nearest; top value may reach 2^(8-shift) and decodes clamped to 255. */
    uint8_t coarse[8*80];const uint8_t *q=full;
    if(shift) {for(unsigned i=0;i<count;++i)coarse[i]=(full[i]+(1u<<(shift-1)))>>shift;q=coarse;}
    for(unsigned mode=0;mode<4;++mode) {
        size_t lengths[8]={8,8,8,8,8,8,8,8};
        for(unsigned i=0;i<count;++i) {
            unsigned zz=zigzag((int)q[i]-predict(q,i,mode));
            for(unsigned k=0;k<8;++k) {unsigned quotient=zz>>k;lengths[k]+=quotient<15?quotient+1+k:23;}
        }
        for(unsigned k=0;k<8;++k) if(lengths[k]<best_bits) {best_bits=lengths[k];best_mode=mode;best_k=k;}
    }
    block->frames=frames;
    size_t encoded=(best_bits+7)/8;
    if(encoded>=count) {block->codec=1;block->length=count;memcpy(block->payload,full,count);return true;}
    memset(block->payload,0,encoded);block->payload[0]=best_mode|(best_k<<2)|(shift<<5);
    size_t cursor=8;
    for(unsigned i=0;i<count;++i) {
        unsigned zz=zigzag((int)q[i]-predict(q,i,best_mode)),quotient=zz>>best_k;
        unsigned unary=quotient<15?quotient:15;
        for(unsigned j=0;j<unary;++j)bits(block->payload,&cursor,1,1);
        if(quotient>=15)bits(block->payload,&cursor,q[i],8);
        else {bits(block->payload,&cursor,0,1);bits(block->payload,&cursor,zz&((1u<<best_k)-1),best_k);}
    }
    block->codec=3;block->length=encoded;return true;
}
typedef struct {const uint8_t *data;size_t bit,limit;} reader_t;
static bool readbits(reader_t *s,unsigned n,unsigned *value) {
    if(s->bit+n>s->limit)return false;
    *value=0;for(unsigned i=0;i<n;++i) {*value|=((s->data[s->bit/8]>>(s->bit%8))&1)<<i;++s->bit;}return true;
}
bool mel_decode(uint8_t *out,size_t capacity,const uint8_t *data,size_t bytes,unsigned frames,unsigned codec) {
    if(!out||!data||!frames||frames>8||capacity<frames*80||bytes>920)return false;
    unsigned count=frames*80;
    if(codec==1) {if(bytes!=count)return false;memcpy(out,data,count);return true;}
    if(codec!=3||!bytes||(data[0]&0x80))return false;
    unsigned mode=data[0]&3,k=(data[0]>>2)&7,shift=(data[0]>>5)&3;reader_t r={data,8,bytes*8};
    if(shift>MEL_MAX_SHIFT)return false;
    for(unsigned i=0;i<count;++i) {
        unsigned unary=0,one,value;
        while(unary<15) {if(!readbits(&r,1,&one))return false;if(!one)break;++unary;}
        if(unary==15) {if(!readbits(&r,8,&value))return false;out[i]=value;}
        else {
            if(!readbits(&r,k,&value))return false;
            unsigned zz=(unary<<k)|value;
            int residual=(zz&1)?-(int)((zz+1)/2):(int)(zz/2),q=predict(out,i,mode)+residual;
            if(q<0||q>255)return false;
            out[i]=q;
        }
    }
    if((r.bit+7)/8!=bytes)return false;
    while(r.bit<r.limit) {unsigned pad;if(!readbits(&r,1,&pad)||pad)return false;}
    if(shift)for(unsigned i=0;i<count;++i) {unsigned v=(unsigned)out[i]<<shift;out[i]=v>255?255:v;}
    return true;
}
size_t mel_packet(uint8_t *out,size_t cap,const mel_block_t *b,uint32_t boot_id) {
    if(!out||!b||cap<(size_t)32+b->length||b->length>920)return 0;
    bool control=b->flags==1||b->flags==2;
    if(control) {if(b->frames||b->length||b->codec!=1)return 0;}
    else if((b->flags!=0&&b->flags!=4)||!b->frames||b->frames>8||!b->length||
        (b->codec!=1&&b->codec!=3))return 0;
    memcpy(out,"MEL1",4);put32(out+4,boot_id);put32(out+8,b->session);put32(out+12,b->offset);
    put16(out+16,8000);put16(out+18,b->frames);put16(out+20,b->length);out[22]=b->codec;out[23]=80;
    put16(out+24,b->flags);put16(out+26,1);memcpy(out+32,b->payload,b->length);
    uint32_t crc=mel_crc32(0,out,28);crc=mel_crc32(crc,out+32,b->length);put32(out+28,crc);
    return 32+b->length;
}
