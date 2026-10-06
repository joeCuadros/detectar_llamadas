#include "sdkconfig.h"
#include "dsp_stage1.h"
#if CONFIG_AUDIO_DSP_STAGE1
#include "dsp_frontend.h"
#include "dsp_selftest.h"
#include "dsps_fft2r.h"
#include "esp_log.h"
#include "esp_timer.h"
#include "esp_heap_caps.h"
#include "esp_system.h"
#include "freertos/FreeRTOS.h"
#include "freertos/queue.h"
#include "freertos/task.h"
#include <stdlib.h>
#include <string.h>
#define DSP_QUEUE_DEPTH 6
#define DSP_STACK_BYTES 6144
#define DSP_PRIORITY 3
static const char *TAG="AUDIO_DSP";
typedef struct { audio_frame_t frame; uint32_t generation; } dsp_message_t;
typedef struct {
    dsp_frontend_t frontend;
    float fft_table[DSP_FFT];
    QueueHandle_t queue;
    TaskHandle_t task;
    uint32_t generation, compute_generation, dropped, stale, windows, resets, max_us, errors;
    uint64_t sum_us;
    dsp_features_t last;
    bool has_features;
} dsp_state_t;
static dsp_state_t *s_dsp;
static portMUX_TYPE s_lock=portMUX_INITIALIZER_UNLOCKED;
static int optimized_fft(float *data,void *context) {
    (void)context;
    esp_err_t result=dsps_fft2r_fc32(data,DSP_FFT);
    if(result==ESP_OK) result=dsps_bit_rev_fc32(data,DSP_FFT);
    return result;
}
static uint32_t clock_us(void *context) { (void)context; return (uint32_t)esp_timer_get_time(); }
static void feature(const dsp_features_t *f,void *context) {
    dsp_state_t *s=context;
    portENTER_CRITICAL(&s_lock);
    if(s->generation!=s->compute_generation) { portEXIT_CRITICAL(&s_lock); return; }
    ++s->windows; s->sum_us+=f->compute_us; if(f->compute_us>s->max_us) s->max_us=f->compute_us;
    s->last=*f; s->has_features=true; portEXIT_CRITICAL(&s_lock);
}
static void worker(void *arg) {
    dsp_state_t *s=arg;
    uint32_t current_generation=0;
    TickType_t last_log=xTaskGetTickCount();
    ESP_LOGI(TAG,"worker core=%d priority=%d independent queue=%d",xPortGetCoreID(),DSP_PRIORITY,DSP_QUEUE_DEPTH);
    for(;;) {
        dsp_message_t message;
        bool received=xQueueReceive(s->queue,&message,pdMS_TO_TICKS(100))==pdTRUE;
        portENTER_CRITICAL(&s_lock); uint32_t published_generation=s->generation; portEXIT_CRITICAL(&s_lock);
        bool current=dsp_frontend_accept_generation(&s->frontend,&current_generation,published_generation,
            received?message.generation:published_generation);
        if(received && !current) { portENTER_CRITICAL(&s_lock); ++s->stale; portEXIT_CRITICAL(&s_lock); }
        if(received && current) {
            s->compute_generation=published_generation;
            int result=dsp_frontend_push(&s->frontend,message.frame.session,message.frame.peer_epoch,
                message.frame.sample_offset,message.frame.pcm,message.frame.length,
                message.frame.flags==AUDIO_FLAG_EOS,feature,s);
            portENTER_CRITICAL(&s_lock);
            if(result<0) ++s->errors;
            s->resets=s->frontend.resets;
            portEXIT_CRITICAL(&s_lock);
        }
        if(xTaskGetTickCount()-last_log>=pdMS_TO_TICKS(5000)) {
            portENTER_CRITICAL(&s_lock);
            uint32_t windows=s->windows,drops=s->dropped,stale=s->stale,max_us=s->max_us,errors=s->errors,resets=s->frontend.resets;
            uint64_t sum_us=s->sum_us; dsp_features_t f=s->last; bool valid=s->has_features;
            portEXIT_CRITICAL(&s_lock);
            ESP_LOGI(TAG,"windows=%lu window_elapsed_us_mean=%lu window_elapsed_us_max=%lu queue=%u dropped=%lu stale=%lu resets=%lu errors=%lu heap=%lu largest=%lu stack_free_bytes=%lu",
                (unsigned long)windows,(unsigned long)(windows?sum_us/windows:0),(unsigned long)max_us,
                (unsigned)uxQueueMessagesWaiting(s->queue),(unsigned long)drops,(unsigned long)stale,(unsigned long)resets,(unsigned long)errors,
                (unsigned long)esp_get_free_heap_size(),(unsigned long)heap_caps_get_largest_free_block(MALLOC_CAP_8BIT),
                (unsigned long)uxTaskGetStackHighWaterMark(NULL));
            if(valid) ESP_LOGI(TAG,"retained last window session=%lu offset=%lu rms=%.5f logmel0=%.4f MFCC[0:2]=%.4f,%.4f,%.4f (acoustic features, not fraud labels)",
                (unsigned long)f.session,(unsigned long)f.sample_offset,f.rms,f.logmel[0],f.mfcc[0],f.mfcc[1],f.mfcc[2]);
            last_log=xTaskGetTickCount();
        }
    }
}
void dsp_stage1_start(void) {
    if(s_dsp) return;
    uint32_t heap_before=esp_get_free_heap_size();
    dsp_state_t *s=calloc(1,sizeof(*s));
    if(!s) { ESP_LOGE(TAG,"DSP disabled: state allocation failed; PCM unchanged"); return; }
    esp_err_t fft=dsps_fft2r_init_fc32(s->fft_table,DSP_FFT);
    dsp_test_errors_t errors;
    bool valid=fft==ESP_OK && dsp_frontend_init(&s->frontend,optimized_fft,NULL) && dsp_frontend_selftest(&s->frontend,&errors);
    if(!valid) {
        ESP_LOGE(TAG,"DSP disabled: optimized FFT/reference selftest failed (FFT=%s); PCM unchanged",esp_err_to_name(fft));
        dsps_fft2r_deinit_fc32(); free(s); return;
    }
    ESP_LOGI(TAG,"optimized ESP FFT selftest PASS fft_err=%.7g logmel_err=%.7g mfcc_err=%.7g",errors.fft_error,errors.logmel_error,errors.mfcc_error);
    s->frontend.clock_us=clock_us;
    s->queue=xQueueCreate(DSP_QUEUE_DEPTH,sizeof(dsp_message_t)); s->generation=1;
    if(!s->queue || xTaskCreatePinnedToCore(worker,"audio_dsp",DSP_STACK_BYTES,s,DSP_PRIORITY,&s->task,1)!=pdPASS) {
        if(s->queue) vQueueDelete(s->queue);
        dsps_fft2r_deinit_fc32(); free(s); ESP_LOGE(TAG,"DSP disabled: task/queue allocation failed; PCM unchanged"); return;
    }
    s_dsp=s;
    ESP_LOGI(TAG,"enabled contract=stage1-v1 frontend=%u state=%u queue_payload=%u task_stack=%u FFTrev/table init-only; PCM/SPP unchanged",
        (unsigned)sizeof(dsp_frontend_t),(unsigned)sizeof(*s),(unsigned)(DSP_QUEUE_DEPTH*sizeof(dsp_message_t)),DSP_STACK_BYTES);
    ESP_LOGI(TAG,"init heap_delta=%lu heap=%lu largest=%lu before BT startup",
        (unsigned long)(heap_before-esp_get_free_heap_size()),(unsigned long)esp_get_free_heap_size(),
        (unsigned long)heap_caps_get_largest_free_block(MALLOC_CAP_8BIT));
}
void dsp_stage1_invalidate(void) {
    dsp_state_t *s=s_dsp; if(!s) return;
    portENTER_CRITICAL(&s_lock); ++s->generation; portEXIT_CRITICAL(&s_lock);
}
void dsp_stage1_submit(const audio_frame_t *frame) {
    dsp_state_t *s=s_dsp; if(!s || frame->flags==AUDIO_FLAG_HEARTBEAT) return;
    dsp_message_t message; message.frame=*frame;
    portENTER_CRITICAL(&s_lock); message.generation=s->generation; portEXIT_CRITICAL(&s_lock);
    if(xQueueSend(s->queue,&message,0)!=pdTRUE) {
        portENTER_CRITICAL(&s_lock); ++s->dropped; ++s->generation; portEXIT_CRITICAL(&s_lock);
    }
}
#else
void dsp_stage1_start(void) {}
void dsp_stage1_submit(const audio_frame_t *frame) { (void)frame; }
void dsp_stage1_invalidate(void) {}
#endif
