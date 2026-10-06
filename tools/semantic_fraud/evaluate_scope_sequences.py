"""Replay invented structured annotations, NOT semantic extraction accuracy."""
import argparse
import hashlib
import json
from pathlib import Path
from scope_contract import validate_sequence
from scoped_trajectory import ScopedTrajectory, OBSERVATION, REQUEST, PRECAUTION, INSUFFICIENT

STATES = {OBSERVATION, REQUEST, PRECAUTION, INSUFFICIENT}


def evaluate(path):
    path = Path(path)
    raw = path.read_bytes()
    if len(raw) > 2 * 1024 * 1024:
        raise ValueError('Bounded input required <=2MiB')
    sequences = [json.loads(line) for line in raw.decode('utf-8-sig').splitlines() if line.strip()]
    if not 1 <= len(sequences) <= 100:
        raise ValueError('1..100 sequences required')
    ids = set()
    # Validate entire envelope before replay. Optional expected_states is separately
    # authored policy expectation, not a semantic gold label or fraud adjudication.
    for seq in sequences:
        contract_seq = {k: v for k, v in seq.items() if k != 'expected_states'}
        validate_sequence(contract_seq)
        if seq['id'] in ids:
            raise ValueError('Duplicate sequence id')
        ids.add(seq['id'])
        if 'expected_states' in seq:
            expected = seq['expected_states']
            if (type(expected) is not list or len(expected) != len(seq['events'])
                    or any(type(x) is not str or x not in STATES for x in expected)):
                raise ValueError('expected_states must match event count and policy states')
    reports = []
    for seq in sequences:
        engine = ScopedTrajectory()
        history = [engine.apply(event) for event in seq['events']]
        report = {'id': seq['id'], 'history': history}
        if 'expected_states' in seq:
            report['authored_policy_comparison'] = [
                {'event_index': index, 'expected': expected, 'actual': actual['state'],
                 'matches': expected == actual['state']}
                for index, (expected, actual) in enumerate(zip(seq['expected_states'], history))]
        reports.append(report)
    return {'schema_version': 1, 'input_sha256': hashlib.sha256(raw).hexdigest(),
            'reports': reports, 'raw_transcript_field_in_report': False,
            'engine': 'authored_structured_facts_reference_policy_v1',
            'semantic_accuracy_measured': False, 'fraud_truth_adjudicated': False,
            'timing_measured': False,
            'limitations': ['Input facts authored, no ASR or model extractor tested',
                            'Character support validates bounds, not annotation truth',
                            'Scope id is authored, not automatically resolved',
                            'Declared identity/purpose/channel never verified legitimacy',
                            'Precaution candidate is diagnostic, not automatic alert',
                            'No fraud probability, held-out accuracy or mobile latency',
                            'Free-form semantic values may contain private excerpts; reports local/private only']}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--sequences', required=True)
    parser.add_argument('--output', required=True)
    args = parser.parse_args()
    output = Path(args.output)
    if output.exists():
        raise ValueError('No overwrite: choose a fresh report path')
    report = evaluate(args.sequences)
    # Exclusive open also prevents a concurrent report writer from being overwritten.
    with output.open('x', encoding='utf-8') as stream:
        stream.write(json.dumps(report, ensure_ascii=False, indent=2) + '\n')
    print(json.dumps({'output': str(output.resolve()), 'sequences': len(report['reports']),
                      'semantic_accuracy_measured': False}))


if __name__ == '__main__':
    main()
