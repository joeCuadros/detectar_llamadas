#pragma once
#include <stdint.h>
#include <stdbool.h>
#include <errno.h>
#include <string.h>
#define AUDIO_FRAME_BYTES 480
#define AUDIO_FLAG_EOS 1u
#define AUDIO_FLAG_HEARTBEAT 2u

typedef struct {
    uint32_t session, sample_offset, peer_epoch;
    uint16_t length;
    uint32_t flags;
    uint8_t pcm[AUDIO_FRAME_BYTES];
} audio_frame_t;

/* Call credit functions under the shared state lock. */
static inline uint32_t audio_credit_add(uint32_t credit, uint32_t received) {
    return received >= AUDIO_FRAME_BYTES - credit ? AUDIO_FRAME_BYTES : credit + received;
}
static inline bool audio_credit_take(uint32_t *credit, bool active, uint32_t requested) {
    if (!active || !requested || requested > *credit) return false;
    *credit -= requested;
    return true;
}
static inline bool audio_frame_append(audio_frame_t *batch, const audio_frame_t *next) {
    if (batch->flags || next->flags || batch->peer_epoch != next->peer_epoch || batch->session != next->session ||
        next->sample_offset != batch->sample_offset + batch->length / 2 ||
        batch->length + next->length > AUDIO_FRAME_BYTES) return false;
    memcpy(batch->pcm + batch->length, next->pcm, next->length);
    batch->length += next->length;
    return true;
}

/* Call under the state lock. SDK events carry the connection handle; API
 * returns also carry our epoch so a reconnect cannot clear a newer flight. */
typedef struct {
    uint32_t handle, epoch;
    bool connected, congested, in_flight;
    uint16_t flight_pcm;
} audio_spp_gate_t;
static inline void audio_spp_open(audio_spp_gate_t *g, uint32_t handle) {
    ++g->epoch; g->handle = handle; g->connected = true;
    g->congested = false; g->in_flight = false; g->flight_pcm = 0;
}
static inline bool audio_spp_can_write(const audio_spp_gate_t *g) {
    return g->connected && !g->congested && !g->in_flight;
}
static inline bool audio_spp_begin(audio_spp_gate_t *g, uint16_t pcm) {
    if (!audio_spp_can_write(g)) return false;
    g->in_flight = true; g->flight_pcm = pcm; return true;
}
static inline bool audio_spp_complete(audio_spp_gate_t *g, uint32_t handle, bool congested) {
    if (!g->connected || g->handle != handle || !g->in_flight) return false;
    g->in_flight = false; g->congested = congested; return true;
}
static inline void audio_spp_congestion(audio_spp_gate_t *g, uint32_t handle, bool congested) {
    if (g->connected && g->handle == handle) g->congested = congested;
}
static inline void audio_spp_close(audio_spp_gate_t *g, uint32_t handle) {
    if (!g->connected || g->handle != handle) return;
    ++g->epoch; g->connected = false; g->in_flight = false; g->flight_pcm = 0;
}
static inline bool audio_spp_advance(uint16_t *cursor, uint16_t total, uint16_t written, bool success) {
    if (!success || !written || *cursor > total || written > total - *cursor) return false;
    *cursor += written; return true;
}

/* No tick pacing after progress: idle reads block on the PCM queue; only a
 * pending wire waits for a callback, bounded so watchdogs still run. */
static inline uint32_t audio_spp_owner_wait_ms(uint16_t pending_wire, bool completion_ready) {
    return pending_wire && !completion_ready ? 10u : 0u;
}

/* A paused flight keeps its original wire bytes; only positive WRITE progress
 * resets this finite watchdog. Congestion events never count as progress. */
typedef struct { uint32_t last_progress_ms; bool warned; } audio_spp_watchdog_t;
typedef enum { AUDIO_SPP_WAIT, AUDIO_SPP_WARN, AUDIO_SPP_CLOSE } audio_spp_timeout_t;
static inline void audio_spp_watchdog_progress(audio_spp_watchdog_t *w, uint32_t now_ms) {
    w->last_progress_ms = now_ms; w->warned = false;
}
static inline audio_spp_timeout_t audio_spp_watchdog_poll(audio_spp_watchdog_t *w, uint32_t now_ms) {
    uint32_t elapsed = now_ms - w->last_progress_ms; /* unsigned uptime wrap */
    if (elapsed >= 10000) return AUDIO_SPP_CLOSE;
    if (elapsed >= 3000 && !w->warned) { w->warned = true; return AUDIO_SPP_WARN; }
    return AUDIO_SPP_WAIT;
}

/* Three total attempts; backoff runs only on audio core 1, never in BT callback. */
static inline bool audio_send_transient(int error) {
    return error == ENOMEM || error == ENOBUFS || error == EAGAIN || error == EWOULDBLOCK;
}
static inline bool audio_send_retry(int error, unsigned attempts) {
    return attempts < 3 && audio_send_transient(error);
}

/* Matches public HFP client states: 0 disconnected,1 connecting,2 CVSD,3 mSBC. */
typedef struct { uint8_t state; uint16_t handle; } audio_link_t;
static inline bool audio_link_active(const audio_link_t *link) { return link->state == 2; }
static inline bool audio_link_request(audio_link_t *link) {
    if (link->state != 0) return false;
    link->state = 1;
    return true;
}
/* Return true only for a NEW established CVSD link/session. IDF may emit
 * CONNECTING for a redundant request even though SCO is already open. */
static inline bool audio_link_event(audio_link_t *link, uint8_t state, uint16_t handle) {
    if (state == 1 && link->state == 2) return false;
    bool new_session = state == 2 && (link->state != 2 || link->handle != handle);
    link->state = state;
    link->handle = (state == 2 || state == 3) ? handle : 0;
    return new_session;
}
