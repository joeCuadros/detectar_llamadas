"""LOCAL VAD1 IMA4 compatibility control. Never infer ASR or derive mel from ADPCM."""
from __future__ import annotations
import argparse
import json
import struct
import wave
import zlib
from pathlib import Path
import numpy as np
from asr_silero_segmentation import Silero, process, aligned_flags, THRESHOLDS
from asr_segmentation_probe import ROOT, sha

STEP = (7,8,9,10,11,12,13,14,16,17,19,21,23,25,28,31,34,37,41,45,50,55,60,66,73,80,88,97,107,118,130,143,157,173,190,209,230,253,279,307,337,371,408,449,494,544,598,658,724,796,876,963,1060,1166,1282,1411,1552,1707,1878,2066,2272,2499,2749,3024,3327,3660,4026,4428,4871,5358,5894,6484,7132,7845,8630,9493,10442,11487,12635,13899,15289,16818,18500,20350,22385,24623,27086,29794,32767)
INDEX = (-1,-1,-1,-1,2,4,6,8)
CODEC, PROFILE, BLOCK = 1, 1, 240

def expand(predictor, index, nibble):
    step=STEP[index]; delta=step>>3
    if nibble&4: delta+=step
    if nibble&2: delta+=step>>1
    if nibble&1: delta+=step>>2
    predictor=max(-32768,min(32767,predictor+(-delta if nibble&8 else delta)))
    return predictor,max(0,min(88,index+INDEX[nibble&7]))

def encode(samples, index=0):
    if not 1<=len(samples)<=BLOCK or not 0<=index<=88:
        raise ValueError('invalid sample count/index')
    predictor=int(samples[0]); out=bytearray(struct.pack('<hBB',predictor,index,0)); codes=[]
    for value in samples[1:]:
        difference=int(value)-predictor; nibble=8 if difference<0 else 0; difference=abs(difference)
        step=STEP[index]
        for bit,amount in ((4,step),(2,step>>1),(1,step>>2)):
            if difference>=amount: nibble|=bit; difference-=amount
        predictor,index=expand(predictor,index,nibble); codes.append(nibble)
    for i in range(0,len(codes),2): out.append(codes[i]|((codes[i+1] if i+1<len(codes) else 0)<<4))
    return bytes(out),index

