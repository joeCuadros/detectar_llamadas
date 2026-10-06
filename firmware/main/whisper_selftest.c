#include "whisper_selftest.h"
#include "whisper_reference_vectors.h"
#include <math.h>
#include <string.h>
#include <stdlib.h>
bool whisper_frontend_selftest(whisper_frontend_t *s, whisper_test_errors_t *errors) {
    memset(errors,0,sizeof(*errors));
    whisper_features_t result;
    for (unsigned v=0; v<4; ++v) {
        if (!whisper_frontend_compute(s, whisper_reference_windows[v], &result)) return false;
        for (unsigned k=0; k<201; ++k) for (unsigned j=0; j<2; ++j) {
            float ref=whisper_reference_fft[v][k][j];
            float error=fabsf(s->fft[k*2+j]-ref);
            errors->fft_error=fmaxf(errors->fft_error,error);
            if (error>2e-4f+1e-4f*fabsf(ref)) return false;
        }
        for (unsigned m=0; m<80; ++m) {
            float ref=whisper_reference_logmel[v][m];
            float error=fabsf(result.logmel[m]-ref);
            errors->logmel_error=fmaxf(errors->logmel_error,error);
            if (error>1e-2f) return false;
            unsigned q=(unsigned)fminf(255,fmaxf(0,floorf((ref+10)*16+0.5f)));
            if (abs((int)result.q[m]-(int)q)>1) return false;
        }
    }
    s->windows=0; s->clipped=0; whisper_frontend_reset(s); return true;
}
