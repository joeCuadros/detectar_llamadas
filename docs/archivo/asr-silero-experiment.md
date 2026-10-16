# Silero VAD — control offline, 2026-10-04

No se modificaron APK/firmware ni se operaron dispositivos o subieron audios. La herramienta VAD no ejecuta ASR; las diez inferencias ASR locales independientes del coordinador se documentan más abajo. El coordinador descarga y fija el modelo oficial; la herramienta registra su SHA256 y contrato efectivo. No instala dependencias ni descarga modelos.

## Contrato verificado en fuente primaria

El [wrapper oficial fijado](https://github.com/snakers4/silero-vad/blob/5cd7945676eb32225748052e2e6a0580e4686a08/src/silero_vad/utils_vad.py), consultado 2026-10-04, usa a 8kHz chunks256 (32ms), contexto32 y estado float32 `[2,batch,128]`, con `sr` escalar INT64. El input efectivo por paso es float32 `[1,288]` concatenando contexto anterior y chunk actual normalizado PCM/32768. Se reinician estado/contexto por archivo. El programa valida metadatos ONNX y salidas reales; rechaza otro contrato. El padding EOS solo sirve para decidir VAD, nunca como muestras grabadas ni features reales.

Scores y umbrales 0.3/0.5/0.7 **no están calibrados**. No se utiliza el filtro oficial mínimo250ms: un positivo breve puede abrir un segmento, evitando imponer duración mínima a «no». Eso no garantiza que el modelo reconozca toda negación.

## Línea temporal y features

Un chunk positivo se expande conservadoramente a los frames10ms que intersectan su intervalo fuente. El score está disponible después de completar el chunk; esta anotación retrospectiva implica hasta32ms de latencia, no causalidad de cero latencia. Pre-roll800ms, post600ms, espera de unión200ms y coalescing adicional300ms reutilizan el segmentador ya validado. Máximo30s; se preservan solapamientos no unibles y commits únicos.

ASR permanece **feature-first**: recortes por índices de la matriz whole-source rawq8/16−10 existente, sin recalcular STFT. Raw padding−10, clamp con máximo−8 y `(log+4)/4`, matrices80×3000 floatLE. No hay adaptador80→128. Las colas sin un frame completo se registran, no se inventan features.

JSON por archivo registra decisiones256samples, score, padding EOS, spans/coverage, hashes PCM/q8/matrices y fuentes intactas. Summary compara22 fixtures y real; solo real guarda matrices por defecto, `--all-matrices` también guarda fixtures. Referencias no se leen como prompts; no se ejecuta ASR ni se calcula WER.

## Comandos

Desde la raíz, usando `firmware/build/asr-benchmark-20261004/venv/Scripts/python.exe`:

```text
python -m unittest discover -s tools -p test_asr_silero_segmentation.py -v
python tools/asr_silero_segmentation.py
```

CLI: `--model`, `--manifest`, `--real-pcm`, `--real-q8`, `--out`, `--all-matrices`. Salida default `firmware/build/asr-silero-20261004`; exige directorio nuevo/vacío. Modelo default `firmware/build/asr-benchmark-20261004/models/silero-vad/silero_vad.onnx`.

Los tests independientes de pesos cubren reset por archivo, escalado, colaEOS, expansión32→10ms, positivos breves, umbrales y contrato de timeline. Un VAD necesita PCM: esto es un control local, no significa enviar PCM al ASR/móvil ni desplegar Silero en el ESP32. Validación pendiente contra corpus diverso y habla débil, con falsepositives/negatives explícitos.

## Primera ejecución y equivalencia exacta

Modelo oficial v6.2.3, commit `5cd7945676eb32225748052e2e6a0580e4686a08`, 2327524 bytes, SHA256 `1a153a22f4509e292a94e67d6f9b85e8deb25b4988682b7e174c65279d8788e3`. Es hash local del descargado oficial fijado, no checksum publicado independiente. Provenance/LICENSE están junto al modelo.

**Nuestra clase** NumPy/ORT se comparó adicionalmente contra el wrapper oficial local Torch sobre los1187 chunks de la llamada: diferencia máxima **0.0**, igualdad exacta de todos los scores. Report: `firmware/build/asr-silero-20261004/our-wrapper-equivalence.json`. No se ejecutó wrapper/hub remoto. El coordinador realizó previamente otro control NumPy/wrapper independiente, también exacto, en `models/silero-vad/wrapper-equivalence.json`.

4 tests PASS; 22 fixtures + llamada real procesadas localmente. La llamada tardó ~0.208s en VAD CPU host, no benchmark Android. La equivalencia del coordinador registró máximo score0.181788 en los primeros8s y ningún chunk≥0.5 allí; primer chunk≥0.5 en10.496s, 527 positivos completos. EOS añadió32 muestras cero solo para la decisión. Esto sugiere rechazo de actividad inicial bajo ese umbral; **no prueba mejora WER ni garantía general de rechazo de tonos**.

| Umbral experimental | Frames fuente semiabiertos | Matrices |
|---|---|---:|
| 0.3 | [969,3564) | 1×2595 frames |
| 0.5 | [969,1974), [2012,3561) | 1005 +1549 frames |
| 0.7 | [972,1971), [2016,3561) | 999 +1545 frames |

Las cinco matrices reales80×3000 se guardaron con spans/hashes; no se ejecutó ASR. Para primera inferencia limitada,0.3 es un **candidato experimental más conservador en cobertura**, no un óptimo ni umbral calibrado.

### Ampliación de contratos/tests

**7 tests PASS** tras añadir chunks inválidos/NaN, reset de estado/contexto determinista con session simulado, cola parcial41samples sin features inventadas y matriz exactamente recortada/normalizada desde fuente intacta. Silencio y ruido blanco sintéticos produjeron0ventanas en los tres umbrales. Los23archivos fuente permanecieron intactos y ningún positivo en la cuadrícula quedó fuera de los intervalos conservados; no equivale a recall de toda habla.

`decision_hop_samples=80` heredado en cada plan es **grid10ms del segmentador**, no Silero. Metadatos explícitos `grid_hop_samples=80`, `native_vad_hop_samples=256`. `decision_end_frame` es cierre simulado en una cuadrícula con labels retrospectivos de chunks: **no es disponibilidad realtime exacta**. Permanecen chunk32ms, lookahead del frontend centrado, post600ms, espera de unión200ms y debounce de coalescing300ms. No presentar sus tiempos como endpoint live ya medido.

### Fase telefónica: no aplicar hard-trim10s

El coordinador comunicó evidencia HFP de esta captura: setup entrante190643ms, SCO190793ms, CIND call1=194583ms/setup0=194593ms. El establecimiento indicado ocurre aproximadamente3.79s después de SCO, y el REF previo tiene source_offset30120samples (~3.765s). Por ello **no atribuir todo el prefijo0–10s a marcación ni descartar siempre10s**. La llamada puede estar establecida antes de que aparezca habla positiva para VAD; silencio/noise/activity no son equivalentes a fase telefónica.

No había CLCC; CIND call1 por sí solo puede indicar activa/retenida, y held0 aporta contexto, no certeza absoluta. Futuro diseño debe añadir un sidecar de fase con boot/session/sourceoffset, sin reiniciar contador ni cerrar transporte, correlacionando CIND y CLCC opcional. Este experimento no cambia producción ni implementa ese sidecar. La descripción causal definitiva corresponde al informe HFP del coordinador/explorador, no se deduce del VAD.

## ASR ejecutado separadamente por el coordinador

El coordinador autorizó y ejecutó los workflows reales completos con Whisper small, beam5/es/temp0/no_context, WSL Debian CPU4threads. Evidencia local: `firmware/build/asr-silero-20261004/host-asr-root/comparison.json`; el agente de esta herramienta **no ejecutó ASR**. Se ordenaron únicamente ventanas no superpuestas por posición fuente, sin timestamps ficticios; se puntuó toda la referencia humana sin usarla como prompt. Los huecos no decodificados siguen en el original; cobertura de palabras/alineación semántica **no verificadas**.

| Workflow | WER estricto | WER equivalencia numérica | Inferencia CPU host |
|---|---:|---:|---:|
| Silero0.3 | 13/48 =27.08% | 9/49 =18.37% | 8.623s |
| Silero0.5 | 23/48 =47.92% | 20/49 =40.82% | 13.155s |
| Silero0.7 | 17/48 =35.42% | 13/49 =26.53% | 13.270s |
| Baseline ventanas fijas completas, comunicado por coordinador | 41.67% | 32.65% | 14.662s |

0.3 evitó la transcripción espuria inicial en esta llamada y preservó lexicalmente «no»/«ni» y referencia7294, pero la lista «pan leche manzanas» sigue incorrecta («Soy copretán de Chimansano»). Presencia léxica no valida sentido ni seguridad. Ni mejora puntual ni tiempo host justifican desplegarlo, calibrar fraude o afirmar calidad móvil. Los umbrales0.5/0.7 no superan consistentemente0.3; falta corpus real diverso.

El mismo reporte del coordinador ya contiene los cinco controles TTS seleccionados a0.3: negación limpia0/12 errores, dígitos5/15, negación+ruido2/12, pausa2s0/12 y tono+silencio0/12; microWER7/63=11.11% estricto, condicionado a este corpus pequeño de una voz sintética. Silencio/ruido blanco tuvieron0palabras falsas, **sin ejecutar ASR porque VAD no abrió ventanas**: WER es indefinido allí, no0%. No usar esos controles como garantía de recall de negaciones.

## Bloqueo de integración: Silero NO recibe MEL1 directamente

El coordinador/explorador verificó configuración actual `CONFIG_AUDIO_WHISPER_FEATURES=y`: `spp_stream_task` envía **MEL1 o PCM1 de forma exclusiva**, no ambos simultáneamente. PCM de esta referencia viene de **USB REF1**, no del Android. PCM1 representa PCM16, no ADPCM; Rice en MEL1 comprime features, no waveform. `PcmChunk` además pierde boot/session/offset aunque vengan en el wire. Estos hechos impiden asumir una integración móvil gratuita de este control offline.

**Silero requiere waveform8k; no acepta las matrices MEL1 actuales**. No se demostró Silero en ESP32 ni latencia móvil. El coordinador confirmó otra validación de wrapper/reset/prefijo causal50chunks exacta y VADhost~0.2174s/37.98s (~0.0057RTF), no latencia mobile/end-to-end. Sus pruebas ASR completaron10inferencias entre real/sintéticos; sintéticos equivalencia numérica2/64=3.125%, igual baseline, no ganancia demostrada allí.

Siguiente paso concreto **antes de producción**: mantener feature-first y evaluar un detector entrenado/compatible con las features MEL1 existentes, más metadata de fase HFP trazable. Alternativas deben presupuestarse explícitamente: DSP/VAD con PCM conservado en un S3 cableado y medido, o transporte PCM adicional con costo de ancho de banda/CPU, cambios de protocolo y preservación de identidad/sourceoffset. No activar ningún camino a partir de esta sola llamada; verificar corpus/recall, fronteras/negación y móvil real primero. Este trabajo deja cero cambios de deploy.

## Continuidad de esta sesión

- Objetivo: distinguir voz de ruido/tonos sin eliminar palabras ni romper el pipeline feature-first.
- Validación final del coordinador: **29 tests PASS** con `python -m unittest discover -s tools -p 'test_asr*.py' -v` (suite, Canary, segmentación anterior y Silero). Son tests de herramientas, no validación de precisión Android.
- Estado de despliegue: APK/modelo base y firmware anteriores sin cambios; Whisper Small solo se utilizó en estas inferencias host. Review mode permanece disabled/unmanaged.
- Evidencia baseline completa: `firmware/build/asr-segmentation-20261004-coalesced/host-asr-root/comparison.json`; controles y nuevas inferencias: `firmware/build/asr-silero-20261004/host-asr-root/comparison.json`.
- Próximo trabajo: comparar un VAD con entrada realmente compatible con las características disponibles, o medir explícitamente el costo de una arquitectura con waveform; no inventar una conversión MEL1→Silero ni dar por resueltos los errores de palabras. Metadata HFP debe observar fases sin cerrar canales y conservar cursor, identidad y cobertura desconocida.
- Memoria persistente: no se hicieron escrituras Engram porque el hook no dispone de identidad runtime registrada. La continuidad queda en este documento, sin inventar session_id.
