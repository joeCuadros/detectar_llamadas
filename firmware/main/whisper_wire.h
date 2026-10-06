#ifndef WHISPER_WIRE_H
#define WHISPER_WIRE_H
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
#define MEL_HEADER_BYTES 32
#define MEL_MAX_FRAMES 8
#define MEL_BANDS 80
#define MEL_MAX_PAYLOAD 920
#define MEL_FLAG_EOS 1
#define MEL_FLAG_HEARTBEAT 2
#define MEL_FLAG_SEGMENT_START 4
typedef struct {
    uint32_t session, peer_epoch, offset;
    uint16_t frames, flags, length;
    uint8_t codec;
    uint8_t payload[MEL_MAX_PAYLOAD];
} mel_block_t;
/* Frame-major q8. Codec3 prediction/Rice is lossless relative to this matrix.
 * Allocates nothing. Falls back to raw when compressed size is not smaller. */
bool mel_encode(mel_block_t *, const uint8_t *, unsigned frames);
bool mel_decode(uint8_t *, size_t, const uint8_t *, size_t, unsigned frames, unsigned codec);
size_t mel_packet(uint8_t *, size_t, const mel_block_t *, uint32_t boot_id);
uint32_t mel_crc32(uint32_t previous, const uint8_t *, size_t);
/* Separate reserved EOS queues cannot overtake their same-session data tail. */
bool mel_end_precedes_data(bool has_end,uint32_t end_session,uint32_t end_peer,
    bool has_data,uint32_t data_session,uint32_t data_peer);
#endif
