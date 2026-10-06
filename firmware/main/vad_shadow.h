#ifndef VAD_SHADOW_H
#define VAD_SHADOW_H
#include "audio_flow.h"
#include "vad_wire.h"
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
bool vad_shadow_start(TaskHandle_t owner);
void vad_shadow_submit(const audio_frame_t *);
void vad_shadow_end(uint32_t session,uint32_t peer,uint32_t offset);
void vad_shadow_invalidate(void);
bool vad_shadow_receive(vad_block_t *);
#endif
