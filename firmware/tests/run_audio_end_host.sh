#!/bin/sh
set -eu
cd "$(dirname "$0")/../.."
O=firmware/build/vad-host
mkdir -p "$O"
cc -std=c11 -O2 -Wall -Wextra -Werror -Ifirmware/main firmware/main/whisper_wire.c firmware/tests/audio_end_test.c -o "$O/audio_end_test"
"$O/audio_end_test" | tee "$O/audio_end_test.log"
python3 -m unittest discover -s firmware/tests -p test_vad_transport_regressions.py -v
