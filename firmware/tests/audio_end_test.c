#include "audio_end.h"
#include "whisper_wire.h"
#include <assert.h>
#include <stdio.h>
static void end_order(bool connection_first){
    bool active=true;audio_frame_t end={0};uint32_t peer=9;unsigned queued=0;
    /* Either event can end the active stream. Connection invalidates identity
     * AFTER taking the source EOS snapshot. */
    if(connection_first){if(audio_end_transition(&active,false,7,peer,1200,&end))queued++;peer++;}
    else if(audio_end_transition(&active,false,7,peer,1200,&end))queued++;
    assert(!active&&end.session==7&&end.peer_epoch==9&&end.sample_offset==1200&&end.flags==AUDIO_FLAG_EOS);
    if(audio_end_transition(&active,false,7,peer,1200,&end))queued++;
    assert(queued==1);
}
int main(void){
    end_order(true);end_order(false);
    bool active=false;audio_frame_t end={0};assert(!audio_end_transition(&active,false,0,9,0,&end));
    assert(!audio_end_transition(&active,true,1,9,0,&end));assert(active);
    assert(audio_end_transition(&active,false,1,9,61,&end));assert(end.sample_offset==61);
    audio_frame_t batch={.session=1,.peer_epoch=9,.length=120};unsigned samples=60;
    for(unsigned n=1;n<4;n++){
        audio_frame_t next={.session=1,.peer_epoch=9,.sample_offset=n*60,.length=120};
        for(unsigned i=0;i<120;i++)next.pcm[i]=(uint8_t)(n+i);
        assert(audio_frame_append(&batch,&next));samples+=60;
    }
    assert(batch.length==480&&samples==240);
    audio_frame_t tail={.session=1,.peer_epoch=9,.sample_offset=240,.length=2};
    assert(!audio_frame_append(&batch,&tail)); /* cap, not invented padding */
    batch=(audio_frame_t){.session=1,.peer_epoch=9,.length=120};
    tail=(audio_frame_t){.session=1,.peer_epoch=9,.sample_offset=61,.length=120};
    assert(!audio_frame_append(&batch,&tail)); /* exact gap preserved, starts new codec packet */
    tail=(audio_frame_t){.session=1,.peer_epoch=9,.sample_offset=60,.flags=AUDIO_FLAG_EOS};
    assert(!audio_frame_append(&batch,&tail));assert(batch.length==120);
    assert(!mel_end_precedes_data(true,1,9,true,1,9)); /* accepted tail precedes EOS */
    assert(mel_end_precedes_data(true,1,9,false,0,0));
    assert(mel_end_precedes_data(true,1,9,true,2,9));
    puts("EOS event ordering/exactly-once/coalesce actual samples/gap/tail PASS");return 0;
}
