#pragma once
#include "audio_flow.h"
/* Called before BT starts; failure disables DSP only. All producer calls are core1. */
void dsp_stage1_start(void);
void dsp_stage1_submit(const audio_frame_t *);
void dsp_stage1_invalidate(void);
