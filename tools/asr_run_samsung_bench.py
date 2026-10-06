"""Optional Samsung fixture benchmark runner; DRY RUN by default.

Only the root/operator should execute --execute --confirmed-idle. Does not
install APKs/models or capture audio. Existing private smoke fixtures are backed
up/restored; transcripts/model files elsewhere are never modified. Reference
text is never supplied to instrumentation. Outputs remain local and private.

Example:
 python tools/asr_run_samsung_bench.py --manifest firmware/build/asr-benchmark-20261004/manifest.json
 # root/operator only, idle/no active recording:
 python tools/asr_run_samsung_bench.py --manifest ... --out NEW_DIR --execute --confirmed-idle
"""
import argparse
import hashlib
import json
from pathlib import Path
import re
import shlex
import subprocess
import sys
import uuid

ROOT=Path(__file__).resolve().parents[1]
SERIAL='R58N83Q72JA'
PACKAGE='com.app.dectectarllamadas'
TEST=PACKAGE+'.asr.WhisperNativeSmokeTest#decodesExternalMelAndEnforcesLifecycle'
RUNNER=PACKAGE+'.test/androidx.test.runner.AndroidJUnitRunner'
PRIVATE='files/whisper-smoke'
FIXTURE='replay-received.f32'
TEXT='replay-received-window0.txt'
SAFE_MODELS=('base','small','small-q5_1')


def sha(path):
    h=hashlib.sha256()
    with Path(path).open('rb') as f:
        for chunk in iter(lambda:f.read(1024*1024),b''):h.update(chunk)
    return h.hexdigest()


def shell_args(*args):
    """ADB's shell command is explicitly escaped for the Android POSIX shell."""
    return ['shell',shlex.join([str(a) for a in args])]


def private_script(script):
    return shell_args('run-as',PACKAGE,'sh','-c','set -e; '+script)


def instrument_args(model,frames):
    if model not in SAFE_MODELS or type(frames) is not int or not 10<=frames<=3000:
        raise ValueError('Unsupported model/frame count')
    return shell_args('am','instrument','-w','-r','-e','class',TEST,
                      '-e','modelName',model,'-e','fixtureName',FIXTURE,
                      '-e','replayOutputName','received-window0','-e','realFrames',frames,
                      '-e','detailedResult','true','-e','decoderBeam','5',
                      '-e','expectedText','','-e','expectedWord','',RUNNER)


def parse_result(output):
    fields={}
    for line in output.splitlines():
        match=re.match(r'INSTRUMENTATION_STATUS:\s*(asr_\w+)=(.*)$',line)
        if match:
            key,value=match.groups()
            if value in ('true','false'):value=value=='true'
            else:
                try:value=float(value) if any(ch in value for ch in '.eE') else int(value)
                except ValueError:pass
            fields[key]=value
    # Android's final instrumentation result code -1 denotes normal completion.
    # Require explicit JUnit success, not only ADB return status or that code.
    success=bool(re.search(r'OK\s*\(1 test\)',output)) and not any(t in output for t in ('FAILURES!!!','INSTRUMENTATION_FAILED','Process crashed'))
    return fields,success


