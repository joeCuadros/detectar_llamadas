#ifndef WHISPER_TRANSPORT_H
#define WHISPER_TRANSPORT_H
#include "audio_flow.h"
#include "whisper_wire.h"
#include "freertos/FreeRTOS.h"
#include "freertos/queue.h"
#include "freertos/task.h"
bool whisper_transport_start(QueueHandle_t raw_queue, TaskHandle_t owner, uint32_t boot_id);
bool whisper_transport_enabled(void);
bool whisper_transport_end(const audio_frame_t *end);
bool whisper_transport_receive(mel_block_t *block, TickType_t wait);
void whisper_transport_invalidate(void);
#endif
