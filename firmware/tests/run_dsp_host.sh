#!/bin/sh
set -eu
cd "$(dirname "$0")/../.."
D=firmware/managed_components/espressif__esp-dsp
O=firmware/build/dsp-host
mkdir -p "$O"
INC="-Ifirmware/main -Ifirmware/tests/host_include -I$D/modules/fft/include -I$D/modules/common/include"
cc -std=c11 -D_DEFAULT_SOURCE -O2 -Wall -Wextra -Werror $INC -c firmware/main/dsp_frontend.c -o "$O/frontend.o"
cc -std=c11 -D_DEFAULT_SOURCE -O2 -Wall -Wextra -Werror $INC -c firmware/main/dsp_selftest.c -o "$O/selftest.o"
cc -std=c11 -D_DEFAULT_SOURCE -O2 -Wall -Wextra -Werror $INC -c firmware/tests/dsp_frontend_test.c -o "$O/test.o"
cc -std=c11 -D_DEFAULT_SOURCE -O2 $INC -c "$D/modules/fft/float/dsps_fft2r_fc32_ansi.c" -o "$O/fft.o"
cc -std=c11 -D_DEFAULT_SOURCE -O2 $INC -c "$D/modules/fft/float/dsps_fft2r_bitrev_tables_fc32.c" -o "$O/tables.o"
c++ -O2 $INC -c "$D/modules/common/misc/dsps_pwroftwo.cpp" -o "$O/power.o"
c++ "$O"/*.o -lm -o "$O/dsp_frontend_test"
"$O/dsp_frontend_test"
cc -Wall -Wextra -Werror firmware/tests/audio_flow_test.c -o "$O/audio_flow_test"
"$O/audio_flow_test"
