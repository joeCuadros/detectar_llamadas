"""Offline experimental Whisper feature transport; no ASR/WER or hardware claims.

Dependencies: numpy, torch. Fetches only pinned official tiny mel-filter asset.
PCM never leaves the machine. This is not the finalized wire contract.
"""
import argparse, base64, hashlib, json, pathlib, struct, urllib.request, zlib
import numpy as np
import torch

PIN = '86098128c0b4f24f0e2aa2994de830614b474227'
URL = f'https://raw.githubusercontent.com/openai/whisper/{PIN}/whisper/assets/mel_filters.npz'
EXPECTED_MEL_SHA256='7450ae70723a5ef9d341e3cee628c7cb0177f36ce42c44b7ed2bf3325f0f6d4c'
HEADER = struct.Struct('<4sIHHII12s')  # 32 bytes, proposed framing overhead

def upsample2(pcm):
    """Declared linear2x: y[2i]=x[i], y[2i+1]=(x[i]+x[i+1])/2; EOS next=0.
    Endpoint context on ESP must persist across PCM callbacks; no per-block reset.
    """
    x = pcm.astype(np.float32) / 32768.0
    y = np.empty(2*len(x), np.float32); y[::2] = x
    y[1:-1:2] = (x[:-1]+x[1:])*0.5; y[-1] = x[-1]*0.5
    return y

