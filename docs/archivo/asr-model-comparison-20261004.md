# Comparación local de ASR — 2026-10-04

## Objetivo y límites

Seleccionar candidatos para español telefónico con entrada externa log-mel, antes de clasificar fraude. La evaluación no modifica el modelo instalado ni el firmware. Los audios, hipótesis y matrices permanecen locales; las consultas bibliográficas no incluyen grabaciones privadas.

No existe un «mejor modelo» demostrado universalmente por este experimento. Se separan exactitud, cobertura, alucinación sin habla, consumo y latencia. Las probabilidades de tokens son señales **no calibradas**, no probabilidades de fraude ni garantía de transcripción correcta.

## Investigación

Se consultaron Consensus (búsqueda y recuperación de artículos), SciSpace y fuentes primarias. Los trabajos recientes y las limitaciones de dominio/licencia están documentados en [research-whisper-latest.md](research-whisper-latest.md) y [research-asr-alternatives.md](research-asr-alternatives.md). Algunos resultados de búsqueda alcanzaron límites del servicio; no se afirma una revisión sistemática exhaustiva.

## Diseño experimental

- Corpus reproducible: `firmware/build/asr-benchmark-20261004/manifest.json`, 22 fixtures con hashes. Habla sintética española a dos velocidades, cifras, negaciones, ruido, pausas, tono inicial y dos controles sin habla.
- Una única voz TTS no representa diversidad de hablantes ni garantiza generalización a llamadas.
- Referencias solo para scoring: nunca se insertan como prompt del ASR.
- Whisper: external mel, idioma español, temperatura 0, sin contexto previo, beam5 y ventana completa. Base/small/medium reciben80 bandas; turbo128 usa frontend independiente desde PCM, no interpolación80→128.
- Canary180M: frontend oficial KNF128, normalización por banda; encoder/decoder ONNX y control de idioma español. No reutiliza las matrices Whisper, aunque ambos empleen log-mel.
- Comparación principal narrowband: mismo PCM8k y reconstrucción lineal2x; wideband sintético constituye un control separado, no una sustitución silenciosa del frontend.
- Host CPU y Samsung son dispositivos distintos: sus tiempos no se intercambian ni se utilizan como SLO de llamada activa.
- EOS/cobertura técnica no prueba que todas las palabras se reconocieran. Fallos, truncación y longitudes inconsistentes invalidan un resultado de precisión.

## Grabación real

Referencia privada de37,98s: `firmware/build/reference-call-20261004-013646/analysis-pcm/94b60337-1-1-segment000.wav`. El guion se leyó casi igual, con fragmentos libres. El usuario describe voz comprensible y ruido localizado. Después de escuchar la referencia, el usuario proporcionó texto humano; se conserva literalmente en `firmware/build/asr-benchmark-20261004/real-human-reference.json`. Contiene el orden **7,2,9,4**, distinto del guion sintético. No se reescriben palabras para hacer coincidir el guion. El scoring se presenta como comparación contra el texto facilitado, con ortografía y alineación acústica aún no adjudicadas independientemente.

El replay trim10s es un experimento offline de contexto; no autoriza eliminar10s de todas las llamadas. El frontend recibido y el calculado desde PCM coinciden tras normalización en la llamada de referencia: eso separa errores de transporte de errores del modelo, pero no demuestra captura acústica perfecta.

## Pesos y reproducibilidad

Pesos GGML oficiales de whisper.cpp1.7.6, verificados por tamaño y SHA1 publicado:

| Modelo | Bytes | SHA1 |
|---|---:|---|
| base |147951465|465707469ff3a37a2b9b8d8f89f2f99de7299dac|
| small |487601967|55356645c2b361a969dfd0ef2c5a50d530afd8d5|
| medium |1533763059|fd9727b6e1217c2f614f9b698455c4ffd82463b4|
| large-v3-turbo |1624555275|4af2b29d7ec73d781377bfd1758ca957a807e941|

Canary180M INT8 procede del release oficial sherpa-onnx. Archivo153692328B, SHA256 local `7a38ed8b13f014ad632b09ff8d22e0c6f1359dd046af9235d281dfae841b9ab9`. Este hash registra identidad local; **no fue cotejado contra un checksum publicado por el proveedor**. Extracción validada sin enlaces ni salidas fuera del directorio.

