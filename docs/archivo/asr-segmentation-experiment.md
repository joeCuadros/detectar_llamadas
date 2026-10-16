# Experimento offline de segmentación — 2026-10-04

**No producción. No APK/firmware, dispositivos, descargas, subida de audio ni inferencias ASR.**

Implementación: `tools/asr_segmentation_probe.py`; tests: `tools/test_asr_segmentation_probe.py`.
Resultados locales ignorados: `firmware/build/asr-segmentation-20261004/`.

## Contrato y parámetros registrados

- PCM de control: mono int16 little-endian, 8 kHz, decisiones WebRTC VAD modos 0/1/2/3, bloques de 80 muestras/10 ms. Wheel instalado por el coordinador: `webrtcvad-wheels 2.0.14`.
- Pre-roll 800 ms, post-roll 600 ms, tolerancia adicional para unir pausas 200 ms. Apertura con una sola decisión positiva para no exigir duración mínima a palabras cortas.
- Ventanas como máximo 30 s, solapamiento 600 ms al alcanzar el máximo; cierre normal puede solaparse con el siguiente pre-roll. No se concatenan silencios eliminados creando una línea de tiempo falsa.
- El cierre se decide después de post-roll + espera de unión, pero el intervalo termina en último positivo + post-roll si no reaparece actividad. EOS cierra solamente muestras observadas. El último bloque PCM incompleto se rellena **solo para consultar VAD**; sus muestras artificiales no se usan como audio/features.
- Control adicional **directamente desde features**: máximo por frame de `rawlog = q8/16 - 10`, umbral fijo `> -7`, sin estimar piso con audio futuro. Una decisión positiva abre el mismo segmentador. Es un proxy espectral de actividad, **no RMS, reconstrucción de audio, VAD neuronal ni filtro de tonos**. Ruido/tonos pueden activarlo; voz débil puede quedar debajo. Se conserva esa incertidumbre, no se declara ausencia de habla.
- Las decisiones no consultan frames futuros; el STFT centrado del perfil existente conserva su propia latencia/lookahead, no se convierte mágicamente en un frontend sin latencia.

## Feature-first e integridad

La fuente es **toda** la matriz q8 raw80 capturada o generada previamente. Cada ventana recorta índices de esa fuente: no vuelve a ejecutar STFT ni altera contexto en sus fronteras. Se descuantiza, rellena raw `-10` hasta 3000 frames, aplica clamp con máximo de esa ventana menos 8 y `(log+4)/4`; salida float32 LE mel-major **80×3000**. No sustituir por un recorte de matrices ya normalizadas ni rellenar 80 bandas a 128.

Los JSON incluyen hashes PCM/q8/matrices, spans de muestras semiabiertos `[start,end)`, índices de frames, mapa exacto de cobertura con multiplicidad de solapamientos, colas de menos de 80 muestras sin representación de features y verificación de fuentes intactas. Un positivo conservado **no prueba** que se conservó toda habla real o una negación acústicamente débil. Referencias humanas/sintéticas no entran al segmentador ni como prompts.

## Primera ejecución

9 tests PASS: silencio, primer frame, EOS/idempotencia, bloque parcial, pausa corta/larga, palabra breve con una decisión positiva, ventana continua de 65 s, límite ≤30 s/cobertura completa, contrato de normalización y controles de ruido/tono. El test también demuestra la limitación: si todas las decisiones son falsas, no puede garantizar conservar una palabra.

22 fixtures sintéticas, incluidos negación con ruido, pausa de 2 s, tono/silencio y controles, más llamada real de 303840 muestras/37.98 s. Los planes completos por fixture están en sus JSON; no se ha calculado WER de segmentación.

| Plan real | Ventanas | Cobertura unión | Positivos omitidos |
|---|---:|---:|---:|
| WebRTC 0 | 7 | 36.48 s | 0 |
| WebRTC 1 | 7 | 36.45 s | 0 |
| WebRTC 2 | 7 | 36.33 s | 0 |
| WebRTC 3 | 7 | 32.33 s | 0 |
| Proxy rawq8 fijo | 8 | 36.89 s | 0 |

Se prepararon matrices para **dos workflows candidatos completos**, WebRTC 0 y proxy rawq8. Eso implica 7 y 8 ventanas respectivamente, no dos inferencias. No se eligen solo clips favorables ni se considera éxito antes de evaluar toda la llamada. Un presupuesto de dos inferencias necesita selección explícita del coordinador. No se ejecutó ningún modelo.

## Siguiente validación y arquitectura futura

1. Autorizar presupuesto/modelo antes de inferir. Evaluar workflow completo con reconciliación temporal consciente de solapamientos, no unión textual ingenua.
2. Evaluar transcripción de toda llamada frente a referencia humana y específicamente negación, dígitos y lista de compras. No comparar un clip parcial con la referencia completa.
3. Comparar en corpus diverso: negativos, tonos, ruido y habla débil. Ni esta llamada ni TTS justifican parámetros óptimos/producción.
4. Si VAD se lleva al ESP32, necesita PCM conservado allí y presupuesto medido. El móvil puede recibir **solo features**; el proxy es una alternativa experimental, no razón para enviar PCM en producción. Conservar la grabación/rawlogs originales y la salida de decisión incierta para auditoría.

Reproducir con el Python del venv `firmware/build/asr-benchmark-20261004/venv/Scripts/python.exe`, `-m unittest discover -s tools -p test_asr_segmentation_probe.py -v`, y `tools/asr_segmentation_probe.py --out NUEVO_DIRECTORIO`. Se rechaza un directorio de salida no vacío.

## A/B ejecutada por el coordinador