def plan(manifest_path,model_dir,models):
    manifest_path=Path(manifest_path);manifest=json.loads(manifest_path.read_text(encoding='utf8'))
    if not models or any(m not in SAFE_MODELS for m in models):raise ValueError('Allowed models: '+str(SAFE_MODELS))
    selected=manifest['samsung_selected'];fixtures={f['id']:f for f in manifest['fixtures']}
    if len(selected)!=5 or len(set(selected))!=5:raise ValueError('Expect exactly five distinct selected nonempty fixtures')
    hashes={}
    for model in models:
        path=Path(model_dir)/('ggml-'+model+'.bin')
        if not path.is_file():
            # Existing app model assets may live outside the experiment root.
            # This selects only the exact requested model name, never fallback
            # to another architecture or precision.
            path=ROOT/'aplicativo/build/models'/('ggml-'+model+'.bin')
        if not path.is_file():raise ValueError('Existing local model required for hash verification: '+str(path))
        hashes[model]=sha(path)
    jobs=[]
    for model in models:
        for identifier in selected:
            f=fixtures[identifier]
            if not f.get('reference') or f.get('complete') is not True or f.get('truncated') is not False:
                raise ValueError('Selected instrumentation fixture must contain speech and be complete')
            entry=f['files']['q8.mel.f32'];path=(manifest_path.parent/entry['path']).resolve()
            if not path.is_relative_to(manifest_path.parent.resolve()) or path.stat().st_size!=960000 or sha(path)!=entry['sha256']:
                raise ValueError('Fixture hash/size/path mismatch: '+identifier)
            jobs.append({'fixture_id':identifier,'model':model,'model_sha256':hashes[model],
                         'fixture_path':str(path),'fixture_sha256':entry['sha256'],
                         'real_frames':f['real_frames'],'duration_seconds':f['duration_seconds'],
                         'instrument_args':instrument_args(model,f['real_frames'])})
    return {'serial':SERIAL,'dry_run':True,'reference_sent_to_model':False,'jobs':jobs,
            'warning':'Execution requires idle confirmation. Native log probabilities are uncalibrated. Fixture runtime is not end-to-end call latency.'}


