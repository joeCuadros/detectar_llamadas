# ASR español con entrada externa de características: alternativas

Fecha de consulta: **2026-10-04**. Investigación, no selección definitiva ni implementación Android/firmware. No se descargaron pesos ni se enviaron audios de usuario. Los resultados de fabricantes no constituyen validación en nuestras llamadas telefónicas de 8 kHz.

## Conclusión operativa

Mantener Whisper multilingual pequeño como referencia de integración directa; probar **Canary-180M-Flash** como alternativa de 182 M parámetros y **Parakeet-TDT-0.6B-v3** como referencia de calidad más pesada. **Qwen3-ASR-0.6B** es alternativa de escritorio, no primera elección Android. Vosk/Kaldi externo es viable si se necesita MFCC, pero exige una integración distinta. No hay un único frontend MFCC/log-mel válido para todos.

“Recibe características” significa que existe una entrada neuronal de matrices demostrada por código. Una API llamada `AcceptWaveform` no satisface ese requisito. Se necesita invocar el encoder/modelo directamente o añadir un adaptador nativo; conservar longitudes, máscaras, controles de idioma y estado del decoder.

## Priorización y límites

| Prioridad | Modelo español | Entrada externa real | Licencia pesos | Viabilidad para este proyecto |
|---|---|---|---|---|
| Referencia | Whisper tiny/base/small **multilingual**, no `.en` | Log-mel específico, entrada encoder | MIT | Integración más directa; Android requiere medición, no garantía de tiempo real |
| 1 alternativa | Canary-180M-Flash | Encoder ONNX `x` + `x_len`, 128 bandas | CC-BY-4.0 | Export INT8 sherpa disponible; ~198 MB de encoder/decoder según documentación; candidato local más razonable que 600 M |
| 2 alternativa | Parakeet-TDT-0.6B-v3 | Encoder features + lengths, luego predictor/joiner TDT | CC-BY-4.0 | Español y ONNX INT8 disponibles; 600 M, más RAM/cómputo; usar primero escritorio |
| 3 alternativa | Qwen3-ASR-0.6B | `input_features` + máscaras + IDs de contexto | Apache-2.0 | 128 mel y generación autoregresiva; ruta oficial PyTorch/vLLM, port Android no demostrado aquí |
| 4, si se exige MFCC | Vosk español pequeño / Kaldi adaptado | `OnlineFeatureInterface` + i-vectors | Apache-2.0 para modelo pequeño | Ligero, pero API pública recibe onda; fork/adaptador nativo necesario |

La priorización es inferencia de ingeniería, no ranking de exactitud entre datasets diferentes.

## Canary-180M-Flash: contrato verificable

