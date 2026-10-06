#!/bin/sh
set -eu
cd "$(dirname "$0")/../.."
D=firmware/managed_components/espressif__esp-dsp
O=firmware/build/whisper-host
mkdir -p "$O/include"
cp firmware/tests/host_include/*.h "$O/include/"
printf '#pragma once\n#define CONFIG_DSP_MAX_FFT_SIZE 1024\n' > "$O/include/sdkconfig.h"
INC="-Ifirmware/main -I$O/include -I$D/modules/fft/include -I$D/modules/common/include"
for source in firmware/main/whisper_frontend.c firmware/main/whisper_selftest.c firmware/tests/whisper_frontend_test.c; do
    name=$(basename "$source" .c)
    cc -std=c11 -D_DEFAULT_SOURCE -O2 -Wall -Wextra -Werror $INC -c "$source" -o "$O/$name.o"
done
cc -std=c11 -D_DEFAULT_SOURCE -O2 $INC -c "$D/modules/fft/float/dsps_fft2r_fc32_ansi.c" -o "$O/fft.o"
cc -std=c11 -D_DEFAULT_SOURCE -O2 $INC -c "$D/modules/fft/float/dsps_fft2r_bitrev_tables_fc32.c" -o "$O/tables.o"
c++ -O2 $INC -c "$D/modules/common/misc/dsps_pwroftwo.cpp" -o "$O/power.o"
c++ "$O/whisper_frontend.o" "$O/whisper_selftest.o" "$O/whisper_frontend_test.o" "$O/fft.o" "$O/tables.o" "$O/power.o" -lm -o "$O/frontend_test"
"$O/frontend_test"
cc -std=c11 -O2 -Wall -Wextra -Werror -Ifirmware/main firmware/main/whisper_wire.c firmware/tests/whisper_wire_test.c -o "$O/wire_test"
"$O/wire_test"
cc -std=c11 -O2 -Wall -Wextra -Werror -shared -fPIC -Ifirmware/main firmware/main/whisper_wire.c -o "$O/libwire.so"
cc -std=c11 -D_DEFAULT_SOURCE -O2 -Wall -Wextra -Werror $INC -c firmware/tests/whisper_frontend_cli.c -o "$O/cli.o"
c++ "$O/whisper_frontend.o" "$O/cli.o" "$O/fft.o" "$O/tables.o" "$O/power.o" -lm -o "$O/frontend_cli"
