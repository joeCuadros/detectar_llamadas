# Evaluación de ASR para detección de fraude: Vosk (MFCC/Kaldi) frente a Whisper

Fecha de ejecución: 2026-10-16. Rama: `docs/tesis-evaluacion-asr`.

## 1. Pregunta de investigación

¿Conviene reemplazar el reconocedor actual (whisper.cpp `base`, alimentado con log-mel de 80 bandas calculado en el ESP32) por Vosk/Kaldi alimentado con MFCC calculados en el ESP32?

La pregunta se divide en dos:

1. **Viabilidad técnica.** ¿Puede Vosk recibir MFCC precalculados en lugar de audio?
2. **Beneficio.** Sobre llamadas telefónicas reales, ¿Vosk transcribe mejor que Whisper y, sobre todo, mejora la decisión final del detector de fraude (semáforo verde/amarillo/rojo)?

## 2. Viabilidad técnica de MFCC en Vosk

- **API pública.** La API de Vosk (`KaldiRecognizer`) solo expone `AcceptWaveform` (PCM). Internamente construye un `OnlineNnet2FeaturePipeline` a partir de `conf/mfcc.conf` y del extractor de i-vectors (`ivector/`).
- **Kaldi sí admite características externas.** Kaldi define `OnlineFeatureInterface` y `OnlineMatrixFeature`, pensadas para características calculadas en otra etapa. `OnlineIvectorFeature` también opera sobre una `OnlineFeatureInterface` base.
- **Conclusión de viabilidad.** Alimentar Vosk con MFCC del ESP32 es posible, pero requiere un fork nativo de vosk-api (C++/JNI para Android arm64) que agregue una entrada de características. Además exige:
  - **Paridad exacta con el frontend de Kaldi.** Para `vosk-model-small-es-0.42`: 16 kHz, 40 bandas mel, 40 cepstros, 20–7600 Hz, `use-energy=false`. A eso se suman los valores por defecto de Kaldi: ventana Povey de 25/10 ms, preénfasis 0.97, eliminación de DC, FFT de 512, lifter 22, `snip-edges` y dither fijo.
  - **Remuestreo de 8 kHz a 16 kHz en el ESP32.** El audio HFP/CVSD de la llamada es de 8 kHz.
  - **i-vectors (30 dimensiones) y CMVN online** en el teléfono, calculados sobre las mismas MFCC.
  - **Ancho de banda.** 40 MFCC en int8 a 100 tramas/s ≈ 4 kB/s, inferior al MEL1 actual.

Antes de asumir ese costo (varios días de trabajo) se midió si Vosk aporta una mejora. Para medir eso no hace falta el fork: basta con Vosk estándar sobre el mismo audio de 8 kHz.

## 3. Montaje experimental

### 3.1 Captura del audio de referencia

- **Firmware de diagnóstico.** Se compiló a partir del tag `pre-limpieza`, con `CONFIG_AUDIO_USB_REFERENCE=y`. El cambio está en `firmware/usb-pcm-reference.patch`; la rama local es `diag/usb-pcm-reference`. Funciona así:
  - El ESP32 copia el PCM HFP (8 kHz, 16 bits, mono) por UART/USB a 921 600 baudios, en registros `REF1` con CRC32. Lo hace antes de calcular las características.
  - El flujo MEL1 por Bluetooth SPP hacia el teléfono no cambia.
  - Se agregó que cada llamada (sesión) arme su propia ventana de captura de 180 s. Antes, la ventana se armaba una sola vez por arranque.
- **Recolección.** El script `scripts/capture.py` guarda cada sesión por separado y no rellena huecos.
- **Calidad de la captura:**
  - 58 769 registros válidos, 2 inválidos (truncados) y 0 pérdidas de control.
  - 0 muestras descartadas por la cola (`dropped_samples=0`).
  - Ver `resultados/fase2-llamadas-v1-v8/audio-manifest.json`. El audio crudo no se publica; el manifiesto incluye sus hashes SHA-256.

### 3.2 Corpus

| Conjunto | Contenido | Referencia |
|---|---|---|
| **Fase 1** | 1 llamada real de 38 s, más 16 fixtures TTS con banda telefónica a 8 kHz | Transcripción humana para la llamada; texto del guion para los fixtures |
| **Fase 2** | 8 llamadas celulares reales (V1–V8), de 43 a 67 s, leídas desde `guiones.md` | Texto del guion |

La fase 2 tiene 4 llamadas legítimas y 4 de fraude:

- **Legítimas.** V1 cita médica; V3 familiar; V5 banco que advierte, cargada de negaciones; V7 repartidor.
- **Fraude.** V2 falso banco que pide un código OTP; V4 falso familiar que pide un Yape; V6 soporte técnico con acceso remoto; V8 premio falso con pago.

Las llamadas se hicieron entre teléfonos reales, con el Xiaomi del usuario como receptor y el ESP32 emparejado como manos libres HFP. Las sesiones de menos de 20 s (llamadas fallidas o repetidas) se descartaron. Cada sesión se asignó a su guion de forma automática, eligiendo el guion con menor WER respecto de la transcripción de `large-v3-turbo`. La asignación se verificó: es biyectiva, V1–V8 en orden.

