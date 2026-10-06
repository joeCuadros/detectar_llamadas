"""Compare actual C frontend/codec against independently generated shared fixtures.

Run after run_whisper_host.sh. Requires existing local NumPy; no model/audio upload.
The codec library runs in WSL using its system Python (standard library only).
Frontend fixtures are generated with pinned official filters in benchmark directory.
"""
import base64
import json
import pathlib
import subprocess
import numpy as np

ROOT = pathlib.Path(__file__).resolve().parents[2]
FIXTURES = ROOT / "firmware/build/whisper-feature-benchmark"
HOST = ROOT / "firmware/build/whisper-host"

def wsl(path):
    return "/mnt/" + path.drive[0].lower() + str(path)[2:].replace("\\", "/")

manifest = json.loads((FIXTURES / "golden-manifest.json").read_text())
worst = 0.0
for case in manifest["cases"]:
    fixture = np.load(FIXTURES / ("golden-" + case["name"] + ".npz"))
    source = HOST / (case["name"] + ".pcm")
    destination = HOST / (case["name"] + ".logmel")
    fixture["pcm8"].astype("<i2").tofile(source)
    subprocess.run(["wsl.exe", "-d", "Debian", "--", wsl(HOST / "frontend_cli"), wsl(source), wsl(destination)], check=True)
    actual = np.fromfile(destination, dtype="<f4").reshape(-1, 80)
    expected = fixture["raw_logmel"]
    if expected.shape != actual.shape and expected.T.shape == actual.shape:
        expected = expected.T
    assert actual.shape == expected.shape, (case["name"], actual.shape, expected.shape)
    error = float(np.max(np.abs(actual - expected))) if actual.size else 0.0
    worst = max(worst, error)
    assert error < 0.015, (case["name"], error)
    print(f"C frontend shared golden {case['name']}: frames={len(actual)} max_logmel_error={error:.7g} PASS")
print(f"{len(manifest['cases'])} frontend golden fixtures PASS worst={worst:.7g}")

# JSON-to-C fixture bridge avoids using the C encoder as its own reference.
script = r'''
import base64, ctypes as c, json, pathlib
root=pathlib.Path(__file__).resolve().parents[1]
lib=c.CDLL(str(root/'whisper-host/libwire.so'))
class Block(c.Structure):
    _fields_=[('session',c.c_uint32),('peer_epoch',c.c_uint32),('offset',c.c_uint32),('frames',c.c_uint16),('flags',c.c_uint16),('length',c.c_uint16),('codec',c.c_uint8),('payload',c.c_uint8*920)]
lib.mel_encode.argtypes=[c.POINTER(Block),c.POINTER(c.c_uint8),c.c_uint]
lib.mel_encode.restype=c.c_bool
lib.mel_packet.argtypes=[c.POINTER(c.c_uint8),c.c_size_t,c.POINTER(Block),c.c_uint32]
lib.mel_packet.restype=c.c_size_t
lib.mel_decode.argtypes=[c.POINTER(c.c_uint8),c.c_size_t,c.POINTER(c.c_uint8),c.c_size_t,c.c_uint,c.c_uint]
lib.mel_decode.restype=c.c_bool
data=json.loads((root/'whisper-feature-benchmark/codec3-goldens.json').read_text())
for case in data['cases']:
    source=base64.b64decode(case['q_base64']); q=(c.c_uint8*len(source)).from_buffer_copy(source)
    b=Block(session=7,offset=1600)
    assert lib.mel_encode(c.byref(b),q,case['frames'])
    assert b.codec==case['codec'] and bytes(b.payload[:b.length])==base64.b64decode(case['payload_base64']),case['name']
    wire=(c.c_uint8*952)(); n=lib.mel_packet(wire,952,c.byref(b),0x11223344)
    assert bytes(wire[:n])==base64.b64decode(case['wire_base64']),case['name']
    out=(c.c_uint8*640)(); assert lib.mel_decode(out,640,b.payload,b.length,b.frames,b.codec)
    assert bytes(out[:len(source)])==source
    print('C Rice3/header/CRC shared golden',case['name'],'PASS')
print(len(data['cases']),'shared codec fixtures PASS')
'''
bridge = HOST / "golden_codec_bridge.py"
bridge.write_text(script, encoding="utf-8")
subprocess.run(["wsl.exe", "-d", "Debian", "--", "python3", wsl(bridge)], check=True)
