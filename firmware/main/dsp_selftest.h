#pragma once
#include "dsp_frontend.h"
typedef struct { float fft_error, logmel_error, mfcc_error; } dsp_test_errors_t;
bool dsp_frontend_selftest(dsp_frontend_t *, dsp_test_errors_t *);