def decode(payload, count):
    if not 1<=count<=BLOCK or len(payload)!=4+(count-1+1)//2:
        raise ValueError('invalid payload count/length')
    predictor,index,reserved=struct.unpack('<hBB',payload[:4])
    if index>88 or reserved or ((count-1)%2 and payload[-1]&240):
        raise ValueError('invalid state/padding')
    result=[predictor]
    for i in range(count-1):
        nibble=(payload[4+i//2]>>(4*(i%2)))&15
        predictor,index=expand(predictor,index,nibble); result.append(predictor)
    return np.asarray(result,dtype='<i2')

def packet(payload, count, offset, boot=88, session=7, flags=0):
    header=struct.pack('<4sIIIHHHBBHH',b'VAD1',boot,session,offset,8000,count,len(payload),CODEC,1,flags,PROFILE)
    return header+struct.pack('<I',zlib.crc32(header+payload))+payload

def unpack(wire):
    if len(wire)<32: raise ValueError('truncated header')
    magic,boot,session,offset,rate,count,length,codec,channels,flags,profile=struct.unpack('<4sIIIHHHBBHH',wire[:28])
    if magic!=b'VAD1' or rate!=8000 or codec!=CODEC or channels!=1 or profile!=PROFILE or flags not in (0,1,2):
        raise ValueError('unknown header contract')
    if len(wire)!=32+length or zlib.crc32(wire[:28]+wire[32:])!=struct.unpack('<I',wire[28:32])[0]:
        raise ValueError('length/CRC mismatch')
    if flags in (1,2):
        if count or length: raise ValueError('control payload')
        pcm=np.empty(0,dtype='<i2')
    else: pcm=decode(wire[32:],count)
    return {'boot':boot,'session':session,'offset':offset,'count':count,'flags':flags},pcm

def stream(pcm, boot=88, session=7, block_size=BLOCK):
    if block_size not in (60,120,240):raise ValueError('unsupported experimental block size')
    index=0; packets=[]; decoded=[]
    for offset in range(0,len(pcm),block_size):
        values=pcm[offset:offset+block_size]; payload,index=encode(values,index)
        wire=packet(payload,len(values),offset,boot=boot,session=session)
        header,samples=unpack(wire)
        assert header['offset']==offset and len(samples)==len(values)
        packets.append(wire); decoded.append(samples)
    packets.append(packet(b'',0,len(pcm),boot=boot,session=session,flags=1))
    return packets,np.concatenate(decoded) if decoded else np.empty(0,dtype='<i2')

def validate_stream(wires, boot, session, samples):
    expected=0;ended=False;decoded=[]
    for wire in wires:
        header,pcm=unpack(wire)
        if ended or (header['boot'],header['session'])!=(boot,session):raise ValueError('identity/post-EOS mismatch')
        if header['flags']==2:continue
        if header['offset']!=expected:raise ValueError('source gap/reorder')
        if header['flags']==1:ended=True
        else:expected+=len(pcm);decoded.append(pcm)
    if not ended or expected!=samples:raise ValueError('missing EOS/coverage')
    return np.concatenate(decoded) if decoded else np.empty(0,dtype='<i2')

def golden():
    cases={'silence':([0]*9,0),'ramp':(list(range(-1200,1201,300)),0),
           'saturation':([32767,-32768,32767,-32768],88),'stepindex':([100,200,-200,500],40),
           'nibbleodd':([1000,-1000],0)}
    rows=[]
    for name,(values,index) in cases.items():
        payload,end=encode(values,index); wire=packet(payload,len(values),0)
        rows.append({'id':name,'input_pcm':values,'initial_index':index,'final_index':end,
                     'payload_hex':payload.hex(),'wire_hex':wire.hex(),'decoded_pcm':decode(payload,len(values)).tolist()})
    return {'contract':'VAD1 profile1 codec1 IMA4; predictor first actual sample; low nibble first',
            'cross_language_verified':False,'vectors':rows,'eos_wire_hex':packet(b'',0,240,flags=1).hex()}

def evaluate(name, pcm_path, q_path, model, out, save, boot=88, session=7, block_size=BLOCK):
    source=pcm_path.read_bytes(); qb=q_path.read_bytes()
    if len(source)>32*1024*1024 or len(source)%2: raise ValueError('PCM input cap/alignment')
    pcm=np.frombuffer(source,'<i2'); wires,decoded=stream(pcm,boot,session,block_size)
    np.testing.assert_array_equal(decoded,validate_stream(wires,boot,session,len(pcm)))
    decoded_path=out/f'{name}.decoded.pcm'; decoded_path.write_bytes(decoded.tobytes())
    wire_path=out/f'{name}.vad1'; wire_path.write_bytes(b''.join(wires))
    with wave.open(str(out/f'{name}.decoded.wav'),'wb') as wav:
        wav.setnchannels(1);wav.setsampwidth(2);wav.setframerate(8000);wav.writeframes(decoded.tobytes())
    outputs=[]
    for variant,path in (('original',pcm_path),('adpcm',decoded_path)):
        outputs.append(process(f'{name}.{variant}',path,q_path,model,out,save))
    a=json.loads((out/f'{name}.original.json').read_text(encoding='utf-8'))
    b=json.loads((out/f'{name}.adpcm.json').read_text(encoding='utf-8'))
    native={'model_sha256':model.pinned_sha256,'samples':len(pcm),'scores':[
        {'start':row['source_start_sample'],'end':row['source_end_sample'],'score':row['score_uncalibrated'],
         'paddedSamples':row['vad_only_eos_zero_samples'],
         'kind':'SCORE_EOS' if row['vad_only_eos_zero_samples'] else 'SCORE'} for row in b['decisions']]}
    (out/f'{name}.native-expected.json').write_text(json.dumps(native,indent=2,allow_nan=False),encoding='utf-8')
    error=decoded.astype(np.float64)-pcm.astype(np.float64); energy=float(np.sum(pcm.astype(np.float64)**2)); noise=float(np.sum(error**2))
    comparisons={}
    for threshold in THRESHOLDS:
        af=np.array(aligned_flags(a['decisions'],len(pcm),threshold));bf=np.array(aligned_flags(b['decisions'],len(pcm),threshold))
        comparisons[str(threshold)]={'different_frame_flags':int(np.sum(af!=bf)),
            'same_spans':a['plans'][str(threshold)]['spans']==b['plans'][str(threshold)]['spans'],
            'original':outputs[0]['plans'][str(threshold)],'adpcm':outputs[1]['plans'][str(threshold)]}
    return {'id':name,'block_size_samples':block_size,'samples':len(pcm),'source_pcm_sha256':sha(source),'original_q8_sha256':sha(qb),
        'sources_unchanged':pcm_path.read_bytes()==source and q_path.read_bytes()==qb,
        'decoded_pcm_sha256':sha(decoded.tobytes()),'wire_sha256':sha(wire_path.read_bytes()),
        'packet_count_including_eos':len(wires),'wire_bytes':sum(map(len,wires)),
        'wire_bytes_per_second':sum(map(len,wires))/(len(pcm)/8000) if len(pcm) else None,
        'snr_db':float(10*np.log10(energy/noise)) if energy and noise else None,
        'snr_undefined_reason':'zero_signal_or_zero_error' if not energy or not noise else None,
        'max_absolute_pcm_error':float(np.max(np.abs(error))) if len(error) else 0,
        'rms_pcm_error':float(np.sqrt(np.mean(error**2))) if len(error) else 0,
        'source_alignment_preserved':len(decoded)==len(pcm) and unpack(wires[-1])[0]['offset']==len(pcm),
        'vad_seconds_original':a['vad_seconds'],'vad_seconds_adpcm':b['vad_seconds'],
        'probability_max_absolute_delta':max((abs(x['score_uncalibrated']-y['score_uncalibrated']) for x,y in zip(a['decisions'],b['decisions'])),default=0),
        'plans':comparisons,'word_coverage_verified':False,'ASR_executed':False}

def main():
    base=ROOT/'firmware/build/asr-benchmark-20261004';real=ROOT/'firmware/build/reference-call-20261004-013646'
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--model',type=Path,default=base/'models/silero-vad/silero_vad.onnx')
    parser.add_argument('--manifest',type=Path,default=base/'manifest.json')
    parser.add_argument('--out',type=Path,default=ROOT/'firmware/build/asr-vad-compatibility-20261004')
    parser.add_argument('--vectors-only',action='store_true')
    parser.add_argument('--real-only',action='store_true')
    parser.add_argument('--selected-only',action='store_true',help='five Samsung fixtures plus negative controls and real call')
    parser.add_argument('--block-size',type=int,choices=(60,120,240),default=240)
    args=parser.parse_args()
    if args.out.exists() and any(args.out.iterdir()): raise ValueError('new/empty output required')
    args.out.mkdir(parents=True,exist_ok=True)
    (args.out/'golden-vectors.json').write_text(json.dumps(golden(),indent=2),encoding='utf-8')
    if args.vectors_only:return
    manifest=json.loads(args.manifest.read_text(encoding='utf-8'))
    provenance=json.loads((args.model.parent/'provenance.json').read_text(encoding='utf-8'))
    expected=next(f['sha256'] for f in provenance['files'] if f['name']==args.model.name)
    if sha(args.model.read_bytes()).lower()!=expected.lower():raise ValueError('pinned model hash mismatch')
    model=Silero(args.model);model.pinned_sha256=sha(args.model.read_bytes());results=[]
    for fixture in ([] if args.real_only else manifest['fixtures']):
        if args.selected_only and fixture['id'] not in manifest['samsung_selected'] and fixture['reference']:continue
        if fixture['complete'] is not True or fixture['truncated'] is not False:raise ValueError('incomplete fixture')
        files=fixture['files']; paths=[]
        for key in ('source8.pcm','frames.q8'):
            path=args.manifest.parent/files[key]['path']
            if sha(path.read_bytes())!=files[key]['sha256']:raise ValueError('fixture hash mismatch')
            paths.append(path)
        results.append(evaluate(fixture['id'],*paths,model,args.out,True,block_size=args.block_size))
    from compare_call_capture import reference_pcm, validate_metadata, parse_wire
    metadata=json.loads((real/'mobile/MEL_2494956343_1_6052401b.json').read_text())
    validate_metadata(metadata)
    boot,session=metadata['boot'],metadata['session']
    reference_path=real/'analysis-pcm/manifest.json'
    actual,raw=reference_pcm(json.loads(reference_path.read_text()),reference_path,boot,session)
    q,eos,_=parse_wire((real/'mobile/MEL_2494956343_1_6052401b.mel1').read_bytes(),boot,session)
    if eos!=len(actual) or q.tobytes()!=(real/'comparison/received.q8').read_bytes():raise ValueError('real source wire/EOS mismatch')
    results.append(evaluate('real',real/'analysis-pcm/94b60337-1-1-segment000.pcm',real/'comparison/received.q8',model,args.out,True,boot,session,args.block_size))
    report={'privacy':'LOCAL ONLY','codec_cross_language_verified':False,'accuracy_claim_permitted':False,
        'ASR_executed':False,'word_coverage_verified':False,'model_sha256':sha(args.model.read_bytes()),
        'feature_source':'original whole-source q8 only; NEVER recomputed from decoded ADPCM',
        'thresholds_uncalibrated':THRESHOLDS,'results':results}
    (args.out/'summary.json').write_text(json.dumps(report,ensure_ascii=False,indent=2,allow_nan=False),encoding='utf-8')
    print(json.dumps({'report':str(args.out/'summary.json'),'cases':len(results)}))

if __name__=='__main__':main()