KNF1.22.3 se instaló en un venv local; no se cambió el firmware ni la configuración global del ASR. Whisper usa el probe CPU pin1.7.6. Los runners guardan hashes, tiempos, resultados y errores localmente.

## Estado

Investigación, cinco variantes Whisper y alternativa Canary evaluadas localmente. **No hay un modelo aprobado para precisión de producción ni se ha cambiado el modelo instalado.** Los controles de resampling finales se registran aparte, conservando fallos y controles negativos.

### Mismo conjunto de cinco controles sintéticos

| Modelo | Errores estrictos /63 palabras | Equivalencia numérica /64 tokens |
|---|---:|---:|
| base |7|2|
| small |7|2|
| medium |6|1|
| large-v3-turbo |7|2|
| HiTZ small-es |2|2|
| Canary180M |2|2|

La mejora estricta de algunos modelos incluye representación de números; por eso se conserva también la medida numérica, sin sustituirla por el WER estricto. Corpus completo Canary:20 casos con habla narrowband,2/314 errores estrictos;5 controles wideband0/63; silencio/ruido texto vacío. No es evidencia de precisión general en llamadas.

Samsung A71, diez instrumentaciones completas,0 fallos/0 filas inválidas: base y small conservan7/63 y2/64. Medianas de inferencia4,795s y14,418s; RTF ponderado0,686 y2,088 en estos segmentos cortos. No son latencias end-to-end ni p95 bajo SCO/temperatura, ni extrapolables directamente a segmentos30s.

### Grabación real: recorte experimental desde10s

Comparación descriptiva contra el texto humano facilitado, **alineación acústica no verificada independientemente**. No se presentan estos números como precisión de corpus ni se recortan10s en producción.

| Modelo | WER estricto | Equivalencia numérica |
|---|---:|---:|
| base |54,17%|44,90%|
| small |27,08%|18,37%|
| medium |31,25%|22,45%|
| large-v3-turbo |27,08%|18,37%|
| HiTZ small-es |37,50%|26,53%|
| Canary180M |31,25%|20,41%|

Small y turbo empatan en este recorte, pero conservan errores importantes en los alimentos. Small requiere80mel existentes; turbo requiere nuevo perfil128, ~2GiB RSS pico host y33,34s de inferencia host aislada en27,98s de audio. **Small es el candidato de control de menor cambio de integración, no una solución de precisión aprobada.** HiTZ, aunque mejor en TTS, empeoró la llamada y produjo30/13 palabras falsas en silencio/ruido. No se promueve por su nombre “español”.

Los demás Whisper también alucinaron en controles raw sin prefiltrado: base3/1, small4/1, medium8/5, turbo5/5 palabras falsas. No implica automáticamente el mismo comportamiento de la app, que tiene gates propios; tampoco se oculta ese fallo del modelo.

Reportes reproducibles en `firmware/build/asr-benchmark-20261004/reports/real-reference-comparison-final.json`, `canary-finalfair.json`, `samsung-evaluation.json`; hipótesis y hashes por inferencia en `host-runs/`, `hitz-runs/`, `canary-runs/`.

### Hallazgo adverso provisional Canary

22 controles narrowband y5 wideband finalizaron con EOS; controles sin habla devolvieron texto vacío. Sin embargo, en la grabación real **full37,98s y first30 devolvieron texto vacío**, mientras trim10 transcribió y conservó el orden numérico7/2/9/4 y la negación, pero confundió gravemente «pan, leche, manzanas». EOS del audio completo tuvo score no calibrado0,922: no equivale a92% de cobertura/corrección. Esto impide elegir Canary por resultados TTS o por scores altos. La interacción silencio inicial, segmentación y normalización es una hipótesis pendiente, no causa confirmada.

### Control español adicional

Se descargó HiTZ/whisper-small-es, arquitectura80mel estándar, licencia declaradaApache2, entrenamiento CommonVoice13, revisión28c4020e5768dd86476ac6577cb98b570a194da1. Fuente967102729B SHA256afbe82ec426523297ff2324bf0d8f890c8d36baaed1f8b02c850948434f54dca verificado contra LFS publicado; conversión oficial pin1.7.6 exit0, GGMLF16487601984B SHA256b3a0366221d94c9b7251a204fe550e43a174bd11480ec021ff92281f31af1ed3. Ocho inferencias completas validaron entrada80mel y modelo multilingüe. Documentación y descarte de repositorios duplicados en [research-spanish-checkpoints.md](research-spanish-checkpoints.md). Su WER publicado de habla leída no se extrapola a estas llamadas.

