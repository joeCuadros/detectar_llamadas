#include "sdkconfig.h"
#include "audio_reference.h"
#if CONFIG_AUDIO_USB_REFERENCE
#if CONFIG_ESP_CONSOLE_UART_BAUDRATE != 921600
#error "AUDIO_USB_REFERENCE requires console UART baud921600 in isolated diagnostic sdkconfig"
#endif
#include "freertos/FreeRTOS.h"
#include "freertos/queue.h"
#include "freertos/task.h"
#include "esp_timer.h"
#include "esp_log.h"
#include "whisper_wire.h"
#include <stdio.h>
#include <string.h>
#include <stdlib.h>
#define DEPTH 8
#define HEADER 32
/* UART owns output; source worker never formats, CRCs, or waits on stdout. */
typedef struct {uint32_t session,peer,offset;uint16_t kind;} control_t;
typedef struct {QueueHandle_t data,control;uint32_t boot,drops,control_drops,seq,last_session,last_peer,last_offset;int64_t started;bool stopped;} state_t;
static state_t *s;
static portMUX_TYPE lock=portMUX_INITIALIZER_UNLOCKED;
static state_t *state_get(void){portENTER_CRITICAL(&lock);state_t *r=s;portEXIT_CRITICAL(&lock);return r;}
static void expire(state_t *r,int64_t now){
    control_t c={0};bool ended=false;
    portENTER_CRITICAL(&lock);
    if(audio_reference_expired(r->started,r->stopped,now)){r->stopped=true;ended=true;c=(control_t){r->last_session,r->last_peer,r->last_offset,2};}
    portEXIT_CRITICAL(&lock);
    if(ended&&xQueueSend(r->control,&c,0)!=pdTRUE){portENTER_CRITICAL(&lock);++r->control_drops;portEXIT_CRITICAL(&lock);}
}
static void put32(uint8_t *p,uint32_t n){for(unsigned i=0;i<4;i++)p[i]=n>>(8*i);}
static void put16(uint8_t *p,uint16_t n){p[0]=n;p[1]=n>>8;}
static void output(state_t *r,uint32_t session,uint32_t peer,uint32_t offset,uint16_t kind,const uint8_t *pcm,uint16_t bytes){
    uint8_t binary[HEADER+480+4];char line[2*sizeof(binary)+8];
    memcpy(binary,"REF1",4);put32(binary+4,r->boot);put32(binary+8,session);put32(binary+12,peer);put32(binary+16,offset);
    put16(binary+20,bytes);put16(binary+22,kind);
    portENTER_CRITICAL(&lock);uint32_t drops=r->drops;portEXIT_CRITICAL(&lock);
    put32(binary+24,drops);put32(binary+28,r->seq++);
    if(bytes)memcpy(binary+32,pcm,bytes);
    put32(binary+32+bytes,mel_crc32(0,binary,32+bytes));
    memcpy(line,"@REF1 ",6);const char hex[]="0123456789abcdef";
    for(unsigned i=0;i<36u+bytes;i++){line[6+i*2]=hex[binary[i]>>4];line[7+i*2]=hex[binary[i]&15];}
    size_t length=6+2*(36+bytes);line[length++]='\n';
    flockfile(stdout);fwrite(line,1,length,stdout);fflush(stdout);funlockfile(stdout);
}
static void worker(void *arg){
    state_t *r=arg;output(r,0,0,0,3,NULL,0);TickType_t log=xTaskGetTickCount();
    for(;;){
        expire(r,esp_timer_get_time()); /* cap expires even if the caller goes idle */
        audio_frame_t f={0};control_t c={0};bool hc=xQueuePeek(r->control,&c,0)==pdTRUE,hd=xQueuePeek(r->data,&f,0)==pdTRUE;
        if(mel_end_precedes_data(hc,c.session,c.peer,hd,f.session,f.peer_epoch)){xQueueReceive(r->control,&c,0);output(r,c.session,c.peer,c.offset,c.kind,NULL,0);}
        else if(xQueueReceive(r->data,&f,pdMS_TO_TICKS(20))==pdTRUE)output(r,f.session,f.peer_epoch,f.sample_offset,0,f.pcm,f.length);
        if(xTaskGetTickCount()-log>=pdMS_TO_TICKS(5000)){
            portENTER_CRITICAL(&lock);uint32_t drops=r->drops,cd=r->control_drops;bool stopped=r->stopped;portEXIT_CRITICAL(&lock);
            ESP_LOGI("AUDIO_REFERENCE","queue=%u dropped_samples=%lu control_drops=%lu stopped=%d stack=%lu",(unsigned)uxQueueMessagesWaiting(r->data),(unsigned long)drops,(unsigned long)cd,stopped,(unsigned long)uxTaskGetStackHighWaterMark(NULL));log=xTaskGetTickCount();
        }
    }
}
void audio_reference_start(uint32_t boot){
    if(state_get())return;
    state_t *r=calloc(1,sizeof(*r));if(!r)return;r->boot=boot;
    r->data=xQueueCreate(DEPTH,sizeof(audio_frame_t));r->control=xQueueCreate(4,sizeof(control_t));
    if(!r->data||!r->control)goto fail;
    if(xTaskCreatePinnedToCore(worker,"usb_reference",4096,r,1,NULL,1)!=pdPASS)goto fail;
    portENTER_CRITICAL(&lock);s=r;portEXIT_CRITICAL(&lock);
    ESP_LOGW("AUDIO_REFERENCE","LOCAL PCM diagnostics armed120s from first sample, UART921600; no extra SPP PCM");return;
fail:
    if(r->data)vQueueDelete(r->data);
    if(r->control)vQueueDelete(r->control);
    free(r);
}
void audio_reference_submit(const audio_frame_t *f){
    state_t *r=state_get();if(!r)return;int64_t now=esp_timer_get_time();
    portENTER_CRITICAL(&lock);if(!r->started)r->started=now;portEXIT_CRITICAL(&lock);
    expire(r,now);
    portENTER_CRITICAL(&lock);bool stopped=r->stopped;portEXIT_CRITICAL(&lock);
    if(stopped)return;
    if(xQueueSend(r->data,f,0)!=pdTRUE){portENTER_CRITICAL(&lock);r->drops+=f->length/2;portEXIT_CRITICAL(&lock);}
    portENTER_CRITICAL(&lock);r->last_session=f->session;r->last_peer=f->peer_epoch;r->last_offset=f->sample_offset+f->length/2;portEXIT_CRITICAL(&lock);
}
void audio_reference_end(uint32_t session,uint32_t peer,uint32_t offset){
    state_t *r=state_get();if(!r)return;control_t c={session,peer,offset,1};
    if(xQueueSend(r->control,&c,0)!=pdTRUE){portENTER_CRITICAL(&lock);++r->control_drops;portEXIT_CRITICAL(&lock);}
}
#else
void audio_reference_start(uint32_t b){(void)b;}
void audio_reference_submit(const audio_frame_t *f){(void)f;}
void audio_reference_end(uint32_t a,uint32_t b,uint32_t c){(void)a;(void)b;(void)c;}
#endif
