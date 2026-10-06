#ifndef AUDIO_REFERENCE_H
#define AUDIO_REFERENCE_H
#include "audio_flow.h"
static inline bool audio_reference_expired(int64_t started, bool stopped, int64_t now) {
    return started>0&&!stopped&&now-started>=120000000LL;
}
void audio_reference_start(uint32_t boot_id);
void audio_reference_submit(const audio_frame_t *);
void audio_reference_end(uint32_t session,uint32_t peer,uint32_t offset);
#endif