### Auditoría de scores

La revisión del código pin1.7.6 encontró además que `no_speech_prob` usa una fila de logits no copiada en el prompt multilingüe de esta ruta, mientras el batch copia únicamente la última fila. Valores cercanos a1/51865 son artefactos, **no probabilidades de silencio útiles**. Se corrige la disponibilidad de ese diagnóstico en nuestra integración sin alterar las palabras decodificadas ni los parámetros. La media de log-probabilidades de tokens usa otra fila válida, pero sigue sin calibrar y no garantiza exactitud. Detalles y líneas originales en [asr-no-speech-score-audit.md](asr-no-speech-score-audit.md).

### Control final de cuantización y resampling

En la misma llamada, turbo recibió128melFLOAT con resampling lineal,128melFLOAT con polyphase y el baseline128melq8 lineal. Los **tres produjeron exactamente el mismo texto**, incluido el error «Soy Copretán de Chimanzana». En este experimento no hay evidencia de que cambiarq8 aFLOAT o el resampler corrija esa sustitución. No demuestra inocuidad universal de la cuantización ni captura acústica perfecta.

Canary con polyphase devolvió texto vacío incluso en trim10, mientras el baseline lineal transcribía. Por tanto, no se cambia el frontend del ESP por asumir que polyphase garantiza mejor reconocimiento. Artefactos y hashes en `firmware/build/asr-benchmark-20261004/frontend-ab/ab-summary.json`.

La última muestra del PCM completo es0; la diferencia de convención finalhold/EOS-next0 documentada en el control Canary no cambia ese endpoint concreto. Los bordes del primer30s y los frontends KNF/Whisper siguen siendo contratos diferentes, no matrices intercambiables.

## Decisión de esta ronda

1. No promover HiTZ ni Canary por el resultado sintético; el control real y los negativos descalifican esa conclusión.
2. Small completo80mel es el candidato de menor cambio que empata con turbo en el recorte real. Su error restante y coste móvil **no cumplen todavía la meta de precisión/latencia**. No cambiar silenciosamente producción.
3. No modificar cuantización/resampling en firmware sin beneficio medido. No usar trim10 como regla universal.
4. Corregir el diagnóstico de no-speech inválido; confianza de token, exactitud y sospecha de fraude siguen separados.
5. Siguiente validación necesaria: varias llamadas con referencias humanas alineadas, variación de hablante/canal y negativos, segmentación/VAD evaluados sin perder negaciones, y adaptación al canal telefónico. No conectar un clasificador que trate texto dudoso como hechos confirmados.

## Validación y entrega

- Suite6 pruebas y adapter Canary5 pruebas: PASS.
- Aplicación:47 pruebas JVM repetidas,0 fallos/errores; APK y APKinstrumentación compilados.
- Samsung sin llamada (`mCallState=0`) ni archivos `.part`: instalación `-r` de ambos APK SUCCESS, sin borrar grabaciones/modelos.
- APK instalado coincide por SHA256 con el construido: `3b86a39d49f9f085fc903df1a8d28a3681e028508fbeb67436dd74c7ddc95342`.
- Instrumentación nativa externalmel80/base/beam5: `OK (1 test)`, texto no vacío, media de logprob disponible, `asr_no_speech_available=false` y calidad no calibrada. No se usa esa prueba técnica como aprobación de precisión.
- No se cambió modelo de producción, firmware ni parámetros de decodificación. Se instaló únicamente la corrección de disponibilidad del diagnóstico inválido.
- Evidencia: `reports/deployment-validation.json`, `reports/no-speech-native-validation.log`, `aplicativo/build-no-speech-audit.log`, `aplicativo/build-no-speech-tests-repeat.log`.

## Continuidad local de la sesión

Objetivo: investigación ASR reciente y benchmark reproducible feature-first local, priorizando precisión antes de fraude/LLM. Restricciones: no subir audios, preservar grabaciones y firmware; referencias solo scoring; revisión disabled/unmanaged. Investigación/benchmarks/diagnóstico completados en esta ronda; **precisión telefónica y latencia objetivo todavía pendientes**. Mantener datos y snapshots originales para siguientes pruebas de segmentación/adaptación de dominio y calibración con llamadas nuevas alineadas. El resumen local conserva la continuidad cuando no hay identidad de runtime autorizada para escrituras de memoria.
