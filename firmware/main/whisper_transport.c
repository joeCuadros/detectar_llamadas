#include "sdkconfig.h"
#include "whisper_transport.h"
#include "audio_reference.h"
#include "vad_shadow.h"
#if CONFIG_AUDIO_WHISPER_FEATURES
#include "whisper_frontend.h"
#include "whisper_selftest.h"
#include "dsps_fft2r.h"
#include "esp_timer.h"
#include "esp_log.h"
#include "esp_system.h"
#include "esp_heap_caps.h"
#include <stdlib.h>
#include <string.h>
/* Data capacity is640ms, covering observed560ms flight pauses, not an attempt
 * to conceal sustained throughput loss.
 * EOS has separate reserved slots and is ordered after its queued session tail. */
#define FEATURE_QUEUE_DEPTH 8
#define END_QUEUE_DEPTH 4
typedef struct {uint32_t session,peer_epoch,offset;} end_t;
typedef struct {
    whisper_frontend_t frontend;
    float twiddle[WHISPER_FFT];
    uint8_t q[8*80];
    mel_block_t partial;
    QueueHandle_t raw,data,source_end,wire_end;
    TaskHandle_t owner;
    uint32_t generation,seen_generation,dropped,errors,frames,max_us,codec_blocks,codec_max_us,end_dropped,end_queued,end_processed,end_published,invalidations;
    uint64_t sum_us;
    uint64_t codec_sum_us;
    TickType_t partial_started;
    bool start;
} state_t;
static state_t *s_state;
static portMUX_TYPE s_lock=portMUX_INITIALIZER_UNLOCKED;
static const char *TAG="WHISPER_FEATURE";
static state_t *state_get(void) {
    portENTER_CRITICAL(&s_lock);state_t *s=s_state;portEXIT_CRITICAL(&s_lock);return s;
}
static int fft(float *data,void *context) {
    (void)context;
    esp_err_t r=dsps_fft2r_fc32(data,1024);
    if(r==ESP_OK)r=dsps_bit_rev_fc32(data,1024);
    return r;
}
static uint32_t clock_us(void *context) {(void)context;return (uint32_t)esp_timer_get_time();}
static void publish(state_t *s) {
    if(!s->partial.frames)return;
    uint32_t before=(uint32_t)esp_timer_get_time();
    bool encoded=mel_encode(&s->partial,s->q,s->partial.frames);
    uint32_t elapsed=(uint32_t)esp_timer_get_time()-before;
    ++s->codec_blocks;s->codec_sum_us+=elapsed;if(elapsed>s->codec_max_us)s->codec_max_us=elapsed;
    if(!encoded) {++s->errors;s->start=true;}
    else if(xQueueSend(s->data,&s->partial,0)!=pdTRUE) {s->dropped+=s->partial.frames;s->start=true;}
    else {s->start=false;xTaskNotifyGive(s->owner);}
    s->partial.frames=0;
}
static void feature(const whisper_features_t *f,void *context) {
    state_t *s=context;
    if(f->segment_start&&s->partial.frames)publish(s);
    if(!s->partial.frames) {
        s->partial_started=xTaskGetTickCount();
        s->partial.session=f->session;s->partial.peer_epoch=f->peer_epoch;s->partial.offset=f->sample_offset;
        s->partial.flags=f->segment_start||s->start?MEL_FLAG_SEGMENT_START:0;
    }
    memcpy(s->q+80*s->partial.frames,f->q,80);
    ++s->partial.frames;++s->frames;
    s->sum_us+=f->wall_us;if(f->wall_us>s->max_us)s->max_us=f->wall_us;
    if(s->partial.frames==8)publish(s);
}
static void flush_end(state_t *s,const end_t *end) {
    ++s->end_processed;
    audio_reference_end(end->session,end->peer_epoch,end->offset);
    vad_shadow_end(end->session,end->peer_epoch,end->offset);
    /* Old completion cannot flush samples from a new peer/session. */
    if(s->frontend.active&&(s->frontend.session!=end->session||s->frontend.peer_epoch!=end->peer_epoch))return;
    if(whisper_frontend_flush(&s->frontend,end->session,end->peer_epoch,end->offset,feature,s)<0)++s->errors;
    publish(s);
    if(xQueueSend(s->wire_end,end,0)!=pdTRUE) {++s->errors;ESP_LOGW(TAG,"Reserved EOS slots exhausted: ASR inactivity fallback required");}
    else ++s->end_published;
    xTaskNotifyGive(s->owner);s->start=true;
}
static void worker(void *arg) {
    state_t *s=arg; TickType_t log=xTaskGetTickCount();
    ESP_LOGI(TAG,"worker core=%d priority=3 raw sole consumer; Slaney80/FFT400/HOP160 q8; MEL1 original; PCM1 off; optional VAD1 shadow independent",xPortGetCoreID());
    for(;;) {
        portENTER_CRITICAL(&s_lock);uint32_t generation=s->generation;portEXIT_CRITICAL(&s_lock);
        if(generation!=s->seen_generation) {
            s->partial.frames=0;s->start=true;whisper_frontend_reset(&s->frontend);s->seen_generation=generation;
        }
        end_t end={0};audio_frame_t frame={0};
        bool has_end=xQueuePeek(s->source_end,&end,0)==pdTRUE;
        bool has_raw=xQueuePeek(s->raw,&frame,0)==pdTRUE;
        if(mel_end_precedes_data(has_end,end.session,end.peer_epoch,has_raw,frame.session,frame.peer_epoch)) {
            xQueueReceive(s->source_end,&end,0);flush_end(s,&end);
        } else if(xQueueReceive(s->raw,&frame,pdMS_TO_TICKS(10))==pdTRUE) {
            audio_reference_submit(&frame); /* exact source before frontend/resampling */
            vad_shadow_submit(&frame); /* nonblocking shadow; never changes ASR source */
            if(whisper_frontend_push(&s->frontend,frame.session,frame.peer_epoch,frame.sample_offset,
                frame.pcm,frame.length,feature,s)<0) {++s->errors;whisper_frontend_reset(&s->frontend);s->start=true;}
        }
        /* Timeout flush is framing latency only, not EOS. Never pad waveform
         * here; partial blocks stay independent and keep exact source offsets. */
        if(s->partial.frames&&xTaskGetTickCount()-s->partial_started>=pdMS_TO_TICKS(80))publish(s);
        if(xTaskGetTickCount()-log>=pdMS_TO_TICKS(5000)) {
            portENTER_CRITICAL(&s_lock);uint32_t end_dropped=s->end_dropped,end_queued=s->end_queued,invalidations=s->invalidations;portEXIT_CRITICAL(&s_lock);
            ESP_LOGI(TAG,"frames=%lu wall_us_mean=%lu wall_us_max=%lu rawq=%u featureq=%u dropped_frames=%lu errors=%lu resets=%lu clipped=%lu heap=%lu largest=%lu stack=%lu",
                (unsigned long)s->frames,(unsigned long)(s->frames?s->sum_us/s->frames:0),(unsigned long)s->max_us,
                (unsigned)uxQueueMessagesWaiting(s->raw),(unsigned)uxQueueMessagesWaiting(s->data),(unsigned long)s->dropped,
                (unsigned long)s->errors,(unsigned long)s->frontend.resets,(unsigned long)s->frontend.clipped,
                (unsigned long)esp_get_free_heap_size(),(unsigned long)heap_caps_get_largest_free_block(MALLOC_CAP_8BIT),
                (unsigned long)uxTaskGetStackHighWaterMark(NULL));log=xTaskGetTickCount();
            ESP_LOGI(TAG,"codec_blocks=%lu codec_wall_us_mean=%lu codec_wall_us_max=%lu reserved_sourceEOS=%u reserved_wireEOS=%u sourceEOS_drops=%lu EOSqueued=%lu EOSprocessed=%lu EOSpublished=%lu invalidations=%lu",
                (unsigned long)s->codec_blocks,(unsigned long)(s->codec_blocks?s->codec_sum_us/s->codec_blocks:0),
                (unsigned long)s->codec_max_us,(unsigned)uxQueueMessagesWaiting(s->source_end),
                (unsigned)uxQueueMessagesWaiting(s->wire_end),(unsigned long)end_dropped,(unsigned long)end_queued,(unsigned long)s->end_processed,
                (unsigned long)s->end_published,(unsigned long)invalidations);
        }
    }
}
bool whisper_transport_start(QueueHandle_t raw,TaskHandle_t owner,uint32_t boot_id) {
    if(state_get())return true;
    state_t *s=calloc(1,sizeof(*s));if(!s)return false;
    esp_err_t r=dsps_fft2r_init_fc32(s->twiddle,1024);whisper_test_errors_t errors;
    if(r!=ESP_OK||!whisper_frontend_init(&s->frontend,fft,NULL)||!whisper_frontend_selftest(&s->frontend,&errors)) {
        ESP_LOGE(TAG,"FEATURE MODE DISABLED: optimized FFT400 selftest failed, PCM fallback only after explicit reboot/config change");
        dsps_fft2r_deinit_fc32();free(s);return false;
    }
    ESP_LOGI(TAG,"optimized Bluestein400/ESP-FFT1024 selftest PASS FFTerr=%.7g melerr=%.7g",errors.fft_error,errors.logmel_error);
    s->frontend.clock_us=clock_us;
    s->raw=raw;s->owner=owner;s->start=true;
    s->data=xQueueCreate(FEATURE_QUEUE_DEPTH,sizeof(mel_block_t));
    s->source_end=xQueueCreate(END_QUEUE_DEPTH,sizeof(end_t));s->wire_end=xQueueCreate(END_QUEUE_DEPTH,sizeof(end_t));
    if(!s->data||!s->source_end||!s->wire_end)goto fail;
    if(xTaskCreatePinnedToCore(worker,"whisper_front",8192,s,3,NULL,1)!=pdPASS)goto fail;
    /* Publish fully initialized immortal resources only AFTER successful task
     * creation. Owner cannot observe a pointer freed on startup failure. */
    portENTER_CRITICAL(&s_lock);s_state=s;portEXIT_CRITICAL(&s_lock);
    audio_reference_start(boot_id);
    #if CONFIG_AUDIO_VAD_SHADOW
    if(!vad_shadow_start(owner))ESP_LOGW(TAG,"VAD1 shadow disabled: allocation/task startup failure; MEL1 remains unchanged" );
#endif
    ESP_LOGI(TAG,"state=%u dataqueue=%u reservedEOS=%u stack=8192 heap=%lu largest=%lu before BT",
        (unsigned)sizeof(*s),(unsigned)(FEATURE_QUEUE_DEPTH*sizeof(mel_block_t)),(unsigned)(2*END_QUEUE_DEPTH*sizeof(end_t)),
        (unsigned long)esp_get_free_heap_size(),(unsigned long)heap_caps_get_largest_free_block(MALLOC_CAP_8BIT));
    return true;
fail:
    if(s->data)vQueueDelete(s->data);
    if(s->source_end)vQueueDelete(s->source_end);
    if(s->wire_end)vQueueDelete(s->wire_end);
    dsps_fft2r_deinit_fc32();free(s);return false;
}
bool whisper_transport_enabled(void) {return state_get()!=NULL;}
bool whisper_transport_end(const audio_frame_t *frame) {
    state_t *s=state_get();if(!s)return false;
    end_t end={frame->session,frame->peer_epoch,frame->sample_offset};
    bool queued=xQueueSend(s->source_end,&end,0)==pdTRUE;
    portENTER_CRITICAL(&s_lock);
    if(queued)++s->end_queued;else ++s->end_dropped;
    portEXIT_CRITICAL(&s_lock);
    return queued;
}
bool whisper_transport_receive(mel_block_t *block,TickType_t wait) {
    state_t *s=state_get();if(!s)return false;
    end_t end={0};mel_block_t next={0};
    bool has_end=xQueuePeek(s->wire_end,&end,0)==pdTRUE;
    bool has_data=xQueuePeek(s->data,&next,0)==pdTRUE;
    if(mel_end_precedes_data(has_end,end.session,end.peer_epoch,has_data,next.session,next.peer_epoch)) {
        xQueueReceive(s->wire_end,&end,0);memset(block,0,sizeof(*block));
        block->session=end.session;block->peer_epoch=end.peer_epoch;block->offset=end.offset;
        block->flags=MEL_FLAG_EOS;block->codec=1;return true;
    }
    return xQueueReceive(s->data,block,wait)==pdTRUE;
}
void whisper_transport_invalidate(void) {
    state_t *s=state_get();if(!s)return;
    portENTER_CRITICAL(&s_lock);++s->generation;++s->invalidations;portEXIT_CRITICAL(&s_lock);
    vad_shadow_invalidate();
}
#else
bool whisper_transport_start(QueueHandle_t raw,TaskHandle_t owner,uint32_t boot_id) {(void)raw;(void)owner;(void)boot_id;return false;}
bool whisper_transport_enabled(void) {return false;}
bool whisper_transport_end(const audio_frame_t *f) {(void)f;return false;}
bool whisper_transport_receive(mel_block_t *b,TickType_t wait) {(void)b;(void)wait;return false;}
void whisper_transport_invalidate(void) {}
#endif
