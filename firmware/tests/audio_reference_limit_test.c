#include "../main/audio_reference.h"
#include "../main/whisper_wire.h"
#include <assert.h>
#include <stdio.h>
int main(void) {
    assert(!audio_reference_expired(0,false,900000000)); /* boot idle never arms */
    assert(!audio_reference_expired(1000,false,120000999));
    assert(audio_reference_expired(1000,false,120001000));
    assert(!audio_reference_expired(1000,true,900000000)); /* cap cannot rearm */
    assert(!mel_end_precedes_data(true,1,1,true,1,1));
    assert(mel_end_precedes_data(true,1,1,true,2,1));
    assert(mel_end_precedes_data(true,1,1,false,0,0));
    puts("Reference actual cap helper boundaries/idle/one-shot + reserved EOS order PASS");
    return 0;
}
