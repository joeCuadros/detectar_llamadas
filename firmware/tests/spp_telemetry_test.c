#include <assert.h>
#include <stdio.h>
#include "../main/spp_telemetry.h"
#include "../main/audio_flow.h"
int main(void) {
    spp_trace_t s={0};spp_trace_event_t e={.kind=SPP_T_WRITE,.status=1,.handle=0,.seq=7};
    audio_spp_gate_t g={0};audio_spp_open(&g,41);audio_spp_begin(&g,480);
    assert(!audio_spp_complete(&g,e.handle,false));
    spp_trace_record(&s,e,true);
    assert(g.in_flight && s.anonymous_errors==1 && s.ignored_writes==1);
    for(unsigned i=0;i<30;i++){e.seq=8+i;spp_trace_record(&s,e,true);}
    assert(s.cn==12 && s.critical_drops==19 && s.first.seq==7);
    spp_trace_event_t out;assert(spp_trace_take(&s,&out)&&out.seq==7);
    for(unsigned i=1;i<12;i++)assert(spp_trace_take(&s,&out)&&out.seq==7+i);
    assert(!spp_trace_take(&s,&out));
    e=(spp_trace_event_t){.kind=SPP_T_SUBMIT};
    for(unsigned i=0;i<2048;i++){e.seq=i;spp_trace_record(&s,e,false);}
    assert(s.counts[SPP_T_SUBMIT]==2048 && s.nn==8 && s.normal_drops==9);
    spp_trace_record(&s,(spp_trace_event_t){.kind=SPP_T_TIMEOUT,.seq=999},true);
    assert(spp_trace_take(&s,&out)&&out.seq==999); /* priority over samples */
    assert(s.first.seq==7); /* first critical retained despite draining/overflow */
    audio_spp_close(&g,41);audio_spp_open(&g,42);audio_spp_begin(&g,480);
    assert(!audio_spp_complete(&g,0,false)); /* old anonymous event never releases new flight */
    puts("spp telemetry: bounded, priority, first-critical, no anonymous correlation PASS");
}