La [ficha oficial NVIDIA](https://huggingface.co/nvidia/canary-180m-flash) declara español, alemán, francés e inglés, arquitectura FastConformer + decoder Transformer y 182 M parámetros. Publica **WER español 3,31% en Common Voice 16.1**, no en telefonía. Licencia CC-BY-4.0. Los números RTFx del fabricante no se trasladan al POCO.

El [exportador oficial del runtime sherpa](https://github.com/k2-fsa/sherpa-onnx/blob/master/scripts/nemo/canary/export_onnx_180m_flash.py) comprueba:

- 16.000 Hz; 25 ms de ventana, 10 ms de salto;
- Hann, FFT 512, **128 bandas**;
- normalización `per_feature`; subsampling del encoder = 8;
- encoder: entradas `x`, `x_len`; salidas `enc_states`, `enc_len`, `enc_mask`.

El [ejemplo directo ONNX](https://github.com/k2-fsa/sherpa-onnx/blob/master/scripts/nemo/canary/test_180m_flash.py) usa features `[1,T,128]` y longitud INT64. Su frontend de referencia `kaldi-native-fbank` configura dither=0, remove_dc_offset=false, Hann, low_freq=0, num_bins=128, is_librosa=true. **No es nuestro HTK-MFCC genérico.** Normaliza por banda sobre el segmento: `(x-mean)/(std+1e-5)`; el ejemplo NumPy usa `std` poblacional. Ventaneo, bordes y normalización deben contrastarse con el runtime elegido, no sustituirse a ciegas por SciPy.

El decoder recibe IDs `[token_id, posición]` INT32, seis cachés iniciales `[1,0,1024]`, estados y máscara del encoder. El prompt incluye startofcontext/startoftranscript/emo undefined, **es como origen y es como destino**, pnc/nopnc, noitn, notimestamp y nodiarize. EOS es `endoftext`. Así evita convertir accidentalmente la transcripción española en traducción inglesa. Ver [implementación del modelo](https://github.com/k2-fsa/sherpa-onnx/blob/master/sherpa-onnx/csrc/offline-canary-model.cc).

La [documentación de despliegue](https://k2-fsa.github.io/sherpa/onnx/nemo/canary.html) confirma pesos INT8 (~127 MB encoder + 71 MB decoder) y ejemplos CPU; no identifica nuestro teléfono ni demuestra rendimiento Android. Paquete oficial: [release INT8](https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-nemo-canary-180m-flash-en-es-de-fr-int8.tar.bz2).

**Confianza:** el decoder devuelve logits. Registrar log-probabilidad del token elegido, entropía y terminación EOS es viable. Eso NO es automáticamente probabilidad calibrada de palabra correcta. El wrapper de alto nivel puede no exponer esos valores: el probe directo debe conservarlos.

**Límite online:** `per_feature` utiliza estadísticas de un segmento; no equivale a normalización causal de cada frame. Mantener frontend ESP crudo + normalización de bloques en celular evita recalcular FFT, pero hay que medir latencia y fronteras. No declarar streaming nativo sin prueba.

## Parakeet-TDT-0.6B-v3

La [ficha oficial](https://huggingface.co/nvidia/parakeet-tdt-0.6b-v3) identifica 600 M parámetros, 25 idiomas incluido español y CC-BY-4.0. Reporta **WER español FLEURS es_419=3,45% y MLS=4,39%**. Son métricas de corpus, no garantía de llamadas.

El [processor_config oficial](https://huggingface.co/nvidia/parakeet-tdt-0.6b-v3/blob/main/processor_config.json) fija 128 mel, 16 kHz, FFT512, win400 y hop160, preemphasis0,97. El [frontend Transformers](https://github.com/huggingface/transformers/blob/main/src/transformers/models/parakeet/feature_extraction_parakeet.py) usa Hann simétrica, Slaney/librosa, potencia y log natural con guard; normaliza por banda temporal excluyendo padding. En esa implementación la varianza es muestral (`N-1`), por lo que no mezclarla automáticamente con normalización NumPy del ejemplo Canary.

La [implementación ONNX sherpa](https://github.com/k2-fsa/sherpa-onnx/blob/master/sherpa-onnx/csrc/offline-transducer-nemo-model.cc) recibe features y longitud; la conversión interna puede transponer ejes. Predictor y joiner producen logits para búsqueda TDT y duración. [Ejemplo C oficial con paquete v3 INT8](https://github.com/k2-fsa/sherpa-onnx/blob/master/sherpa-onnx/c-api/docs/offline-asr.dox) confirma disponibilidad; C público continúa recibiendo onda, no matriz externa.

**Confianza y coste:** acceso a logits de joiner permite estudiar posteriors/entropía con tratamiento separado de blank y duración. No llamar a softmax “confianza de palabra” sin agregación y calibración. Inferencia Android y RAM pico no medidas: 600 M puede ser excesivo para primera implementación móvil. No atribuir resultados v2 inglés al v3 español.

## Qwen3-ASR-0.6B

La [ficha oficial Qwen](https://huggingface.co/Qwen/Qwen3-ASR-0.6B) y [reporte de enero 2026](https://arxiv.org/abs/2601.21337) incluyen español en una familia multilingüe; licencia Apache-2.0. Evitar citar sus medias de varios idiomas como WER específico de español. Los datos de throughput con concurrencia/vLLM no describen un móvil.

El [preprocessor original](https://huggingface.co/Qwen/Qwen3-ASR-0.6B/blob/main/preprocessor_config.json) usa WhisperFeatureExtractor: 128 mel, hop160, FFT400, dither0. La [variante integrada HF](https://huggingface.co/Qwen/Qwen3-ASR-0.6B-hf/blob/main/processor_config.json) especifica 16 kHz y padding temporal vinculado a n_window50. El [frontend](https://github.com/huggingface/transformers/blob/main/src/transformers/models/qwen3_asr/feature_extraction_qwen3_asr.py) define su contrato; pinnear una variante/revisión antes de implementar.

La [implementación Qwen](https://github.com/QwenLM/Qwen3-ASR/blob/main/qwen_asr/core/transformers_backend/modeling_qwen3_asr.py) permite `input_features`, pero también requiere máscara de features, IDs/máscara de texto y posiciones/caché. El [processor](https://github.com/QwenLM/Qwen3-ASR/blob/main/qwen_asr/core/transformers_backend/processing_qwen3_asr.py) calcula placeholders de tokens según longitudes del audio: no basta sustituir un argumento waveform por una matriz.

Logits/scores del generador son utilizables para análisis, no confianza calibrada de fraude. No se verificó aquí una distribución Android oficial lista ni export ONNX equivalente; queda detrás de Canary/Whisper para este dispositivo.

## Vosk/Kaldi, cuando MFCC es requisito

El [modelo español oficial pequeño](https://alphacephei.com/vosk/models/vosk-model-small-es-0.42.zip), leído previamente por rangos HTTP, exige 16 kHz, 40 mel, 40 MFCC, low20/high7600 y use-energy=false; permite upsampling. Los defaults Kaldi incluyen Povey, preemphasis0,97, DC removal, dither1 y lifter22. El ESP actual 8 kHz/26mel/13MFCC/Hann no coincide.

[OnlineMatrixFeature](https://github.com/kaldi-asr/kaldi/blob/master/src/feat/online-feature.h) y [OnlineIvectorFeature](https://github.com/kaldi-asr/kaldi/blob/master/src/online2/online-ivector-feature.h) demuestran ruta de features externas + adaptación. No proporcionan por sí solos JNI ni fuente incremental desde Bluetooth. Vosk ofrece confidencias por palabra, pero su calibración telefónica sigue pendiente.

## Exclusiones comprobadas

- **Moonshine español:** [modelo oficial](https://huggingface.co/moonshine-ai/moonshine-es) existe; Community License condicionada, no asumir MIT de todos los pesos. El [runtime](https://github.com/k2-fsa/sherpa-onnx/blob/master/sherpa-onnx/csrc/offline-moonshine-model.cc) ejecuta un preprocessor sobre waveform antes del encoder. No hay evidencia de intercambiarlo por MFCC/log-mel genéricas: descartado para feature-first, no para ASR general.
- **Zipformer sherpa:** excelente runtime/arquitectura no implica pesos españoles. El [catálogo oficial consultado](https://k2-fsa.github.io/sherpa/onnx/pretrained_models/offline-transducer/zipformer-transducer-models.html) muestra modelos por idioma, pero no se localizó allí un candidato español verificable que cumpla requisito. No declarar “no existe en todo Internet”; solo no recomendado con evidencia actual.
- **Canary-1B-v2:** español y log-mel128 confirmados por [ficha](https://huggingface.co/nvidia/canary-1b-v2) y processor, pero más pesado; referencia de escritorio, no primera opción POCO.
- **Whisper large-v3/turbo:** 128 mel, no perfil80 de tiny/base/small. No rellenar80→128 con ceros ni asumir mismos filtros.

## Scores, fiabilidad y aceptación

Separar cuatro magnitudes: error WER/CER de transcripción, score neuronal no calibrado, confianza calibrada de palabra, y sospecha contextual de fraude. Un ASR seguro de “contraseña” no demuestra fraude.

El [trabajo de Oneata et al. (SLT2021)](https://arxiv.org/abs/2101.05525), obtenido por búsqueda científica y luego abierto en fuente primaria, estudia temperature scaling, entropía y agregación por palabra. Sustenta calibración; no garantiza que el método ya esté listo para cada decoder. Evaluar ECE/Brier/AUROC de error en corpus de llamadas consentidas, junto con WER/CER y métricas de información crítica (negaciones, números, códigos). Dataset de calibración separado del test.

**Checklist antes de selección:**

1. Pin de pesos/runtime/frontend y licencias; verificar metadata de encoder y nombres/tipos/ejes de entradas reales.
2. Misma onda sintética/pública: frontend oficial vs frontend ESP; errores por banda/frame, bordes, remuestreo8→16, segmentación y normalización.
3. Features externas → encoder → decoder local sin waveform; comparar tokens contra ruta baseline. No atribuir igualdad de texto en una muestra a equivalencia general.
4. Corpus español consentido telefónico8k, transcripción humana: WER/CER, nombres/números/negaciones, silencio/hallucination, scores calibrados.
5. POCO: RAM pico, RTF, p50/p95, batería/temperatura y coexistencia HFP/SPP. Sin medición no declarar tiempo real.
6. Transporte:128mel×100fps = **51.200 B/s FP32**,25.600 FP16,12.800 INT8, antes de headers. INT8 supera el throughput6–10kB/s observado. Reducir/compartir frames o comprimir necesita validación, no es gratis. ADPCM8k4bit ~4kB/s sirve baseline, no reemplaza las features matemáticamente.

## Papers y trazabilidad

- [Żelasko et al., marzo2025: Training and Inference Efficiency of Encoder-Decoder Speech Models](https://arxiv.org/abs/2503.05931): soporte del enfoque Canary Flash; no benchmark Android.
- [Sekoyan et al., septiembre2025: Canary-1B-v2 & Parakeet-TDT-0.6B-v3](https://arxiv.org/abs/2509.14128): multilingüe y entrenamiento; registro Consensus buscado y **fetch** completado antes de citar, corroborado en arXiv.
- [Shi et al., enero2026: Qwen3-ASR Technical Report](https://arxiv.org/abs/2601.21337): familia y evaluación; abierto en arXiv.
- [Oneata et al., enero2021 / SLT2021](https://arxiv.org/abs/2101.05525): evaluación de confianza por palabra; fuente primaria abierta.

Consensus/SciSpace se usaron para descubrimiento. La evidencia de compatibilidad proviene de código/configuración, no de títulos o resúmenes. Todas las URLs fueron consultadas el2026-10-04; `main` puede cambiar y debe pinnearse antes de implementación.

## Key Learnings:

1. Canary-180M-Flash ofrece una entrada128mel ONNX demostrada y español, pero requiere contrato distinto de Whisper80 y de MFCC13.
2. Desplazar frontend no elimina el coste del decoder, y transmitir128mel puede aumentar el tráfico frente a PCM8k.
3. Scores del decoder no son confianza calibrada de palabras ni probabilidades de fraude.

## Prueba local posterior, 2026-10-04

Se ejecutó `tools/asr_run_canary_bench.py` con ONNXRuntime1.27.0 CPU, dos hilos, KNF1.22.3 en entorno aislado y pesos INT8 oficiales descargados por el orquestador. **22 fixtures narrowband8→linear2x16 + cinco controles wideband16**, todos con EOS; silencio y ruido blanco devolvieron texto vacío. No se empleó texto de referencia como prompt. `prior_accuracy30` es texto sintético conocido, NO una llamada real.

Una matriz log-mel128 guardada a `.npy` se reprodujo por la ruta features→encoder→decoder **sin waveform**: hash de features normalizadas e IDs de tokens idénticos. Esto prueba la ruta de entrada externa para esa muestra, no equivalencia general ESP/KNF.

Los RTF de inferencia del host estuvieron entre0,079 y0,413, excluyendo carga y frontend. **No son tiempos Android** ni comparación controlada con otro ASR: puede haber procesos concurrentes. WER/CER queda a cargo del evaluador compartido, no se inventó. Archivos detallados ignorados en `firmware/build/asr-benchmark-20261004/canary-runs/`, incluidos logits derivados no calibrados, EOS, hashes y tiempos. El probe usa posiciones absolutas de decoder después del prompt conforme al exportador, y no copia el reinicio de posición del ejemplo Python simplificado.

### Contraste con llamada real: resultado adverso

Se procesó el mismo PCM autorizado `firmware/build/reference-call-20261004-013646/analysis-pcm/94b60337-1-1-segment000.pcm` (303.840 muestras a8k), sin subirlo y sin introducir la referencia humana al decoder. Se usó linear2x con muestras originales en índices pares, media en impares y última muestra retenida. Resultados Canary:

- **Completo0..303840 (37,98s): texto vacío, EOS inmediato.**
- **Primeros0..240000 (30s): texto vacío, EOS inmediato.**
- **Recorte80000..303840 (27,98s): texto no vacío**, conserva número7/2/9/4 y negación, pero convierte parte de “pan, leche, manzanas” en texto muy incorrecto y altera otras palabras.

Reportes `real-full.json`, `real-first30.json`, `real-trim.json` incluyen hashes/spans y scores. EOS válido no demuestra transcripción correcta ni cobertura textual. La interacción del silencio inicial, segmentación y normalización es una hipótesis pendiente, no diagnóstico confirmado. **El resultado contradice una selección basada únicamente en los fixtures sintéticos.** No se calculó WER del primer30 contra referencia completa ni se fabricó calibración.

### A/B final de frontend: control, no nuevo perfil live

En `firmware/build/asr-benchmark-20261004/frontend-ab/` se prepararon matrices Whisper128 FLOAT/q8 para el mismo recorte1000..3798frames con STFT del PCM completo: linear2x declarado y SciPy `resample_poly(up=2,down=1,window=('kaiser',5),padtype='constant')` como control. Los archivos linear FLOAT/q8 son **byte-idénticos** a las matrices experimentales128 previas. Normalización q8 vs FLOAT: error máximo0,00781244, sin clipping raw en este recorte. No se rellenaron80bandas para obtener128.

Whisper Turbo con FLOAT linear y FLOAT polyphase produjo **exactamente el mismo texto** que el q8 linear previo, incluidos los errores graves en “pan, leche, manzanas”, pero preservando7294 y la negación. Esto no identifica q8 ni linear2x como causa de ese error particular. Canary con KNF independiente sobre polyphase-trim produjo texto vacío/EOS; el baseline linear-trim transcribió. **Polyphase no garantiza mejora para todos los modelos.** No hay conclusión causal universal ni cambio de perfil ESP/Android.

Los nuevos Turbo FLOAT tardaron38,392s y38,964s en host CPU, no Android. Identidades/hash y resultados crudos están guardados; el probe Whisper no expone EOS y se conserva `null`, no un valor inventado. Todos usaron el mismo span27,98s sin referencia textual como prompt. El evaluador compartido sintético Canary da22 ejecuciones válidas (20 referencias no vacías), WER micro2/314=0,6369%, pero ese resultado TTS no invalida los fallos reales anteriores. Para sus conteos se declaró el frontend KNF nativo en copia del manifest, sin cambiar PCM/referencias originales.
