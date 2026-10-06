#ifndef AUDIO_END_H
#define AUDIO_END_H
#include "audio_flow.h"
/* Under the shared HFP state lock. Either disconnect event order emits one EOS;
 * snapshot identity BEFORE connection teardown changes the peer epoch. */
static inline bool audio_end_transition(bool *active,bool next,uint32_t session,uint32_t peer,uint32_t offset,audio_frame_t *end){
    bool ended=*active&&!next;
    if(ended)*end=(audio_frame_t){.session=session,.peer_epoch=peer,.sample_offset=offset,.flags=AUDIO_FLAG_EOS};
    *active=next;return ended;
}
#endif
