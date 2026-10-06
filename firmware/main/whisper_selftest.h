#ifndef WHISPER_SELFTEST_H
#define WHISPER_SELFTEST_H
#include "whisper_frontend.h"
typedef struct { float fft_error, logmel_error; } whisper_test_errors_t;
bool whisper_frontend_selftest(whisper_frontend_t *, whisper_test_errors_t *);
#endif
