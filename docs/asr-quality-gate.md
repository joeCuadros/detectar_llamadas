# ASR primero: exactitud, tiempo y abstención

## Restricción del usuario — 2026-10-04

No tiene sentido clasificar fraude a partir de una transcripción incorrecta. La información acústicamente ambigua es un problema separado: no debe corregirse inventando palabras con un LLM ni convertirse automáticamente en evidencia de fraude. El usuario escucha la referencia real como voz entendible con ruido puntual; no equivale a una anotación humana palabra por palabra.

## Experimento local sobre la misma llamada

Datos privados ignorados: `firmware/build/reference-call-20261004-013646/`. Fuente37.98s, matricesq8/PCM alineadas hasta primerEOS. La comparación numérica valida ese intervalo, no todo el colector600s (manifest final incompleto conservado).

Modelo/decodificación: español explícito, beam5, temperatura0 y supresiónNST; sin guion como prompt. `trim10` es exclusivamente un recorte offline10.00..37.98s reconstruido desdeq8raw: no implementar ese instante fijo en llamadas.

| Variante | Fuente/frames | Inferencia Samsung | Observación cualitativa, NO WER |
|---|---|---:|---|
| base completo | trim10/2798 | 7.921s | Continúa deformando alimentos/reunión y conectores |
| small completo | trim10/2798 | 19.998s | Recupera reunión y negación dinero/contraseñas, errores restantes |
| small-q5_1 | trim10/2798 | 24.841s | Más lento; errores restantes |
| base detallado | primera ventana/3000 | 6.361s | Muchos errores,61tokens, meanTextLogProb−0.5651 |
| small detallado | primera ventana/3000 | 17.657s | Mejora parcial,57tokens, meanTextLogProb−0.3720 |
| small-q5_1 detallado | primera ventana/3000 | 23.073s | Sólo introducción,13tokens, meanTextLogProb−0.2571 |

Una comparación puntual no es p95 sostenido bajo SCO/calor. Temperatura observada tras primer A/B: AP29.7°C, thermalstatus0. La referencia del guion sólo fue casi literal, con fragmentos libres: NO reportar WER verdadero.

**Resultado:** no promover small-q5_1: omite discurso y no mejora tiempo en esta prueba. Small completo merece evaluación de búsqueda/contexto, no reemplazo ciego del modelo en streaming. Producción conserva base/tiny; ambos modelos small están provisionados sólo para evaluación local.