Se añadió coalescing de ventanas solapadas o separadas hasta300ms, siempre que su unión no supere30s. Conserva **todos** los frames fuente entre extremos: no crea una señal que salta silencios ni normaliza matrices previamente normalizadas. Uniones mayores se rechazan y su overlap permanece explícito, no apto para concatenación de texto. El debounce adicional tiene coste de latencia y debe medirse; no se presenta como emisión causal instantánea. **11 tests PASS** después del cambio.

Salida nueva, preservando la primera: `firmware/build/asr-segmentation-20261004-coalesced/`.

- WebRTC0: frames `[46,870)`, `[962,3798)`; fuente0,46–8,70s y9,62–37,98s.
- Proxy rawq8: frames `[0,864)`, `[961,3798)`; fuente0–8,64s y9,61–37,98s.
- Ambos workflows reales tienen dos rangos de commit únicos y sin overlap. No implican garantía de habla/ausencia de habla en los intervalos excluidos.

Se ejecutaron cuatro inferencias small/beam5/es/temp0 sobre matrices externas80mel, y dos de control fijo30s+7,98s, en host CPU secuencial. Referencia humana solo para scoring después de inferir. Todos los resultados, incluyendo falsas palabras del tramo inicial, entran al scoring; no se selecciona únicamente la ventana favorable de conversación.

| Workflow completo | Ediciones estrictas /48 | WER | Equivalencia numérica /49 | Inferencia total host |
|---|---:|---:|---:|---:|
| Fijo30s +7,98s |20|41,67%|16 /32,65%|14,66s|
| WebRTC0 coalesced |20|41,67%|16 /32,65%|18,04s|
| Actividad rawq8 coalesced |19|39,58%|15 /30,61%|16,23s|

Comparación descriptiva con el texto facilitado, no alineación humana independiente ni evaluación de corpus general. Tiempos de una ejecución en host, **no Samsung ni p95 end-to-end**. No comparar esta tabla de workflow completo con el recorte favorable10s de la ronda anterior como si fueran la misma cobertura.

El tramo inicial produjo «Muchas gracias» en WebRTC0 y «y y y y» en el proxy: ambos todavía pueden ofrecer audio no conversacional al ASR. La frase de negación y el orden7/2/9/4 aparecen lexicalmente en todos los workflows; eso no valida significados ni otras negaciones inventadas. Persisten errores importantes en alimentos y frase final.

**Decisión:** no activar estos segmentadores en APK/firmware. WebRTC no mejoró WER y fue más lento; el proxy mejoró solamente una edición en una llamada, con falsas palabras iniciales y coste superior. Esa evidencia no supera un gate de precisión/latencia. Mantener fuentes, producción y grabaciones intactas. Los siguientes controles deben comprobar rechazo de audio no conversacional y estado de llamada contestada antes de cambiar canales o introducir reglas irrevocables.

Evidencia reproducible: `host-asr-root/records.json`, seis reportes individuales y `host-asr-root/comparison.json` en el directorio coalesced. Scripts/tests y modelo son locales; ningún audio se subió a servicios.

## Continuidad local

Objetivo: evaluar segmentación automática sin recorte mágico10s ni pérdida de negaciones, preservando feature-first. Completado: exploración de contratos actuales; dos controles causales, coalescing con cobertura fuente auditada,22fixtures+llamada real,11tests y6inferencias host. Descubrimientos: quiet actual no es VAD; overlap requiere rangos de commit; ruido/tonos activan detectores; esta variante no mejora suficientemente calidad/latencia. Pendiente: validación más robusta de audio conversacional, varias referencias alineadas y replay Android solo tras superar gates. Sin actualización de APK/firmware en esta ronda. La memoria persistente no se escribió por falta de identidad de runtime autorizada; continuidad preservada en este documento.

## Segunda ronda: coalescing de intervalos (antes de ASR)

La primera salida permanece intacta. Nueva salida: `firmware/build/asr-segmentation-20261004-coalesced/`; es el valor por defecto actualizado del script.

Se unen intervalos superpuestos/adyacentes o separados por ≤30 frames/300 ms, **solo si su unión permanece ≤3000 frames/30 s**. Los huecos unidos contienen las muestras/features originales de ese intervalo; no se cosen recortes separados. En una futura implementación streaming, esta finalización añade un debounce de 300 ms: aquí es procesamiento offline registrado, no un adaptador live ya probado.

Cada plan conserva `original_spans`, spans finales, mapa de cobertura y rangos `unique_commit_*`. Cuando la unión excede 30 s, el solapamiento queda señalado para reconciliación; no hay deduplicación textual automática. Los spans reales de esta ronda no se superponen: se pueden ordenar sus textos por posición fuente para una hipótesis completa, etiquetada como unión cronológica de ventanas no superpuestas, **sin inventar timestamps de palabras**.

| Candidato | Frames fuente semiabiertos | Duración ventana |
|---|---|---:|
| WebRTC0 / 0 | [46,870) | 8.24 s |
| WebRTC0 / 1 | [962,3798) | 28.36 s |
| Proxy / 0 | [0,864) | 8.64 s |
| Proxy / 1 | [961,3798) | 28.37 s |

Cuatro matrices preparadas: dos ventanas por workflow. Cobertura unión WebRTC0 **36.60 s** y proxy **37.01 s**. Las primeras ventanas incluyen actividad inicial incierta/tonos: no se garantiza que ASR rechace esa señal ni que sea voz. Las fuentes completas siguen inmutables. **11 tests PASS**, agregando coalescing exacto adyacente/superpuesto/hueco300ms, hueco mayor no unido y límite30s con overlap marcado/commit único. Se prepararon planes de las 22 fixtures más la llamada; ningún ASR ejecutado por este agente.
