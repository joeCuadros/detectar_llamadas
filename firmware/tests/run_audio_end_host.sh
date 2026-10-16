#!/bin/sh
set -eu
cd "$(dirname "$0")/../.."
O=firmware/build/audio-host
mkdir -p "$O"
cc -std=c11 -O2 -Wall -Wextra -Werror -Ifirmware/main firmware/main/whisper_wire.c firmware/tests/audio_end_test.c -o "$O/audio_end_test"
"$O/audio_end_test" | tee "$O/audio_end_test.log"
cc -Wall -Wextra -Werror firmware/tests/audio_flow_test.c -o "$O/audio_flow_test"
"$O/audio_flow_test"