def execute(work,adb,out,timeout):
    out=Path(out)
    if out.exists() and any(out.iterdir()):raise ValueError('Output directory must be new/empty')
    out.mkdir(parents=True,exist_ok=True);token=uuid.uuid4().hex[:12]
    backup=PRIVATE+'/asr-bench-backup-'+token
    trace=[]
    def call(args,check=True):
        command=[str(adb),'-s',SERIAL]+args
        run=subprocess.run(command,capture_output=True,timeout=timeout)
        trace.append({'args':args,'returncode':run.returncode})
        if check and run.returncode:raise RuntimeError('ADB command failed: '+run.stderr.decode(errors='replace')[-300:])
        return run
    def text(run):return run.stdout.decode('utf8',errors='replace')
    results=[];backed=False
    try:
        state=text(call(['get-state'])).strip()
        if state!='device':raise RuntimeError('Samsung not authorized')
        for model in sorted({j['model'] for j in work['jobs']}):
            expected=next(j['model_sha256'] for j in work['jobs'] if j['model']==model)
            actual=text(call(shell_args('run-as',PACKAGE,'sha256sum','files/models/ggml-'+model+'.bin'))).split()[0]
            if actual!=expected:raise RuntimeError('Phone/local model hash mismatch: '+model)
        # Explicit local fixture folder only. Preserve pre-existing replay inputs
        # and output before using these whitelisted instrumentation names.
        backup_script='mkdir -p '+shlex.quote(backup)+'; '
        for name in (FIXTURE,TEXT):
            source=PRIVATE+'/'+name
            backup_script+='if [ -f '+shlex.quote(source)+' ]; then cp '+shlex.quote(source)+' '+shlex.quote(backup+'/'+name)+'; fi; '
        call(private_script(backup_script));backed=True
        for index,job in enumerate(work['jobs']):
            jobout=out/(f'{index:02d}_'+job['model']+'_'+job['fixture_id']);jobout.mkdir()
            remote='/data/local/tmp/asr-bench-'+token+'-'+str(index)+'.f32'
            row={'fixture_id':job['fixture_id'],'model':job['model'],'model_sha256':job['model_sha256'],
                 'decode':{'strategy':'beam','size':5,'language':'es','temperature_fallback':False},
                 'frontend':'MEL1profile1_q8_80_declared_linear2x','device':'Samsung A71 SM-A715F '+SERIAL,
                 'real_frames':job['real_frames'],'input_duration_seconds':job['duration_seconds'],
                 'fixture_sha256':job['fixture_sha256'],'complete':False,'truncated':True,'failed':True,
                 'raw_scores_calibrated':False,'hypothesis':''}
            timed_out=False
            try:
                call(['push',job['fixture_path'],remote])
                call(private_script('cp '+shlex.quote(remote)+' '+shlex.quote(PRIVATE+'/'+FIXTURE)+' && rm -f '+shlex.quote(PRIVATE+'/'+TEXT)))
                phonehash=text(call(shell_args('run-as',PACKAGE,'sha256sum',PRIVATE+'/'+FIXTURE))).split()[0]
                if phonehash!=job['fixture_sha256']:raise RuntimeError('Phone fixture hash mismatch')
                run=call(job['instrument_args'],check=False)
                output=text(run)+run.stderr.decode('utf8',errors='replace')
                (jobout/'instrumentation.log').write_text(output,encoding='utf8')
                metrics,success=parse_result(output)
                (jobout/'raw-metrics.json').write_text(json.dumps(metrics,indent=2),encoding='utf8')
                if not success or run.returncode!=0:raise RuntimeError('Instrumentation did not pass exactly one test')
                if metrics.get('asr_model')!=job['model'] or metrics.get('asr_decoder_beam')!=5 or not isinstance(metrics.get('asr_inference_ms'),(int,float)):
                    raise RuntimeError('Missing/mismatched instrumentation model/beam/timing')
                # Do not parse hypothesis from logcat: explicitly read only the
                # private whitelisted local evaluation text produced by test.
                hypothesis=text(call(shell_args('run-as',PACKAGE,'cat',PRIVATE+'/'+TEXT)))
                if not hypothesis.strip():raise RuntimeError('Missing nonempty evaluation output')
                (jobout/'hypothesis.txt').write_text(hypothesis,encoding='utf8')
                row.update(complete=True,truncated=False,failed=False,hypothesis=hypothesis,
                           inference_seconds=metrics['asr_inference_ms']/1000,
                           raw_scores={k:v for k,v in metrics.items() if k in ('asr_text_token_count','asr_mean_text_logprob','asr_no_speech_prob_max','asr_quality_calibrated')})
            except (RuntimeError,subprocess.TimeoutExpired,OSError,IndexError) as error:
                row['failure_reason']=str(error)
                timed_out=isinstance(error,subprocess.TimeoutExpired)
            finally:
                call(shell_args('rm','-f',remote),check=False)
            results.append(row)
            (out/'runs.json').write_text(json.dumps(results,indent=2,ensure_ascii=False),encoding='utf8')
            if timed_out:
                break # Do not dispatch another instrument while first may run.
    finally:
        if backed:
            restore=''
            for name in (FIXTURE,TEXT):
                source=backup+'/'+name;target=PRIVATE+'/'+name
                restore+='if [ -f '+shlex.quote(source)+' ]; then cp '+shlex.quote(source)+' '+shlex.quote(target)+'; else rm -f '+shlex.quote(target)+'; fi; '
            call(private_script(restore),check=True)
        (out/'adb-command-receipts.json').write_text(json.dumps(trace,indent=2),encoding='utf8')
    return results


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--manifest',type=Path,required=True)
    p.add_argument('--model-dir',type=Path,default=ROOT/'firmware/build/asr-benchmark-20261004/models')
    p.add_argument('--models',nargs='+',default=['base','small'],choices=SAFE_MODELS)
    p.add_argument('--adb',type=Path,default=Path.home()/'AppData/Local/Android/Sdk/platform-tools/adb.exe')
    p.add_argument('--out',type=Path)
    p.add_argument('--timeout',type=int,default=300)
    p.add_argument('--execute',action='store_true')
    p.add_argument('--confirmed-idle',action='store_true',help='Operator confirms no active call/recording')
    a=p.parse_args();work=plan(a.manifest,a.model_dir,a.models)
    if not a.execute:print(json.dumps(work,indent=2));return 0
    if not a.confirmed_idle or not a.out:p.error('--execute requires --confirmed-idle and --out NEW_DIR')
    results=execute(work,a.adb,a.out,a.timeout)
    print(json.dumps({'runs':len(results),'failed':sum(r['failed'] for r in results),'out':str(a.out)}))
    return 2 if any(r['failed'] for r in results) else 0


if __name__=='__main__':sys.exit(main())
