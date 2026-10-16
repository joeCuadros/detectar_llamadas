# 05 — ADPCM lateral, Silero y cierre íntegro

> Alcance de publicación: este hito documenta cambios y pruebas ejecutados en el workspace de desarrollo. La implementación y los fixtures privados pueden no estar publicados en estos commits; los comandos requieren el código y entorno correspondientes, no se certifica reproducción desde un clon limpio.


## Decisión implementada

Silero requiere waveform, no la matriz MEL1. Se añadió **VAD1 lateral IMA ADPCM mono 8 kHz**, dejando **MEL1 original → Whisper intacto**. ADPCM es con pérdida; nunca se recalculan características Whisper desde ese audio decodificado. No se infiere waveform de MFCC/log-mel.

Modo actual **SHADOW**: scores/cobertura para observación; ningún score recorta audio ASR, cierra llamada o determina fraude. Silero **6.2.3**, ONNX Runtime Android **1.27.0**, ejecución local CPU un thread.

## Aislamiento y contrato

- Cabecera VAD1 versionada de 32 bytes con boot/sesión/offset fuente/CRC; bloques independientes de 1–240 muestras, predictor/index IMA incluidos.
- Cola de muestras copiada y cola wire acotadas, worker core 1; scheduler MEL/VAD conserva una sola escritura SPP en vuelo y no intercala bytes de paquetes.
- Android hace framing/validación/ADPCM corto; inferencia y disco pertenecen a workers independientes.
- Silero procesa chunks de 256 muestras con contexto/estado exclusivos. Gaps invalidan continuidad y se anotan **UNKNOWN**, no ceros ni silencio.
- EOS parcial se rellena sólo para la decisión del modelo, indicando span real y padding. EOS VAD no cierra socket ni sesión MEL.

Componentes: `vad_wire.c/h`, `vad_shadow.c/h`, `whisper_transport.c`, `VadTransport.kt`, `VadShadowWorker.kt`, `SileroOnnxBackend.kt`, `VadDiagnosticWriter.kt`.

## Validación y correcciones progresivas

1. Codec C/Python/Kotlin y golden vectors coincidentes; replay de 303840 muestras cruzado. Se probaron bloques 60/120/240 sin alterar MEL fuente.
2. Instrumentación móvil: cinco chunks cero/reset y tres replays de 1187 decisiones, discrepancia host/móvil menor que 2,1e−6. No fue ejecución concurrente con llamada.
3. Primer firmware SHADOW desbordó pila durante telemetría idle: **3072 → 6144 bytes**. Después, 40 s idle sin panic. No confundir estabilidad idle con bajo llamada.
4. Primera llamada mostró fin ausente y huecos. Se corrigió reinicio DSP por cada bloque offline, coalescing **15 → 30 ms**, y EOS única capturada ante ambos órdenes de eventos HFP/SCO. Se mantuvieron protección de peer e invalidaciones de fallos reales.
5. Writer diagnóstico: flush al EOS y cada segundo en disk thread, no en receptor. La ronda pasó **58 pruebas JVM** y compilación.

## Repetición de llamada observada

| Métrica | Resultado |
|---|---:|
| Paquetes MEL con CRC válido | 385 |
| Frames MEL | 3069 |
| Línea temporal fuente | 30,6975 s |
| Gaps MEL / errores SPP observados | 0 / 0 |
| EOS MEL y VAD | Confirmados |
| Cobertura VAD desconocida | 442,5 ms; 1,44149 % |

Bluetooth permaneció conectado y los contadores de fin cerraron. La cobertura desconocida incluye discontinuidades/fragmentos descartados del worker; no equivale automáticamente a pérdida RF. **No declarar VAD perfecto ni precisión ASR resuelta**: el ASR omitió su tail corto y mantuvo errores.

## Reproducir y limitar el cambio

```powershell
python -m unittest discover -s tools -p "test_vad_adpcm_compatibility_probe.py"
```

Construir además ambas configuraciones con/sin SHADOW; usar fixtures sintéticos/goldens y realizar llamada con registro abierto antes de marcar. Comprobar identidades, spans, UNKNOWN, EOS, pila/heap y backlog. Replay privado opcional requiere datos propios; su ausencia es skip, no PASS real.

Rollback: deshabilitar lateral SHADOW conservando MEL y la pareja APK/firmware compatible. Gating futuro exige medir recall/negaciones, falsos recortes y coste bajo carga; la propuesta actual no lo habilita.

Fuentes: [Silero VAD](https://github.com/snakers4/silero-vad), [ONNX Runtime Android](https://onnxruntime.ai/docs/get-started/with-java.html).
