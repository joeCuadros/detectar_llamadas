# ASR distribuido: características en ESP32 y reconocimiento en móvil

Fecha:2026-10-03. Investigación y decisión de dirección; **sin implementar ASR, codec, firmware, APK ni hardware**. Corrige la afirmación demasiado restrictiva de que todo ASR necesariamente debe recibir waveform PCM.

## 1. Conclusión

**Feature-first es técnicamente válido si el frontend coincide exactamente con el modelo y existe un adaptador de entrada.** No requiere reconstruir waveform para ASR. Los26mel HTK/log natural/13MFCC actuales no se pueden introducir directamente en Whisper ni en el modelo Vosk español seleccionado. Esa incompatibilidad concreta no invalida la arquitectura distribuida.

ETSI DSR distribuye frontend en terminal y reconocimiento remoto; RFC3557 transporta pares de vectores cuantizados de20ms en96bits:4.8kbit/s antes de cabeceras. Es un precedente histórico con codec/formato propios, **no un adaptador universal de Whisper**. [ETSI DSR](https://portal.etsi.org/stq/kta/dsr/dsr.asp), [RFC3557](https://www.rfc-editor.org/rfc/rfc3557.html).

## 2. Whisper: puede aceptar mel, la red sigue en el teléfono

Whisper combina frontend espectral con encoder/decoder Transformer y convoluciones iniciales. El API Python admite un tensor mel en `decode(model, mel)`/`model.embed_audio(mel)`; pasar características evita repetir frontend, **no evita encoder/decoder neuronal**. [Paper original](https://arxiv.org/abs/2212.04356), [modelo oficial](https://github.com/openai/whisper/blob/main/whisper/model.py), [decoding](https://github.com/openai/whisper/blob/main/whisper/decoding.py).

Contrato a reproducir:16kHz, FFT400/hop160, Hann periódica, centrado/padding STFT idénticos, potencia y filtros mel Slaney oficiales80 o128 según modelo. Usar filtros versionados y el orden exacto de frames; `log10(max(mel,1e-10))`, clamp al máximo global−8 y `(x+4)/4`. **No ln ni HTK26 ni DCT13.** Resample8k→16k no recupera banda perdida. [Frontend oficial](https://github.com/openai/whisper/blob/main/whisper/audio.py).

En **whisper.cpp v1.7.6**, `whisper_set_mel`/`whisper_set_mel_with_state` permiten mel externo; código valida dimensiones. `whisper_full_with_state` calcula frontend si `n_samples>0`; con mel cargado válido se estudia `samples=nullptr,n_samples=0`. Ensayo inicial: VAD apagado y token timestamps apagados porque esas rutas pueden depender de waveform. Validar duración real, padding, layout/stride, valores finitos y lifecycle del state; no asumir que una llamada API exitosa garantiza transcripción. JNI del ejemplo Android recibe PCM: requiere adaptador nativo explícito. [Header fijado](https://github.com/ggml-org/whisper.cpp/blob/v1.7.6/include/whisper.h), [implementación fijada](https://github.com/ggml-org/whisper.cpp/blob/v1.7.6/src/whisper.cpp).

Un tensor80×3000float32 para30s ocupa960000B: buffer en **móvil**, no ESP32. Puede calcularse normalización global en el móvil sobre energías/log-mel recibidos para evitar retener30s en ESP32; exige igualdad numérica contra el frontend seleccionado, no una normalización distinta improvisada. Licencias OpenAI Whisper y whisper.cpp:MIT, mantener avisos de repositorios al integrar.

## 3. Vosk/Kaldi: ruta posible, no plug-and-play

El API Vosk público `AcceptWaveform` recibe PCM. Kaldi dispone de `OnlineFeatureInterface`/`OnlineMatrixFeature` para features, pero integrar esa vía al recognizer Vosk requiere adaptador C++/JNI propio y respetar CMVN, contexto e i-vector/configuración del modelo, no sólo envolver una matriz. [Vosk API](https://github.com/alphacep/vosk-api), [Kaldi online features](https://kaldi-asr.org/doc/group__onlinefeat.html).

Configuración verificada del ZIP oficial **vosk-model-small-es-0.42**, por lectura de archivos de configuración sin descargar íntegramente el modelo (~39.8MB): `mfcc.conf`16kHz,40mel,40cepstra, low20/high7600, use-energy=false, allow-upsample/allow-downsample=true. Otros parámetros deben obtenerse de su versión exacta de código/configuración: **no inventar defaults**. No compatible directamente con13MFCC stage1. [Modelos oficiales](https://alphacephei.com/vosk/models), [ZIP español](https://alphacephei.com/vosk/models/vosk-model-small-es-0.42.zip). Vosk/Kaldi usan Apache2; verificar y conservar licencia del modelo concreto antes de distribuirlo.

## 4. Presupuesto de transporte: features no siempre ahorran

### Precisiones de contratos y adaptadores

Whisper mel usa layout **mel-major** `band*n_frames+frame`. En v1.7.6, `set_mel` inicializa longitud asignada/original a la recibida; duración/padding real deben probarse con goldens para no confundir frames válidos con padding. Véanse [set_mel3586–3603](https://github.com/ggml-org/whisper.cpp/blob/v1.7.6/src/whisper.cpp#L3586-L3603) y [full6221–6236](https://github.com/ggml-org/whisper.cpp/blob/v1.7.6/src/whisper.cpp#L6221-L6236). FFT400 **no puede sustituirse por FFT512** sin cambiar frontend; FFT256 actual tampoco es reutilizable tal cual.

Kaldi defaults de código (no valores leídos del ZIP): ventana25ms/hop10ms, preemphasis0.97, dither1, remove-DC=true, Povey, potencia y FFT512 redondeada a potencia2, snip_edges=true; lifter22/htk_compat=false. Deben fijarse explícitamente y comprobarse contra versión del recognizer. [feature-window.h](https://github.com/kaldi-asr/kaldi/blob/master/src/feat/feature-window.h), [feature-mfcc.h](https://github.com/kaldi-asr/kaldi/blob/master/src/feat/feature-mfcc.h). `OnlineIvectorFeature` acepta base `OnlineFeatureInterface`, por lo que adaptación en móvil puede operar sin waveform; `OnlineMatrixFeature` retiene matriz completa, **no es una cola de red**. [Online i-vector](https://github.com/kaldi-asr/kaldi/blob/master/src/online2/online-ivector-feature.h).

No inferir CNN/TDNN-F concreto del modelo pequeño español sin inspeccionar `final.mdl`. Los papers describen herramientas/arquitecturas, no certifican ese checkpoint: [Kaldi/Povey2011](https://www.danielpovey.com/files/2011_asru_kaldi.pdf), [TDNN2015](https://www.danielpovey.com/files/2015_interspeech_multisplice.pdf). Licencias de código verificadas por la investigación: [Vosk Apache2](https://github.com/alphacep/vosk-api/blob/master/COPYING), [Kaldi Apache2](https://github.com/kaldi-asr/kaldi/blob/master/COPYING), [Whisper MIT](https://github.com/openai/whisper/blob/main/LICENSE), [whisper.cpp MIT](https://github.com/ggml-org/whisper.cpp/blob/v1.7.6/LICENSE). Licencia del modelo sigue siendo comprobación independiente antes de distribución.

Cálculo del proyecto para100frames/s, kB decimales, **sin cabeceras/CRC/escala**:

| Representación | kB/s |
|---|---:|
|PCM16 mono8k|16|
|IMA ADPCM4bit8k|≈4 más estado de bloques|
|13MFCC float32|5.2|
|40MFCC float32/float16/int8|16 /8 /4|
|80mel float32/float16/int8|32 /16 /8|
|128mel int8|12.8|

SPP bajo SCO observó6–10kB/s con congestión: **80mel int8 ya es arriesgado**, no margen garantizado;40MFCC int8 merece estudiar calidad/adaptador. Cuantizar requiere escalas/clipping versionados, dequantización y WER, no asumir que int8 conserva reconocimiento. No transmitir MFCC+mel+ADPCM todos a100Hz.

## 5. Arquitectura candidata y gates de validación

`PCM HFP → frontend ESP32 ajustado al modelo → features cuantizadas + sesión/secuencia/offset/gap/CRC → móvil dequantiza/normaliza → encoder/decoder ASR → texto → clasificador contextual`.

ESP realiza FFT/filtros, no toda la red; ahorro energético/latencia debe medirse. Gaps son discontinuidades explícitas, no silencio natural. EOS tiene entrega reservada. Adaptar resampling/centrado/fin de sesión requiere buffers acotados y no interferir con HFP.

1. Elegir modelo/versiones y frontend; goldens independientes host contra ESP32.
2. Sobre **mismo audio y modelo**, comparar frontend nativo vs features externas **sin cuantizar**: matrices, tokens, WER/CER en corpus español telefónico autorizado.
3. Añadir cuantización/compression y medir error de matriz, clipping, WER/CER/solicitudes sensibles; validar fragmentación/CRC/gaps/EOS y dos llamadas.
4. Medir bytes/s con overhead, pérdidas, cola, CPU/energía/latencia en POCO+ESP32; no prometer mejora antes del ensayo.

[Skogstad/Svendsen2005](https://www.isca-archive.org/interspeech_2005/skogstad05_interspeech.pdf) estudia combinar codificación y residuos de features en ASR distribuido; es una idea de comparación, **no evidencia de que IMA ADPCM garantice WER** en este sistema.

## 6. Decisión vigente

Priorizar **validación feature-first**, sin descartar entrada directa de features. Pausar ADPCM como camino principal de ASR mientras se discrimina frontend/adaptador y presupuesto. ADPCM previamente aprobado queda como fallback/grabación opcional sujeto a calidad y consentimiento; no implementado. No hay modelos instalados ni promesa de reconocimiento correcto. Stage1 actual sigue sirviendo como frontend acústico experimental, no como entrada ASR compatible.