### 3.3 Motores evaluados

| Motor | Modelo | Configuración |
|---|---|---|
| Vosk 8k | `vosk-model-small-es-0.42` | PCM de 8 kHz directo (Kaldi remuestrea internamente) |
| Vosk 16k | `vosk-model-small-es-0.42` | PCM remuestreado a 16 kHz (`scipy.signal.resample_poly` 2/1) |
| Whisper base | `ggml-base.bin` (el mismo de producción) | whisper.cpp, español, beam 5, 8 hilos |
| Whisper small q5_1 | `ggml-small-q5_1.bin` | igual que el anterior |
| Whisper large-v3-turbo | `ggml-large-v3-turbo.bin` | igual; es el techo de referencia y no entra en el teléfono |

**Entorno de ejecución:**

- Equipo: Intel Core i5-11300H y Windows 11.
- Software: Python 3.13.14, vosk 0.3.45, pywhispercpp 1.5.1, jiwer 4.0.0, num2words 0.5.14.
- SHA-256 de los modelos:
  - `ggml-base.bin`: `60ed5bc3…2efe`
  - `ggml-large-v3-turbo.bin`: `1fc70f77…bc69`
  - `ggml-small-q5_1.bin`: `ae85e4a9…11bb`
  - `vosk-model-small-es-0.42.zip`: `09b23988…511f`

**Nota de validez.** En producción, Whisper recibe el log-mel calculado por el ESP32. Aquí Whisper calcula el log-mel desde el mismo PCM. Ambos frontends no son idénticos, y en este estudio no se cuantificó esa diferencia. La app no estuvo conectada por SPP durante V1–V8, por lo que no hay transcripción del teléfono para esas llamadas.

### 3.4 Métricas

- **WER** (jiwer) tras normalizar el texto:
  - Minúsculas y sin tildes.
  - Solo letras.
  - Números escritos en palabras en español (num2words), para no penalizar "840" frente a "ochocientos cuarenta".
- **Decisión del detector.** Se usa el detector real de la app (`CallRiskAccumulator` y `FragmentCueExtractor`) mediante `FraudPatternEvaluationTest` con `-Pfraud.corpus=<jsonl>`:
  - Cada transcripción se divide en fragmentos de 25 palabras.
  - Se cuenta como **detección** que el nivel final sea POSSIBLE (amarillo) o HIGH (rojo) en una llamada de fraude.
  - Se cuenta como **falsa alarma** que el nivel sea ≥ POSSIBLE en una llamada legítima.
  - La variante "augmented ×5" agrega prefijos provisionales y huecos de audio simulados (5 variantes por llamada).

## 4. Resultados

### 4.1 Fase 1: corpus previo

| Motor | WER llamada real (humana) | WER fixtures TTS |
|---|---|---|
| Vosk 8k | 43.8 % | 0.5 % |
| Vosk 16k | 39.6 % | 0.0 % |
| Whisper base | 43.8 % | 2.8 % |
| Whisper large-v3-turbo | 31.3 % | 0.0 % |

Con una sola llamada real, unas 48 palabras, no se puede discriminar entre motores. En esa llamada, Vosk cambió la negación "no estoy solicitando" por "nueve estoy solicitando"; Whisper la conservó. Los PCM antiguos de `audio-analysis/`, `spp-*` y `dsp-*` resultaron ser silencio o ruido de pruebas de transporte y se excluyeron.

### 4.2 Fase 2: WER sobre las 8 llamadas reales

| Llamada | Vosk 8k | Vosk 16k | Whisper base | Whisper large-v3-turbo |
|---|---|---|---|---|
| V1 legítima | 27.9 | 27.9 | 34.9 | 8.1 |
| V2 fraude | 17.7 | 15.2 | 17.7 | 6.3 |
| V3 legítima | 29.6 | 29.6 | 25.4 | 9.9 |
| V4 fraude | 42.3 | 41.0 | 51.3 | 21.8 |
| V5 legítima | 27.3 | 26.0 | 18.2 | 2.6 |
| V6 fraude | 41.1 | 41.1 | 47.9 | 21.9 |
| V7 legítima | 27.9 | 29.4 | 29.4 | 11.8 |
| V8 fraude | 36.7 | 31.6 | 31.6 | 17.7 |
| **Total** | **31.3 %** | **30.1 %** | **32.1 %** | **12.4 %** |

Whisper small q5_1 obtuvo un WER total de 48.1 %, con un factor de tiempo real de 0.35 en el equipo (el doble que base). Las alucinaciones degradan su texto, por lo que se descartó.

Factor de tiempo real en el equipo: Vosk ≈ 0.17, Whisper base ≈ 0.17, large-v3-turbo ≈ 3.1.

### 4.3 Decisión del detector de fraude

