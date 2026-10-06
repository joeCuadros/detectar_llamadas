#ifndef VAD_WIRE_H
#define VAD_WIRE_H
#include <stdbool.h>
#include <stdint.h>
#include <stddef.h>
#define VAD_HEADER_BYTES 32
#define VAD_MAX_SAMPLES 240
#define VAD_MAX_PAYLOAD 124
#define VAD_FLAG_EOS 1
#define VAD_FLAG_HEARTBEAT 2
/* Lossy waveform for VAD ONLY. MEL1 ASR features never derive from this codec. */
typedef struct {
    uint32_t session, peer_epoch, offset;
    uint16_t samples, length, flags;
    uint8_t payload[VAD_MAX_PAYLOAD];
} vad_block_t;
bool vad_ima_encode(vad_block_t *, const uint8_t *pcm_le, unsigned samples, unsigned *index);
bool vad_ima_decode(int16_t *, size_t capacity, const uint8_t *, size_t bytes, unsigned samples);
size_t vad_packet(uint8_t *, size_t, const vad_block_t *, uint32_t boot);
/* Fairness at packet boundaries only; no partial-flight interleaving. */
static inline bool vad_schedule_shadow(bool mel_ready, bool vad_ready, unsigned mel_burst) {
    return vad_ready && (!mel_ready || mel_burst >= 2);
}
#endif
