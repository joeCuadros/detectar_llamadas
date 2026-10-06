"""Strict LOCAL same-call REF1 PCM versus MEL1 diagnostic comparison.

No downloads, ASR, waveform reconstruction, or missing-frame filling. Requires
numpy/torch and the existing SHA-pinned official mel asset. Replay chunks use
the production 30 s, 80 x 3000 mel-major convention (not a streaming claim).
"""
import argparse
import hashlib
import importlib.util
import json
from pathlib import Path
import struct
import sys
import zlib

import numpy as np

ROOT = Path(__file__).resolve().parents[1]
CAP = 32 * 1024 * 1024
HEADER = struct.Struct('<4sIIIHHHBBHHI')
_spec = importlib.util.spec_from_file_location('whisper_benchmark', ROOT / 'firmware/tests/whisper_transport_benchmark.py')
benchmark = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(benchmark)


def bounded(path):
    path = Path(path)
    if path.stat().st_size > CAP:
        raise ValueError('input exceeds 32 MiB cap: ' + path.name)
    with path.open('rb') as source:
        data = source.read(CAP + 1)
    if len(data) > CAP:
        raise ValueError('input exceeds 32 MiB cap: ' + path.name)
    return data


def load_json(path):
    return json.loads(bounded(path))


def parse_wire(data, boot, session, max_frames=CAP//80):
    """Fail closed: no resynchronization or skipping corrupted records."""
    pos = 0
    expected = 0
    blocks = []
    packets = 0
    eos = None
    while pos < len(data):
        if len(data) - pos < HEADER.size:
            raise ValueError('truncated MEL1 header')
        magic, b, s, offset, rate, frames, size, codec, bands, flags, profile, crc = HEADER.unpack_from(data, pos)
        if magic != b'MEL1' or (b, s) != (boot, session):
            raise ValueError('MEL1 magic/boot/session mismatch')
        if profile != 1 or rate != 8000 or bands != 80:
            raise ValueError('unsupported MEL1 profile/rate/bands')
        if size > 920 or pos + 32 + size > len(data):
            raise ValueError('MEL1 payload length/truncation')
        payload = data[pos + 32:pos + 32 + size]
        if zlib.crc32(data[pos:pos + 28] + payload) != crc:
            raise ValueError('MEL1 CRC mismatch')
        if eos is not None:
            raise ValueError('MEL1 records after EOS')
        packets += 1
        if flags in (1, 2):
            if frames != 0 or size != 0 or codec != 1:
                raise ValueError('invalid MEL1 control')
            if flags == 1:
                if not blocks or offset // 80 != expected // 80 or offset < expected:
                    raise ValueError('EOS source offset/frame count mismatch')
                eos = offset
        else:
            if flags not in (0, 4) or not 1 <= frames <= 8:
                raise ValueError('invalid MEL1 data flags/frames')
            if offset != expected:
                raise ValueError('MEL1 source gap/order/partial start')
            if (not blocks and flags != 4) or (blocks and flags != 0):
                raise ValueError('MEL1 missing start or subsequent segment reset')
            if expected//80 + frames > max_frames:
                raise ValueError('decoded MEL1 exceeds reference frame count/cap')
            if codec == 1:
                if size != frames * 80:
                    raise ValueError('raw MEL1 length mismatch')
                q = np.frombuffer(payload, np.uint8).reshape(frames, 80).copy()
            elif codec == 2:
                q = benchmark.decode(payload, frames)
            elif codec == 3:
                q = benchmark.rice_decode(payload, frames)
            else:
                raise ValueError('unsupported MEL1 codec')
            blocks.append(q)
            expected += frames * 80
        pos += 32 + size
    if eos is None:
        raise ValueError('MEL1 EOS missing')
    return np.concatenate(blocks), eos, packets


def validate_metadata(meta):
    required = ('boot', 'session', 'first_source_offset', 'last_source_offset',
                'received_packets', 'accepted_packets', 'written_packets', 'written_bytes',
                'received_frames', 'writer_drops', 'eos_drops', 'errors', 'source_gaps',
                'cap_reached', 'eos_received', 'eos_written', 'initial_partial', 'incomplete', 'final')
    if meta.get('format') != 'MEL1' or any(k not in meta for k in required):
        raise ValueError('missing/unsupported MEL diagnostic metadata')
    for key in ('writer_drops', 'eos_drops', 'errors', 'source_gaps', 'first_source_offset'):
        if type(meta[key]) is not int or meta[key] != 0:
            raise ValueError('MEL diagnostic nonzero/invalid ' + key)
    for key in ('cap_reached', 'initial_partial', 'incomplete'):
        if meta[key] is not False:
            raise ValueError('MEL diagnostic incomplete: ' + key)
    for key in ('eos_received', 'eos_written', 'final'):
        if meta[key] is not True:
            raise ValueError('MEL diagnostic missing final EOS: ' + key)
    for key in ('boot', 'session'):
        if type(meta[key]) is not int or not 0 <= meta[key] <= 0xffffffff:
            raise ValueError('invalid MEL identity')
    for key in ('last_source_offset', 'received_packets', 'accepted_packets', 'written_packets',
                'written_bytes', 'received_frames'):
        if type(meta[key]) is not int or meta[key] < 0:
            raise ValueError('invalid MEL metadata count: ' + key)


def reference_pcm(manifest, manifest_path, boot, session):
    if manifest.get('format') != 'REF1-PCM8k' or manifest.get('gaps_filled') is not False:
        raise ValueError('unsupported PCM reference format/gap policy')
    if manifest.get('bad_records') != 0 or manifest.get('control_drops') != 0 or manifest.get('capture_error') is not None:
        raise ValueError('PCM recorder corrupted/incomplete')
    states = [s for s in manifest.get('sessions', {}).values()
              if s.get('boot_id') == boot and s.get('session') == session]
    if len(states) != 1:
        raise ValueError('PCM boot/session match absent or ambiguous')
    state = states[0]
    if state.get('complete') is not True or state.get('eos') is not True or state.get('stopped') is not False:
        raise ValueError('PCM session incomplete or EOS missing')
    # Cumulative counters also invalidate capture: an unknown pre-capture loss
    # must not be misrepresented as a complete same-call reference.
    if any(state.get(k) != 0 for k in ('drops', 'first_drop_counter', 'drop_counter_delta')):
        raise ValueError('PCM reference drop counter nonzero/unknown')
    if any(r.get('event') not in ('pcm', 'armed') for r in state.get('records', [])):
        raise ValueError('PCM source/sequence gap')
    segments = state.get('segments', [])
    if len(segments) != 1 or segments[0].get('start') != 0:
        raise ValueError('PCM requires one continuous segment starting at zero')
    seg = segments[0]
    base = Path(manifest_path).resolve().parent
    path = (base / seg['path']).resolve()
    if path.parent != base or path.suffix != '.pcm':
        raise ValueError('PCM segment path must be local to manifest directory')
    raw = bounded(path)
    if len(raw) % 2 or len(raw) != seg.get('bytes') or len(raw) // 2 != seg.get('end') or seg.get('end') != state.get('source_end'):
        raise ValueError('PCM segment size/EOS mismatch')
    if len(raw) < 320:
        raise ValueError('PCM reference too short for centered frontend')
    records = [r for r in state['records'] if r.get('event') == 'pcm']
    offset = 0
    for record in records:
        n = record.get('samples')
        if record.get('offset') != offset or record.get('crc_ok') is not True or type(n) is not int or not 1 <= n <= 240:
            raise ValueError('PCM record alignment/CRC/length mismatch')
        offset += n
    if offset != len(raw) // 2:
        raise ValueError('PCM records do not cover reference')
    return np.frombuffer(raw, dtype='<i2'), raw


def replay(q):
    return replay_logs(q.astype(np.float32) / 16 - 10)


def replay_logs(logs):
    """Declared frontend float or q8-dequantized logs, identical raw padding."""
    raw = np.full((3000, 80), -10, np.float32)
    raw[:len(logs)] = logs
    return benchmark.normalize(raw).T.astype('<f4').tobytes()


def errors(a, b):
    d = a.astype(np.float64) - b.astype(np.float64)
    return {'max_abs': float(np.max(np.abs(d))), 'rmse': float(np.sqrt(np.mean(d*d)))}


def compare(manifest_path, mel_path, metadata_path, out, mel_asset=None):
    out = Path(out)
    if out.exists() and (not out.is_dir() or any(out.iterdir())):
        raise ValueError('output directory must be new or empty; previous captures preserved')
    out.mkdir(parents=True, exist_ok=True)
    report = {'complete_comparison': False, 'missing_frames_filled': False, 'asr_run': False}
    try:
        meta = load_json(metadata_path)
        validate_metadata(meta)
        manifest = load_json(manifest_path)
        pcm, pcm_raw = reference_pcm(manifest, manifest_path, meta['boot'], meta['session'])
        wire = bounded(mel_path)
        received, eos, packets = parse_wire(wire, meta['boot'], meta['session'], len(pcm)//80)
        if (eos != len(pcm) or meta['last_source_offset'] != eos or
                meta['received_frames'] != len(received) or meta['written_bytes'] != len(wire) or
                any(meta[k] != packets for k in ('received_packets', 'accepted_packets', 'written_packets'))):
            raise ValueError('metadata/PCM/MEL1 counts or EOS mismatch')
        asset = Path(mel_asset) if mel_asset else ROOT / 'firmware/build/whisper-feature-benchmark/mel_filters.npz'
        asset_raw = bounded(asset)
        if hashlib.sha256(asset_raw).hexdigest() != benchmark.EXPECTED_MEL_SHA256:
            raise ValueError('official pinned mel filter SHA256 mismatch')
        with np.load(asset, allow_pickle=False) as f:
            filters = f['mel_80'].astype(np.float32)
        if filters.shape != (80, 201) or not np.isfinite(filters).all():
            raise ValueError('invalid mel filters')
        benchmark.torch.set_num_threads(1)
        # Bound intermediate STFT memory for the maximum allowed input. Profile
        # frames use reflection only at recording start and zero padding at EOS.
        expected_parts = []
        float_parts = []
        for start in range(0, len(pcm)//80, 3000):
            stop = min(len(pcm)//80, start+3000)
            # Preserve +/-200 16k samples of STFT and one source interpolation
            # lookahead. Chunk boundaries therefore are NOT frontend resets.
            first = max(0, start*80-160)
            last = min(len(pcm), stop*80+160)
            local = benchmark.logs(pcm[first:last], filters)
            local_start = start-first//80
            reference_logs = local[local_start:local_start+stop-start]
            float_parts.append(reference_logs)
            expected_parts.append(benchmark.quantize(reference_logs))
        expected = np.concatenate(expected_parts)
        reference_float = np.concatenate(float_parts)
        if expected.shape != received.shape:
            raise ValueError('computed/received frame count mismatch')
        signal = pcm.astype(np.float64)
        replay_windows = []
        norm_errors = []
        quant_errors = []
        received_float_errors = []
        for start in range(0, len(received), 3000):
            stop = min(start+3000, len(received))
            r = replay(received[start:stop]); e = replay(expected[start:stop])
            ideal = replay_logs(reference_float[start:stop])
            stem = f'window_{start:06d}_{stop:06d}'
            (out / (stem+'.received.mel.f32')).write_bytes(r)
            (out / (stem+'.reference.mel.f32')).write_bytes(e)
            (out / (stem+'.reference-float.mel.f32')).write_bytes(ideal)
            norm_errors.append(np.frombuffer(r, '<f4').astype(float)-np.frombuffer(e, '<f4').astype(float))
            quant_errors.append(np.frombuffer(e, '<f4').astype(float)-np.frombuffer(ideal, '<f4').astype(float))
            received_float_errors.append(np.frombuffer(r, '<f4').astype(float)-np.frombuffer(ideal, '<f4').astype(float))
            replay_windows.append({'start_frame': start, 'source_offset': start*80, 'real_frames': stop-start,
                                   'duration_ms': (stop-start)*10, 'shape': [80,3000], 'dtype': 'float32LE',
                                   'received': stem+'.received.mel.f32', 'reference': stem+'.reference.mel.f32',
                                   'reference_float': stem+'.reference-float.mel.f32',
                                   'reference_float_method': 'Declared profile1 linear2x/STFT float logs before q8; NOT FFmpeg resampling or original wideband audio'})
        (out/'received.q8').write_bytes(received.tobytes())
        (out/'reference.q8').write_bytes(expected.tobytes())
        normalized = np.concatenate(norm_errors)
        quantized = np.concatenate(quant_errors)
        received_float = np.concatenate(received_float_errors)
        report.update(complete_comparison=True, boot=meta['boot'], session=meta['session'],
                      source_samples=len(pcm), source_seconds=len(pcm)/8000, frames=len(received),
                      source_gaps=0, frame_offsets='frame_index * 80 source samples',
                      q8_match_fraction=float(np.mean(received==expected)), q8_error=errors(received, expected),
                      raw_logmel_error=errors(received.astype(float)/16-10, expected.astype(float)/16-10),
                      normalized_mel_error={'max_abs':float(abs(normalized).max()), 'rmse':float(np.sqrt(np.mean(normalized**2)))},
                      ideal_q8_normalized_error={'max_abs':float(abs(quantized).max()), 'rmse':float(np.sqrt(np.mean(quantized**2))),
                                                 'clipped_low_bins':int(np.sum(reference_float < -10)),
                                                 'clipped_high_bins':int(np.sum(reference_float > 255/16-10))},
                      received_vs_float_normalized_error={'max_abs':float(abs(received_float).max()),
                                                           'rmse':float(np.sqrt(np.mean(received_float**2)))},
                      pcm={'rms':float(np.sqrt(np.mean(signal**2))), 'dc':float(signal.mean()),
                           'peak':int(abs(signal).max()), 'clipped_samples':int(np.sum((pcm==-32768)|(pcm==32767))),
                           'zero_samples':int(np.sum(pcm==0)), 'zero_fraction':float(np.mean(pcm==0))},
                      sha256={'pcm':hashlib.sha256(pcm_raw).hexdigest(), 'mel1':hashlib.sha256(wire).hexdigest(),
                              'mel_asset':hashlib.sha256(asset_raw).hexdigest()},
                      reference_method='Profile1 pinned Slaney80, linear2x, centered400 periodicHann hop160, q8 floor(+0.5)',
                      windows=replay_windows,
                      limitation='This compares source-aligned matrices only; no WER, call audibility or real-time ASR claim.')
    except (ValueError, OSError, KeyError, TypeError, json.JSONDecodeError) as error:
        report['refusal'] = str(error)
    (out/'metrics.json').write_text(json.dumps(report, indent=2), encoding='utf8')
    return report


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--pcm-manifest', required=True, type=Path)
    parser.add_argument('--mel', required=True, type=Path)
    parser.add_argument('--metadata', required=True, type=Path)
    parser.add_argument('--out', required=True, type=Path)
    parser.add_argument('--mel-asset', type=Path, help='Existing official asset only; SHA verified, never downloaded')
    args = parser.parse_args()
    try:
        report = compare(args.pcm_manifest, args.mel, args.metadata, args.out, args.mel_asset)
    except (ValueError, OSError) as error:
        parser.exit(2, str(error)+'\n')
    print(json.dumps({'complete_comparison':report['complete_comparison'], 'metrics':str(args.out/'metrics.json'),
                      'refusal':report.get('refusal')}))
    return 0 if report['complete_comparison'] else 2


if __name__ == '__main__':
    sys.exit(main())