def logs(pcm, mel):
    a=torch.from_numpy(upsample2(pcm)); a=torch.cat((a,torch.zeros(400)));window=torch.hann_window(400)
    # Official periodic Hann; reflect start, explicit zero tail before centered STFT.
    ft=torch.stft(a,400,160,window=window,return_complex=True)
    energy=torch.from_numpy(mel) @ (ft[...,:len(pcm)//80].abs()**2)
    return torch.clamp(energy,min=1e-10).log10().numpy().T

def normalize(l):
    return (np.maximum(l,float(l.max())-8)+4)/4

def quantize(l):
    # MEL1 profile1 freezes floor(value+0.5), including exact half-step cases.
    return np.clip(np.floor((l+10)*16+0.5),0,255).astype(np.uint8)

def encode(q):
    assert q.ndim==2 and q.shape[1]==80 and 1<=len(q)<=8
    out=bytearray(q[0].tobytes()); nibbles=[]
    for frame in range(1,len(q)):
        for val,prev in zip(q[frame],q[frame-1]):
            d=int(val)-int(prev)
            if -7<=d<=7: nibbles.append(d&15)
            else: nibbles.extend((8,int(val)&15,int(val)>>4))
    for i in range(0,len(nibbles),2):
        out.append(nibbles[i] | ((nibbles[i+1] if i+1<len(nibbles) else 0)<<4))
    return bytes(out)

def decode(data,frames):
    if not 1<=frames<=8 or len(data)<80:raise ValueError('shape/truncated first frame')
    q=np.empty((frames,80),np.uint8);q[0]=np.frombuffer(data[:80],np.uint8);pos=0
    def nibble():
        nonlocal pos
        if pos>=2*(len(data)-80):raise ValueError('truncated delta/literal')
        b=data[80+pos//2];v=(b>>(4*(pos%2)))&15;pos+=1;return v
    for f in range(1,frames):
        for k in range(80):
            v=nibble()
            if v==8:
                lo=nibble();hi=nibble();val=lo|(hi<<4)
            else:val=int(q[f-1,k])+(v if v<8 else v-16)
            if not 0<=val<=255:raise ValueError('delta overflow')
            q[f,k]=val
    if (pos+1)//2 != len(data)-80:raise ValueError('trailing data')
    if pos%2 and data[-1]&0xf0:raise ValueError('nonzero padding')
    return q

def packet(q,seq):
    data=encode(q)
    return HEADER.pack(b'WFB1',seq,len(q),80,len(data),zlib.crc32(data),bytes(12))+data

def parse(w):
    if len(w)<32:raise ValueError('truncated header')
    magic,seq,frames,bands,size,crc,res=HEADER.unpack(w[:32]);data=w[32:]
    if magic!=b'WFB1' or bands!=80 or res!=bytes(12) or size!=len(data):raise ValueError('invalid header/length')
    if zlib.crc32(data)!=crc:raise ValueError('CRC')
    return seq,decode(data,frames)

def tests():
    rng=np.random.default_rng(7);cases=[np.zeros((8,80),np.uint8),np.full((8,80),255,np.uint8),rng.integers(0,256,(8,80),dtype=np.uint8)]
    # Exercise every signed delta including escape -8/+8 and extreme literals.
    cases += [np.clip(np.arange(80)[None,:]+np.arange(8)[:,None]*d+64,0,255).astype(np.uint8) for d in range(-9,10)]
    for q in cases:
        for n in range(1,9):assert np.array_equal(decode(encode(q[:n]),n),q[:n])
    packets=[packet(q,seq) for seq,q in enumerate(cases)]
    for w,q in zip(packets,cases):assert np.array_equal(parse(w)[1],q)
    # Dropping/reordering whole packets must not require any prior predictor.
    for i in (5,0,12,8):assert np.array_equal(parse(packets[i])[1],cases[i])
    bad=[b'',packets[0][:-1],packets[1]+b'\0',b'BAD!'+packets[0][4:],packets[2][:-1]+bytes([packets[2][-1]^1])]
    for w in bad:
        try:parse(w)
        except ValueError:pass
        else:raise AssertionError('malformed packet accepted')
    for data,n in [(bytes(79),1),(bytes(80),2),(bytes([0])*80+b'\xf9',2)]:
        try:decode(data,n)
        except ValueError:pass
        else:raise AssertionError('truncated/overflow accepted')
    return dict(exact_matrix_tests=len(cases)*8,independent_packet_reset=True,dropped_reordered_blocks=True,malformed_rejected=True)

def predictors(q,mode):
    left=np.pad(q[:,:-1].astype(int),((0,0),(1,0)))
    up=np.pad(q[:-1].astype(int),((1,0),(0,0)))
    ul=np.pad(q[:-1,:-1].astype(int),((1,0),(1,0)))
    if mode==0:return left
    if mode==1:return up
    c=left+up-ul
    return np.clip(c,0,255) if mode==2 else np.median(np.stack((left,up,c)),axis=0).astype(int)

def rice_encode(q):
    best=None
    for mode in range(4):
        residual=q.astype(int)-predictors(q,mode);zz=np.where(residual>=0,2*residual,-2*residual-1)
        for k in range(8):
            quotient=zz>>k;cost=int(np.where(quotient>=15,23,quotient+1+k).sum())
            if best is None or cost<best[0]:best=(cost,mode,k,zz)
    cost,mode,k,zz=best;bits=[]
    for val,actual in zip(zz.ravel(),q.ravel()):
        quotient=int(val)>>k
        if quotient>=15:bits.extend([1]*15);bits.extend((int(actual)>>i)&1 for i in range(8))
        else:
            bits.extend([1]*quotient);bits.append(0);bits.extend((int(val)>>i)&1 for i in range(k))
    out=bytearray([mode|(k<<2)])
    for i in range(0,len(bits),8):out.append(sum(b<<n for n,b in enumerate(bits[i:i+8])))
    return bytes(out)

def rice_decode(data,frames):
    if not data or data[0]&0xe0 or not 1<=frames<=8:raise ValueError('rice metadata')
    mode=data[0]&3;k=(data[0]>>2)&7;q=np.zeros((frames,80),np.uint8);pos=0
    def bit():
        nonlocal pos
        if pos>=8*(len(data)-1):raise ValueError('rice truncation')
        v=(data[1+pos//8]>>(pos%8))&1;pos+=1;return v
    for f in range(frames):
        for b in range(80):
            quotient=0
            while quotient<15 and bit():quotient+=1
            if quotient==15:val=sum(bit()<<i for i in range(8))
            else:
                zz=(quotient<<k)+sum(bit()<<i for i in range(k));r=zz//2 if zz%2==0 else -(zz//2)-1
                left=int(q[f,b-1]) if b else 0;up=int(q[f-1,b]) if f else 0;ul=int(q[f-1,b-1]) if f and b else 0
                pred=left if mode==0 else up if mode==1 else max(0,min(255,left+up-ul)) if mode==2 else sorted((left,up,left+up-ul))[1]
                val=pred+r
            if not 0<=val<=255:raise ValueError('rice residual overflow')
            q[f,b]=val
    if (pos+7)//8 != len(data)-1:raise ValueError('rice trailing data')
    if pos%8 and data[-1]>>(pos%8):raise ValueError('rice nonzero padding')
    return q

def rice_benchmark(results,files,mel,out):
    for r,f in zip(results,files):
        q=quantize(logs(np.frombuffer(f.read_bytes(),dtype='<i2'),mel));sizes=[]
        for i,start in enumerate(range(0,len(q),8)):
            block=q[start:start+8];encoded=rice_encode(block);assert np.array_equal(rice_decode(encoded,len(block)),block)
            r['blocks'][i]['rice']=min(len(encoded),block.size);sizes.append(min(len(encoded),block.size))
        for key,pick in [('whole',r['blocks']),('active_rms100',[b for b in r['blocks'] if b['pcm_rms']>=100]),('declared_reference_spans_13_29_and_40_43',[b for b in r['blocks'] if 13<=b['start_s']<29 or 40<=b['start_s']<43])]:
            if not pick:continue
            v=np.array([(b['rice']+32)/b['seconds'] for b in pick]);s=sum(b['seconds'] for b in pick)
            if r.get(key) is None:r[key]={}
            r[key]['rice']=dict(sustained_bytes_per_second=sum(b['rice']+32 for b in pick)/s,p95_block_bytes_per_second=float(np.percentile(v,95)),max_block_bytes_per_second=float(v.max()))
        boundaries=np.r_[0,np.cumsum([b['seconds'] for b in r['blocks']])];cum=np.r_[0,np.cumsum([b['rice']+32 for b in r['blocks']])]
        t=np.arange(0,max(0,boundaries[-1]-1),.01)
        rolling=np.interp(t+1,boundaries,cum)-np.interp(t,boundaries,cum)
        r['rice_rolling_1s']=dict(p95=float(np.percentile(rolling,95)),max=float(rolling.max())) if len(t) else None
        if '993792972914404421' in f.name:
            sel=((t>=13)&(t+1<=29))|((t>=40)&(t+1<=43));a=rolling[sel]
            r['rice_reference_voice_rolling_1s']=dict(p95=float(np.percentile(a,95)),max=float(a.max()))
        print('RICE',f.name,{k:v for k,v in r.items() if k in('whole','active_rms100','declared_reference_spans_13_29_and_40_43','rice_reference_voice_rolling_1s')})
    rng=np.random.default_rng(99)
    for n in range(1,9):
        q=rng.integers(0,256,(n,80),dtype=np.uint8);encoded=rice_encode(q);assert np.array_equal(rice_decode(encoded,n),q)
        for bad in (encoded[:-1],encoded+b'\0'):
            try:rice_decode(bad,n)
            except ValueError:pass
            else:raise AssertionError('rice invalid accepted')

def goldens(mel,out):
    rng=np.random.default_rng(123);n=3209;t=np.arange(n)/8000
    cases=dict(silence=np.zeros(n,np.int16),tone450=np.rint(12000*np.sin(2*np.pi*450*t)).astype(np.int16),tone1000=np.rint(12000*np.sin(2*np.pi*1000*t)).astype(np.int16),random=rng.integers(-20000,20001,n,dtype=np.int16),constant=np.full(n,12345,np.int16))
    for index in (0,79,100,n-1):
        a=np.zeros(n,np.int16);a[index]=24000;cases['impulse'+str(index)]=a
    manifest=[]
    for name,pcm in cases.items():
        l=logs(pcm,mel);q=quantize(l);a=upsample2(pcm);window=np.hanning(401)[:-1].astype(np.float32)
        centers=np.arange(len(pcm)//80)*160;indices=centers[:,None]+np.arange(-200,200)[None,:];indices=np.where(indices<0,-indices,indices);padded=np.pad(a,(0,400));frames=padded[indices]*window
        energy=abs(np.fft.rfft(frames,n=400,axis=1))**2;independent=np.log10(np.maximum(energy @ mel.T,1e-10)).astype(np.float32)
        maxerr=float(abs(l-independent).max());assert maxerr<.05,(name,maxerr)
        assert int(abs(quantize(independent).astype(int)-q.astype(int)).max())<=1
        path=out/('golden-'+name+'.npz');np.savez(path,pcm8=pcm,pcm16_normalized=a,raw_logmel=l,quant8=q,normalized_global=normalize(l))
        manifest.append(dict(name=name,samples8=len(pcm),frames=len(l),sha256=hashlib.sha256(path.read_bytes()).hexdigest(),independent_numpy_logmel_maxerror=maxerr))
    (out/'golden-manifest.json').write_text(json.dumps(dict(policy='linear2x lastnext0; periodicHann400,center reflection start/tailzero; emit N8//80; rawlog10max1e-10; quant floor(value+0.5)',mel_sha256=EXPECTED_MEL_SHA256,cases=manifest),indent=2))
    wire=[]
    matrices=dict(zero=np.zeros((8,80),np.uint8),constant=np.full((8,80),127,np.uint8),random=rng.integers(0,256,(8,80),dtype=np.uint8))
    for name in ('tone450','impulse0','random'):
        matrices['frontend_'+name]=quantize(logs(cases[name],mel))[:8]
    for name,q in matrices.items():
        rice=rice_encode(q);raw=q.tobytes();codec=3 if len(rice)<len(raw) else 1;payload=rice if codec==3 else raw
        assert np.array_equal(rice_decode(rice,len(q)),q)
        prefix=struct.pack('<4sIIIHHHBBHH',b'MEL1',0x11223344,7,1600,8000,len(q),len(payload),codec,80,0,1)
        crc=zlib.crc32(prefix+payload);header=prefix+struct.pack('<I',crc)
        wire.append(dict(name=name,frames=len(q),bands=80,codec=codec,q_base64=base64.b64encode(raw).decode(),payload_base64=base64.b64encode(payload).decode(),payload_bytes=len(payload),payload_crc32=zlib.crc32(payload),header_base64=base64.b64encode(header).decode(),wire_base64=base64.b64encode(header+payload).decode(),mel1_crc32=crc,rice_even_if_raw_fallback_base64=base64.b64encode(rice).decode()))
    (out/'codec3-goldens.json').write_text(json.dumps(dict(spec='Rice3 metadata mode|k<<2; LSB unary ones<15+0+remainder else15ones+literal8; missingneighbors0; rawfallback if>=raw; MEL1header32 boot0x11223344 session7 offset1600 flags0 profile1 CRCIEEE prefix28+payload',cases=wire),indent=2))

def rate(rows):
    d=sum(v['seconds'] for v in rows)
    o=dict(blocks=len(rows),duration_seconds=d)
    for codec in ('qraw','delta4','zlib_reference'):
        values=np.array([(r[codec]+32)/r['seconds'] for r in rows])
        o[codec]=dict(sustained_bytes_per_second=sum(r[codec]+32 for r in rows)/d,p95_block_bytes_per_second=float(np.percentile(values,95)),max_block_bytes_per_second=float(values.max()),mean_payload_bytes=float(np.mean([r[codec] for r in rows])))
    return o

def benchmark(f,mel,out):
    b=f.read_bytes()
    if len(b)%2:raise ValueError('odd PCM size')
    pcm=np.frombuffer(b,dtype='<i2');l=logs(pcm,mel);q=quantize(l)
    restored=q.astype(np.float32)/16-10
    err=restored-l;nerr=normalize(restored)-normalize(l)
    rows=[]
    for start in range(0,len(q),8):
        block=q[start:start+8];wire=packet(block,start//8);assert np.array_equal(parse(wire)[1],block)
        a=start*80;segment=pcm[a:min(len(pcm),(start+len(block))*80)]
        rows.append(dict(start_s=start/100,seconds=len(block)/100,qraw=block.size,delta4=len(wire)-32,zlib_reference=len(zlib.compress(block.tobytes())),pcm_rms=float(np.sqrt(np.mean(segment.astype(float)**2))),pcm_peak=int(np.max(abs(segment.astype(float)))),pcm_all_zero=bool(np.all(segment==0))))
    # Threshold-selected metrics are supplementary only; no zero windows silently discarded.
    active=[r for r in rows if r['pcm_rms']>=100]
    # Fixed reference time spans include ALL blocks, including pauses and missing samples.
    fixed=[r for r in rows if 13<=r['start_s']<29 or 40<=r['start_s']<43] if '993792972914404421' in f.name else []
    result=dict(file=str(f),source_sha256=hashlib.sha256(b).hexdigest(),source_bytes=len(b),source_seconds=len(pcm)/8000,frames=len(q),whole=rate(rows),active_rms100=rate(active) if active else None,declared_reference_spans_13_29_and_40_43=rate(fixed) if fixed else None,quant_error_raw=dict(max_abs=float(abs(err).max()),rms=float(np.sqrt(np.mean(err**2))),clipped_low=int(np.sum((l+10)*16<0)),clipped_high=int(np.sum((l+10)*16>255))),normalized_global_clamp_error=dict(max_abs=float(abs(nerr).max()),rms=float(np.sqrt(np.mean(nerr**2)))),all_zero_blocks=sum(r['pcm_all_zero'] for r in rows),blocks=rows)
    return result

def main():
    ap=argparse.ArgumentParser();ap.add_argument('--rice',action='store_true');ap.add_argument('--goldens',action='store_true');ap.add_argument('--output',type=pathlib.Path,default=pathlib.Path('firmware/build/whisper-feature-benchmark'));ap.add_argument('pcm',nargs='*',type=pathlib.Path);args=ap.parse_args();args.output.mkdir(parents=True,exist_ok=True)
    asset=args.output/'mel_filters.npz'
    if not asset.exists():
        data=urllib.request.urlopen(URL,timeout=30).read(1048577)
        if len(data)>1048576:raise ValueError('unexpectedly large filter asset')
        asset.write_bytes(data)
    data=asset.read_bytes()
    if hashlib.sha256(data).hexdigest()!=EXPECTED_MEL_SHA256:raise ValueError('pinned filter SHA256 mismatch')
    mel=np.load(asset,allow_pickle=False)['mel_80'].astype(np.float32)
    assert mel.shape==(80,201) and np.isfinite(mel).all()
    torch.set_num_threads(1)
    if args.goldens:goldens(mel,args.output)
    files=args.pcm or [pathlib.Path('firmware/build/spp-quality-call2/Llamada_993792972914404421.pcm'),pathlib.Path('firmware/build/dsp-incoming-quality/Llamada_1209037632549161447.pcm')]+sorted(pathlib.Path('firmware/build/dsp-off-quality').glob('Llamada_*.pcm'))
    results=[benchmark(f,mel,args.output) for f in files]
    if args.rice:rice_benchmark(results,files,mel,args.output)
    o=dict(method=dict(pinned_openai_commit=PIN,mel_asset_url=URL,mel_sha256=hashlib.sha256(data).hexdigest(),stft='torch400 FFT/hop160/periodicHann/start reflect/tail zero; emit N8//80',resampler='linear2x normalized PCM /32768; EOS lastnext=0; declared host algorithm to match ESP, not verified firmware or ffmpeg',quantization='floor((log10energy+10)*16+0.5), clip0..255',normalization='global recording max-8 clamp; (log+4)/4; must recompute per ASR chunk in production',framing='experimental independent8frames=80ms, first80B + delta4(-7..7), sentinel8+literal8 LSB nibbles; proposed32B header',rice='alternative unchangedq8 independent8frames; spatial/temporal/clip2D/JPEG-LS+zigzag Ricek0..7 bestperblock; quotient>=15 =>15ones+literal8;1Bmetadata+32Bheader; firstframe predicted too',rates='include32B per block, partial tail actualduration; zlib diagnostic reference only',active='rms>=100 rawPCM per80ms; supplements ALL-block and fixed13..29+40..43 baseline spans; zero windows retained in whole/fixed',privacy='local PCM, no external upload, no model downloads',limits='offline entire recording STFT/global clamp; no firmware timing, ASR, WER, hallucination, quality or transport stability validation; incoming file includes known gapfill; DSPoff files are raw-received fragments, not concatenated'),tests=tests(),results=results)
    (args.output/'metrics.json').write_text(json.dumps(o,indent=2));print(json.dumps(dict(method=o['method'],tests=o['tests'],results=[{k:v for k,v in r.items() if k!='blocks'} for r in results]),indent=2))

if __name__=='__main__':main()
