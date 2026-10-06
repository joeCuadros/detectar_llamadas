#include "sdkconfig.h"
#include "vad_shadow.h"
#if CONFIG_AUDIO_VAD_SHADOW
#include "whisper_wire.h"
#include "freertos/queue.h"
#include "esp_log.h"
#include <stdlib.h>
/* Shadow backpressure is deliberately lossy: never blocks MEL DSP/raw owner.
 * Offset gaps become UNKNOWN on mobile, never synthesized silence. */
#define RAW_DEPTH 8
#define WIRE_DEPTH 24
#define END_DEPTH 4
/* Includes worker-local PCM/packet scratch plus ESP_LOGI formatting. The former
 * 3072-byte stack overflowed during idle telemetry on the classic ESP32. */
#define WORKER_STACK_BYTES 6144
typedef struct {uint32_t generation; audio_frame_t frame;} raw_item_t;
typedef struct {uint32_t generation; vad_block_t block;} wire_item_t;
typedef struct {
    QueueHandle_t raw,end,wire,wire_end;
    TaskHandle_t owner;
    uint32_t generation,dropped_raw,dropped_wire,dropped_end,encoded,end_queued,end_processed,end_published,invalidations;
} state_t;
static state_t *s_state;
static portMUX_TYPE s_lock=portMUX_INITIALIZER_UNLOCKED;
static state_t *state_get(void){portENTER_CRITICAL(&s_lock);state_t *s=s_state;portEXIT_CRITICAL(&s_lock);return s;}
static uint32_t generation(state_t *s){portENTER_CRITICAL(&s_lock);uint32_t n=s->generation;portEXIT_CRITICAL(&s_lock);return n;}
static void drop(uint32_t *n){portENTER_CRITICAL(&s_lock);++*n;portEXIT_CRITICAL(&s_lock);}
static void worker(void *arg){
    state_t *s=arg;unsigned index=0;uint32_t seen=0,session=0,peer=0,offset=0;bool active=false;
    TickType_t logged=xTaskGetTickCount();
    for(;;){
        uint32_t gen=generation(s);if(gen!=seen){seen=gen;active=false;index=0;}
        raw_item_t end={0},raw={0};
        bool he=xQueuePeek(s->end,&end,0)==pdTRUE,hr=xQueuePeek(s->raw,&raw,0)==pdTRUE;
        if(he&&end.generation!=gen){xQueueReceive(s->end,&end,0);continue;}
        if(hr&&raw.generation!=gen){xQueueReceive(s->raw,&raw,0);continue;}
        if(mel_end_precedes_data(he,end.frame.session,end.frame.peer_epoch,hr,raw.frame.session,raw.frame.peer_epoch)){
            xQueueReceive(s->end,&end,0);++s->end_processed;
            wire_item_t wire={.generation=gen,.block={.session=end.frame.session,.peer_epoch=end.frame.peer_epoch,
                .offset=end.frame.sample_offset,.flags=VAD_FLAG_EOS}};
            if(xQueueSend(s->wire_end,&wire,0)!=pdTRUE)drop(&s->dropped_end);
            else {++s->end_published;xTaskNotifyGive(s->owner);}
            if(active&&session==end.frame.session&&peer==end.frame.peer_epoch){active=false;index=0;}
        }else if(xQueueReceive(s->raw,&raw,pdMS_TO_TICKS(10))==pdTRUE){
            if(raw.generation!=generation(s))continue;
            /* Coalesce only contiguous actual source, bounded30ms. No invented tail. */
            TickType_t started=xTaskGetTickCount();raw_item_t next;
            while(raw.frame.length<AUDIO_FRAME_BYTES){
                TickType_t elapsed=xTaskGetTickCount()-started;
                if(elapsed>=pdMS_TO_TICKS(30)||xQueuePeek(s->raw,&next,pdMS_TO_TICKS(30)-elapsed)!=pdTRUE)break;
                if(next.generation!=raw.generation||!audio_frame_append(&raw.frame,&next.frame))break;
                xQueueReceive(s->raw,&next,0);
            }
            if(!active||session!=raw.frame.session||peer!=raw.frame.peer_epoch||offset!=raw.frame.sample_offset)index=0;
            session=raw.frame.session;peer=raw.frame.peer_epoch;offset=raw.frame.sample_offset+raw.frame.length/2;active=true;
            wire_item_t wire={.generation=raw.generation,.block={.session=session,.peer_epoch=peer,.offset=raw.frame.sample_offset}};
            if(!vad_ima_encode(&wire.block,raw.frame.pcm,raw.frame.length/2,&index))drop(&s->dropped_wire);
            else if(xQueueSend(s->wire,&wire,0)!=pdTRUE)drop(&s->dropped_wire);
            else {++s->encoded;xTaskNotifyGive(s->owner);}
        }
        if(xTaskGetTickCount()-logged>=pdMS_TO_TICKS(5000)){
            portENTER_CRITICAL(&s_lock);uint32_t rd=s->dropped_raw,wd=s->dropped_wire,ed=s->dropped_end,eq=s->end_queued,iv=s->invalidations;portEXIT_CRITICAL(&s_lock);
            ESP_LOGI("VAD_SHADOW","IMA blocks=%lu dropped_raw=%lu dropped_wire=%lu EOSdrops=%lu EOSqueued=%lu EOSprocessed=%lu EOSpublished=%lu invalidations=%lu rawq=%u wireq=%u stack_min_bytes=%u (loss=UNKNOWN, ASR MEL unchanged)",
                (unsigned long)s->encoded,(unsigned long)rd,(unsigned long)wd,(unsigned long)ed,
                (unsigned long)eq,(unsigned long)s->end_processed,(unsigned long)s->end_published,(unsigned long)iv,
                (unsigned)uxQueueMessagesWaiting(s->raw),(unsigned)uxQueueMessagesWaiting(s->wire),
                (unsigned)uxTaskGetStackHighWaterMark(NULL));logged=xTaskGetTickCount();
        }
    }
}
bool vad_shadow_start(TaskHandle_t owner){
    if(state_get())return true;
    state_t *s=calloc(1,sizeof(*s));if(!s)return false;s->owner=owner;
    s->raw=xQueueCreate(RAW_DEPTH,sizeof(raw_item_t));s->end=xQueueCreate(END_DEPTH,sizeof(raw_item_t));
    s->wire=xQueueCreate(WIRE_DEPTH,sizeof(wire_item_t));s->wire_end=xQueueCreate(END_DEPTH,sizeof(wire_item_t));
    if(!s->raw||!s->end||!s->wire||!s->wire_end||xTaskCreatePinnedToCore(worker,"vad_shadow",WORKER_STACK_BYTES,s,2,NULL,1)!=pdPASS){
        if(s->raw)vQueueDelete(s->raw);
        if(s->end)vQueueDelete(s->end);
        if(s->wire)vQueueDelete(s->wire);
        if(s->wire_end)vQueueDelete(s->wire_end);
        free(s);return false;
    }
    portENTER_CRITICAL(&s_lock);s_state=s;portEXIT_CRITICAL(&s_lock);
    ESP_LOGI("VAD_SHADOW","enabled: bounded copied PCM -> IMA8k VAD1; task priority2 core1; allocations~%u bytes, NEVER ASR waveform",
        (unsigned)(sizeof(*s)+(RAW_DEPTH+END_DEPTH)*sizeof(raw_item_t)+(WIRE_DEPTH+END_DEPTH)*sizeof(wire_item_t)+WORKER_STACK_BYTES));return true;
}
void vad_shadow_submit(const audio_frame_t *f){
    state_t *s=state_get();if(!s||!f||f->flags||!f->length||f->length%2||f->length>AUDIO_FRAME_BYTES)return;
    raw_item_t item={.generation=generation(s),.frame=*f};if(xQueueSend(s->raw,&item,0)!=pdTRUE)drop(&s->dropped_raw);
}
void vad_shadow_end(uint32_t session,uint32_t peer,uint32_t offset){
    state_t *s=state_get();if(!s)return;
    raw_item_t item={.generation=generation(s),.frame={.session=session,.peer_epoch=peer,.sample_offset=offset,.flags=AUDIO_FLAG_EOS}};
    if(xQueueSend(s->end,&item,0)!=pdTRUE)drop(&s->dropped_end);
    else drop(&s->end_queued);
}
void vad_shadow_invalidate(void){state_t *s=state_get();if(!s)return;portENTER_CRITICAL(&s_lock);++s->generation;++s->invalidations;portEXIT_CRITICAL(&s_lock);}
bool vad_shadow_receive(vad_block_t *out){
    state_t *s=state_get();if(!s)return false;
    for(;;){
        uint32_t gen=generation(s);wire_item_t end={0},data={0};
        bool he=xQueuePeek(s->wire_end,&end,0)==pdTRUE,hd=xQueuePeek(s->wire,&data,0)==pdTRUE;
        if(he&&end.generation!=gen){xQueueReceive(s->wire_end,&end,0);continue;}
        if(hd&&data.generation!=gen){xQueueReceive(s->wire,&data,0);continue;}
        QueueHandle_t queue=mel_end_precedes_data(he,end.block.session,end.block.peer_epoch,hd,data.block.session,data.block.peer_epoch)?s->wire_end:s->wire;
        wire_item_t item;if(xQueueReceive(queue,&item,0)!=pdTRUE)return false;
        if(item.generation!=generation(s))continue;
        *out=item.block;return true;
    }
}
#else
bool vad_shadow_start(TaskHandle_t owner){(void)owner;return false;}
void vad_shadow_submit(const audio_frame_t *f){(void)f;}
void vad_shadow_end(uint32_t s,uint32_t p,uint32_t o){(void)s;(void)p;(void)o;}
void vad_shadow_invalidate(void){}
bool vad_shadow_receive(vad_block_t *b){(void)b;return false;}
#endif
