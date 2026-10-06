#pragma once
#include <stdint.h>
#include <stdbool.h>

/* Pure bounded metadata store. Caller serializes with existing state lock.
 * No allocation, IO, payload copies, inference of callback ownership or FIFO
 * correlation. Critical FIFO retains earliest observed critical events when saturated;
 * first critical may be congestion/partial progress, NOT proven root cause. */
enum { SPP_T_SUBMIT, SPP_T_RESULT, SPP_T_WRITE, SPP_T_CONG, SPP_T_OPEN,
       SPP_T_CLOSE, SPP_T_WARN, SPP_T_TIMEOUT, SPP_T_KINDS };
typedef struct {
    uint32_t ms, seq, epoch, handle, source, age;
    int32_t status, length;
    uint16_t total, cursor;
    uint8_t kind, wire, flags, accepted, sco;
} spp_trace_event_t;
#define SPP_TRACE_CRITICAL 12u
#define SPP_TRACE_NORMAL 8u
typedef struct {
    spp_trace_event_t critical[SPP_TRACE_CRITICAL], normal[SPP_TRACE_NORMAL], first;
    uint32_t counts[SPP_T_KINDS], critical_drops, normal_drops, anonymous_errors, ignored_writes;
    uint8_t cr, cn, nr, nn;
    bool first_valid;
} spp_trace_t;
static inline void spp_trace_record(spp_trace_t *s, spp_trace_event_t e, bool critical) {
    if(e.kind >= SPP_T_KINDS) return;
    uint32_t n=++s->counts[e.kind];
    if(e.kind==SPP_T_WRITE && !e.accepted) ++s->ignored_writes;
    if(e.kind==SPP_T_WRITE && !e.handle && e.status) ++s->anonymous_errors;
    if(critical) {
        if(!s->first_valid) {s->first=e;s->first_valid=true;}
        if(s->cn==SPP_TRACE_CRITICAL) {++s->critical_drops;return;}
        s->critical[(s->cr+s->cn)%SPP_TRACE_CRITICAL]=e;++s->cn;
    } else {
        /* All events counted; only first and every128th routine event queued. */
        if((e.kind==SPP_T_SUBMIT || e.kind==SPP_T_RESULT || e.kind==SPP_T_WRITE) && n!=1 && (n&127u)) return;
        if(s->nn==SPP_TRACE_NORMAL) {++s->normal_drops;return;}
        s->normal[(s->nr+s->nn)%SPP_TRACE_NORMAL]=e;++s->nn;
    }
}
static inline bool spp_trace_take(spp_trace_t *s,spp_trace_event_t *out) {
    if(s->cn) {*out=s->critical[s->cr];s->cr=(s->cr+1)%SPP_TRACE_CRITICAL;--s->cn;return true;}
    if(s->nn) {*out=s->normal[s->nr];s->nr=(s->nr+1)%SPP_TRACE_NORMAL;--s->nn;return true;}
    return false;
}
