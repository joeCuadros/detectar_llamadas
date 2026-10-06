#!/bin/sh
set -eu
cd "$(dirname "$0")/../.."
O=firmware/build/vad-host
mkdir -p "$O"
cc -std=c11 -O2 -Wall -Wextra -Werror -Ifirmware/main firmware/main/vad_wire.c firmware/main/whisper_wire.c firmware/tests/vad_wire_test.c -o "$O/test"
"$O/test" | tee "$O/test.log"
