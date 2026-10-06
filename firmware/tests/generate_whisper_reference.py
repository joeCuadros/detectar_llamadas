import numpy as np, pathlib, hashlib
root=pathlib.Path.cwd(); asset=root/'firmware/build/whisper-feature-benchmark/mel_filters.npz'; m=np.load(asset)['mel_80']; assert m.shape==(80,201)
assert hashlib.sha256(asset.read_bytes()).hexdigest()=='7450ae70723a5ef9d341e3cee628c7cb0177f36ce42c44b7ed2bf3325f0f6d4c'
def fl(x):
    s=format(float(x),'.9g'); return s+('.0' if not any(t in s for t in '.eE') else '')+'f'
bands=[];weights=[]
for k in range(201):
    b=np.flatnonzero(m[:,k]); assert len(b)<=2
    bands.append(list(b)+[255]*(2-len(b))); weights.append([m[j,k] for j in b]+[0]*(2-len(b)))
text='/* Generated from OpenAI Whisper 86098128c0b4f24f0e2aa2994de830614b474227\n * assets/mel_filters.npz SHA256 7450ae70723a5ef9d341e3cee628c7cb0177f36ce42c44b7ed2bf3325f0f6d4c.\n * Slaney80 / FFT400, asset MIT. Exact nonzero float32 coefficients, sparse by bin. */\n#ifndef WHISPER_SLANEY80_H\n#define WHISPER_SLANEY80_H\n#include <stdint.h>\nstatic const uint8_t whisper_slaney_band[201][2]={\n'+',\n'.join('{'+','.join(map(str,b))+'}' for b in bands)+'\n};\nstatic const float whisper_slaney_weight[201][2]={\n'+',\n'.join('{'+','.join(map(fl,w))+'}' for w in weights)+'\n};\n#endif\n'
(root/'firmware/main/whisper_slaney80.h').write_text(text)
# Independent double direct DFT400, NOT Bluestein/power2 FFT backend.
n=np.arange(400); D=np.exp(-2j*np.pi*np.outer(np.arange(201),n)/400);hann=.5-.5*np.cos(2*np.pi*n/400)
rng=np.random.default_rng(938); inputs=[np.zeros(400), .25*np.sin(2*np.pi*440*n/16000), np.eye(1,400,203)[0]*.75,rng.integers(-16000,16000,400)/32768]
inputs=np.asarray(inputs,dtype=np.float32)
y=np.asarray([D@(x.astype(float)*hann) for x in inputs]); logs=np.log10(np.maximum((y.real**2+y.imag**2)@m.astype(float).T,1e-10))
def arr(name,a):
    a=np.asarray(a); shape=''.join('['+str(x)+']' for x in a.shape)
    def nested(a): return '{'+','.join(nested(v) if np.ndim(v) else fl(v) for v in a)+'}'
    return 'static const float '+name+shape+'='+nested(a)+';\n'
text='/* Generated numerical goldens: double DFT400, no shared Bluestein implementation. */\n#ifndef WHISPER_REFERENCE_VECTORS_H\n#define WHISPER_REFERENCE_VECTORS_H\n'+arr('whisper_reference_windows',inputs)+arr('whisper_reference_fft',np.stack((y.real,y.imag),axis=-1))+arr('whisper_reference_logmel',logs)+'#endif\n'
(root/'firmware/main/whisper_reference_vectors.h').write_text(text)
print('generated sparse asset and double DFT400 four goldens')