Integridad: small487601967B SHA1 `55356645c2b361a969dfd0ef2c5a50d530afd8d5`; small-q5_1 190085487B SHA256 `ae85e4a935d7a567bd102fe55afc16bb595bdb618e11b2fc7591bc08120411bb`. Modelos descargados de la ubicación del [script oficial1.7.6](https://github.com/ggml-org/whisper.cpp/blob/v1.7.6/models/download-ggml-model.sh), con hash publicado/LFS verificado y hash comprobado en Samsung. Audio y texto no se enviaron a servicios externos.

## Calidad implementada, no calibrada

Una única inferencia devuelve texto junto con `textTokenCount`, `meanTextLogProb` propia sobre tokens de texto conplog finito y `noSpeechProb` máximo válido entre segmentos. Desconocidos son null, no valores inventados. API anterior de texto preservada; no cambia modelo, ventanas, decoder ni política de silencio.

Worker conserva generación/revisión y registra métricas numéricas con `quality_calibrated=false`; estado incluye «calidad no validada». No elimina habla ni asigna porcentajes de confianza.47testsJVM PASS repetidos, APK33BC24012BBB20575D61F61CC64F1B050632520D7B8B85ADB61669E8591F253E instalado `-r` con llamada inactiva y datos preservados. JNI real detallado PASS en3modelos; logsquality-ab/*.log. Es PASS de contrato/inferencia, NO PASS de exactitud.

**Contraejemplo importante:** q5_1 obtuvo la media logprob más alta pero omitió la mayoría del discurso. Todos noSpeechProb≈1.93e−5. Ni media logprob ni no-speech constituyen exactitud, cobertura o evidencia de fraude. No definir umbrales de aceptación a partir de esta sola llamada.

## Siguientes gates

1. A/B Android greedy1/beam3/beam5 con mismo contexto completo y restantes parámetros idénticos. No usar el probehost actual como comparación equivalente: suppressNST difiere.
2. Medir streaming sostenido y latencia del primer parcial, además del tiempo nativo. No exigir a base y small simultáneos sin presupuesto CPU/colas medido.
3. Anotación humana de un conjunto consentido con varios hablantes, ruido y pausas; separar precisión de nombres/números y negaciones de WER/CER global. Validación por hablante/llamada fuera de entrenamiento y del conjunto usado para ajustar.
4. Si se incorpora VAD, conservar pre-roll/offsets/EOS y palabras cercanas a pausas. Si hay contexto solapado, revisión y deduplicación deben ser explícitas. No borrar voz por un mero umbral energético.
5. Clasificador futuro debe diferenciar transcripción observada, hipótesis alternativas y revisiones. Ante evidencia insuficiente, abstenerse o pedir verificación; «incierto» no es «fraude». Calibración de fiabilidad ASR y calibración de riesgo son distintas.

No se implementó clasificador/LLM en esta actualización. No usar un diccionario de fraude como prompt para forzar la transcripción de evaluación. Contexto puede resolver ambigüedades sólo como hipótesis trazable, no sustituir el audio ni borrar una negación.

## Gotcha de rendimiento

En whisper.cpp1.7.6, `audio_ctx` cuenta tokens encoder20ms, no frames mel10ms. Reducirlo a1000 con entrada27.98s y no_timestamps puede omitir la cola aunque devuelva éxito.1440 cubre ese ejemplo con margen pero reduce sólo4% respecto1500; no es una optimización inocua de propósito general. [Fuente primaria](https://github.com/ggml-org/whisper.cpp/blob/v1.7.6/src/whisper.cpp).

## Búsqueda medida, mismo contexto y parámetros restantes

Benchmark Android explícito, SIN recortar audio_ctx ni introducir prompts. Entrada trim10/2798frames idéntica, mismo helper de producción. GREEDY1 configura best_of1, BEAM3/5 sólo cambia búsqueda. API de benchmark no es seleccionada por worker de producción, que conserva base/beam5.

| Modelo/búsqueda | Inferencia | Observación cualitativa |
|---|---:|---|
| base/GREEDY1 | 5.212s | Errores importantes; deforma `solicitando` |
| small/GREEDY1 | 16.036s | Mantiene negación dinero/contraseñas; deforma reunión y otros términos |
| small/BEAM3 | 18.178s | Mantiene reunión y negación; alimentos y otras palabras aún incorrectos |
| small/BEAM5 | 19.546s | No elimina los errores restantes |

Cuatro tests instrumentales PASS de inferencia/lifecycle/invalidbeam, NO exactitud. Logs e hipótesis locales decoder-ab/*.log/*.txt. Sólo una muestra con referencia casi literal: candidato small/BEAM3 para más evaluación, no configuración óptima demostrada ni lista para clasificar. Aún falta prueba en ventanas reales sin recorte offline y sostenimiento temporal antes de considerar otro modelo de producción.

APK final con métricas y API experimental instalado `-r`, SHA256 `730612CF193FD3525C4B92CD0E6AC3F0CBC88BE13C9C47B54EEA99C4C28949C2`; testAPK `3C6E480A514FDF8CB7C15B5561F2BF8FE34D729C959DCF84713A9A59BEFD19E9`.47JVM tests PASS, verificaciones reales detailedJNI y decoder anteriores PASS. Sin llamada activa ni.part, datos/modelos/transcripciones preservados. Modo review disabled/unmanaged, sin recibos fabricados ni revisión reactiva.

La advertencia de calidad aparece en estado/UI y métricas; el header legado del .txt no la incluye. Un consumidor futuro no debe usar sólo el .txt ignorando metadata y revisiones. No se implementó gate del clasificador porque el clasificador todavía no existe; es una condición de integración futura, no una protección que deba afirmarse desplegada.
