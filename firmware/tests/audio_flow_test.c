#include <assert.h>
#include <stdio.h>
#include "../main/audio_flow.h"
int main(void) {
    /* Queue reads provide idle blocking; pending writes wait finitely for an
     * event, but ready completion and backlog processing incur no tick tax. */
    assert(audio_spp_owner_wait_ms(0, false) == 0);
    assert(audio_spp_owner_wait_ms(504, false) == 10);
    assert(audio_spp_owner_wait_ms(504, true) == 0);
    uint16_t progress_cursor = 0;
    assert(audio_spp_advance(&progress_cursor, 144, 24, true));
    assert(progress_cursor == 24); /* same small PCM wire, no new header */
    assert(audio_spp_owner_wait_ms(144, true) == 0);
    assert(audio_spp_advance(&progress_cursor, 144, 120, true));
    assert(progress_cursor == 144);
    assert(audio_spp_owner_wait_ms(0, false) == 0); /* next queued 120B frame immediately */
    uint32_t credit = audio_credit_add(0, 120), fetches = 0;
    while (audio_credit_take(&credit, true, 120)) { ++fetches; assert(fetches < 10); }
    assert(fetches == 1 && credit == 0);
    credit = audio_credit_add(0, UINT32_MAX);
    assert(credit == 480);
    assert(!audio_credit_take(&credit, false, 120));
    assert(!audio_credit_take(&credit, true, 0));
    assert(!audio_credit_take(&credit, true, 481));
    for (int n=0;n<4;n++) assert(audio_credit_take(&credit, true, 120));
    assert(!audio_credit_take(&credit, true, 120));
    audio_frame_t batch = {.session=3,.sample_offset=10,.length=120,.pcm={1}};
    audio_frame_t next = {.session=3,.sample_offset=70,.length=120,.pcm={2}};
    assert(audio_frame_append(&batch, &next));
    assert(batch.length==240 && batch.pcm[0]==1 && batch.pcm[120]==2);
    next.sample_offset=131; assert(!audio_frame_append(&batch,&next)); /* gap */
    next.sample_offset=130; next.session=4; assert(!audio_frame_append(&batch,&next));
    next.session=3; next.length=480; assert(!audio_frame_append(&batch,&next));
    assert(batch.length==240);
    assert(audio_send_retry(ENOMEM, 1));
    assert(audio_send_retry(EAGAIN, 2));
    assert(!audio_send_retry(ENOMEM, 3));
    assert(!audio_send_retry(EHOSTUNREACH, 1));
    assert(!audio_send_transient(EINVAL));
    audio_link_t link = {0};
    assert(audio_link_request(&link));
    assert(!audio_link_request(&link)); /* duplicate pending request */
    assert(audio_link_event(&link, 2, 17)); /* ringtone established */
    assert(audio_link_active(&link));
    assert(!audio_link_request(&link)); /* answered call must not reopen SCO */
    assert(!audio_link_event(&link, 1, 0)); /* synthetic redundant CONNECTING */
    assert(audio_link_active(&link) && link.handle == 17);
    assert(!audio_link_event(&link, 2, 17)); /* duplicate does not reset samples/session */
    assert(audio_link_event(&link, 2, 18)); /* new handle starts new session */
    audio_link_event(&link, 0, 0);
    assert(!audio_link_active(&link));
    assert(audio_link_request(&link));
    audio_link_event(&link, 3, 19);
    assert(!audio_link_active(&link) && !audio_link_request(&link)); /* unsupported mSBC quarantine */
    audio_link_event(&link, 0, 0); /* profile disconnect */
    assert(audio_link_request(&link));
    audio_spp_gate_t gate = {0};
    audio_spp_open(&gate, 41);
    unsigned epoch = gate.epoch;
    assert(audio_spp_begin(&gate, 480));
    assert(!audio_spp_begin(&gate, 480));
    assert(!audio_spp_complete(&gate, 40, false)); /* stale other connection */
    assert(audio_spp_complete(&gate, 41, true));
    assert(!audio_spp_can_write(&gate));
    audio_spp_congestion(&gate, 40, false);
    assert(!audio_spp_can_write(&gate));
    audio_spp_congestion(&gate, 41, false);
    assert(audio_spp_can_write(&gate));
    uint16_t cursor = 0;
    assert(audio_spp_advance(&cursor, 504, 100, true) && cursor == 100);
    assert(audio_spp_advance(&cursor, 504, 404, true) && cursor == 504);
    assert(!audio_spp_advance(&cursor, 504, 1, true));
    cursor = 0;
    assert(!audio_spp_advance(&cursor, 504, 0, true));
    assert(!audio_spp_advance(&cursor, 504, 504, false));
    audio_spp_close(&gate, 40); assert(gate.connected && gate.epoch == epoch);
    audio_spp_close(&gate, 41); assert(!gate.connected && gate.epoch != epoch);
    audio_spp_open(&gate, 42);
    assert(!audio_spp_complete(&gate, 41, false));
    batch.peer_epoch = 1; next.peer_epoch = 2; next.length = 120;
    assert(!audio_frame_append(&batch, &next));
    next.peer_epoch = 1; next.flags = AUDIO_FLAG_EOS;
    assert(!audio_frame_append(&batch, &next));
    audio_spp_watchdog_t timer = {0};
    audio_spp_watchdog_progress(&timer, 100);
    assert(audio_spp_watchdog_poll(&timer, 3099) == AUDIO_SPP_WAIT);
    assert(audio_spp_watchdog_poll(&timer, 3100) == AUDIO_SPP_WARN);
    assert(audio_spp_watchdog_poll(&timer, 5000) == AUDIO_SPP_WAIT); /* warning only once */
    assert(audio_spp_watchdog_poll(&timer, 10099) == AUDIO_SPP_WAIT);
    assert(audio_spp_watchdog_poll(&timer, 10100) == AUDIO_SPP_CLOSE);
    audio_spp_watchdog_progress(&timer, 6000); /* actual partial write resumes SAME cursor */
    assert(audio_spp_watchdog_poll(&timer, 8999) == AUDIO_SPP_WAIT);
    assert(audio_spp_watchdog_poll(&timer, 9000) == AUDIO_SPP_WARN);
    assert(audio_spp_watchdog_poll(&timer, 16000) == AUDIO_SPP_CLOSE);
    audio_spp_watchdog_progress(&timer, UINT32_MAX-100);
    assert(audio_spp_watchdog_poll(&timer, 2898) == AUDIO_SPP_WAIT);
    assert(audio_spp_watchdog_poll(&timer, 2899) == AUDIO_SPP_WARN); /* unsigned uptime wrap */
    /* SCO call lifecycle must not mutate the independent RFCOMM flight. */
    audio_spp_open(&gate, 44); audio_spp_begin(&gate, 480);
    epoch = gate.epoch;
    audio_link_event(&link, 2, 21); audio_link_event(&link, 1, 0);
    assert(audio_link_active(&link) && gate.connected && gate.in_flight && gate.epoch == epoch);
    assert(!audio_link_event(&link, 2, 21)); /* redundant CONNECTED no new session */
    audio_link_event(&link, 0, 0); /* hangup ends SCO, not the SPP channel */
    assert(gate.connected && gate.in_flight && gate.epoch == epoch);
    assert(audio_link_request(&link)); audio_link_event(&link, 2, 22); /* next call */
    assert(gate.connected && gate.in_flight && gate.epoch == epoch);
    puts("audio_flow: bounded TX drain, copied contiguous aggregation, gaps/session isolation PASS");
}