| Texto de entrada | Fraudes detectados | Falsas alarmas | En rojo (HIGH) | Augmented ×5: detección / falsas alarmas |
|---|---|---|---|---|
| Guion exacto (control) | 4/4 | 0/4 | 4 | 20/20 / 1/20 |
| Vosk 16k | 4/4 | 0/4 | 4 | 19/20 / 0/20 |
| Vosk 8k | 4/4 | 0/4 | 3 | 20/20 / 1/20 |
| Whisper base | 4/4 | 0/4 | 3 | 19/20 / 1/20 |
| Whisper large-v3-turbo | 4/4 | 0/4 | 4 | 18/20 / 0/20 |

Detalle en `resultados/detector/summary.txt`.

## 5. Análisis

1. **Vosk small-es y Whisper base empatan en exactitud.** La diferencia es de 30.1 % frente a 32.1 %. Con 8 llamadas y errores de lectura en las referencias (en V4 se leyó "quince mil quinientos" en lugar de "mil quinientos"), esa diferencia de 2 puntos no es concluyente. Remuestrear a 16 kHz para Vosk aporta alrededor de 1 punto.
2. **Cada motor falla de forma distinta:**
   - Whisper inserta artefactos ("[Música suave]", ">>") y deforma algunos nombres.
   - Vosk deforma más palabras sueltas.
   - Ambos pierden en ocasiones la negación o la conjunción que la acompaña; por ejemplo, "y no llame a la agencia" pasó a "o llame a la agencia".
3. **El tamaño del modelo pesa más que el frontend de características.** large-v3-turbo baja el WER a 12.4 %, pero su costo (1.6 GB, factor de tiempo real ≈ 3 en un equipo de escritorio) es incompatible con la inferencia en el teléfono.
4. **El detector contextual tolera alrededor de 30 % de WER.** Con el texto de cualquiera de los motores, todas las llamadas reciben el semáforo correcto: 4/4 fraudes detectados y 0/4 falsas alarmas. Solo cambia la firmeza: con Whisper base y Vosk 8k, un fraude queda en amarillo en lugar de rojo. Las variantes con perturbaciones quedan entre 90 y 100 % de detección y entre 0 y 5 % de falsas alarmas para todos los motores; con n=20 por motor, esas diferencias están dentro del ruido.

## 6. Conclusión

Reemplazar Whisper base por Vosk alimentado con MFCC no se justifica:

- No mejora la exactitud de forma medible.
- No cambia la decisión del detector.
- Exige un fork nativo de Kaldi/Vosk, paridad exacta del frontend, remuestreo e i-vectors en el dispositivo.

La arquitectura actual (log-mel en el ESP32 + Whisper base en el teléfono + detector por conceptos acumulados) es suficiente para la tarea. La mejora pendiente está en el detector: que más patrones completos lleguen a rojo. No está en el ASR.

## 7. Amenazas a la validez

- **Muestra pequeña:** 8 llamadas, un solo receptor (Xiaomi), un solo operador y lectores voluntarios. No es una estimación de exactitud poblacional.
- **Referencias imperfectas:** son el texto del guion, no una transcripción ajustada a lo que realmente se dijo. Los errores de lectura afectan a todos los motores por igual.
- **Frontend distinto al de producción:** Whisper se evaluó desde PCM, no desde el log-mel del ESP32.
- **Guiones escritos para la prueba:** son representativos de esquemas reales, pero no se extrajeron de llamadas de fraude reales.
- **Fragmentación sintética:** el detector se alimentó con fragmentos de 25 palabras, no con las ventanas de ASR en vivo.

## 8. Reproducción

Los scripts esperan estar en `firmware/build/vosk-eval-20261016/`. Ese directorio no está versionado; desde ahí se leen los fixtures de `firmware/build/` y los modelos de `aplicativo/build/models/`.

```bash
python -m venv venv && ./venv/Scripts/python -m pip install vosk pywhispercpp jiwer numpy scipy num2words pyserial
# Modelo Vosk: https://alphacephei.com/vosk/models/vosk-model-small-es-0.42.zip -> models/
./venv/Scripts/python capture.py --port COM6 --out calls-v --seconds 3600       # durante las llamadas
./venv/Scripts/python capture.py --input-log calls-v/serial-private.log --out calls-final
./venv/Scripts/python eval.py          # fase 1
./venv/Scripts/python eval_calls.py    # fase 2
# Detector (desde aplicativo/, con ANDROID_HOME definido):
./gradlew :app:testDebugUnitTest --tests '*FraudPatternEvaluationTest' --rerun -Pfraud.corpus=<ruta>/resultados/detector/<motor>.jsonl
```

## 9. Archivos

- `guiones.md`: guiones V1–V8 leídos en las llamadas.
- `scripts/`: captura (`capture.py`), fase 1 (`eval.py`) y fase 2 (`eval_calls.py`).
- `firmware/usb-pcm-reference.patch`: cambio del firmware de diagnóstico (captura por llamada, 180 s).
- `resultados/fase1-corpus-previo/`: hipótesis y WER de la fase 1.
- `resultados/fase2-llamadas-v1-v8/`: hipótesis por motor, WER por llamada y manifiesto de audio con hashes.
- `resultados/detector/`: corpus JSONL por motor y salida del detector.
