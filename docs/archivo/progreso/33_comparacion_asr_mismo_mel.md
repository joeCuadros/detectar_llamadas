# 33 — Comparación ASR sobre el mismo MEL

Fecha: 2026-10-05. Once inferencias instrumentadas correctas en Samsung A71, usando únicamente matrices de la llamada anterior. No se necesitó otra llamada ni se insertó el guion como prompt. Los textos, matrices y recibos detallados permanecen privados.

## Resultado y decisión

**Ningún candidato demostró mejor precisión con el presupuesto aceptado de 7–8 segundos. Se conserva Base/CPU8/beam5/contexto completo.** Small recuperó palabras relevantes deformadas por Base, pero siguió repitiendo la solicitud y excedió el presupuesto. Reducir beam deterioró la acción solicitada.

| Intervalo / configuración | Invocación nativa en reposo | Observación cualitativa |
|---|---:|---|
| Solicitud final, Base productivo beam5 | 5,825 s | Persisten deformaciones de objeto/canal y repetición |
| Mismo intervalo, Base experimental beam5 | 5,360 s | Hipótesis idéntica al control productivo inicial |
| Mismo intervalo, Base beam3 | 4,971 s | Acción convertida en condicional; no mejora |
| Mismo intervalo, Base beam1 | 4,573 s | Verbo deformado; no mejora |
| Mismo intervalo, Small Q5_1 beam5 | 19,804 s | Recupera acción/objeto/canal, mantiene repetición |
| Mismo intervalo, Small sin cuantizar beam5 | 16,252 s | Recupera acción/objeto/canal, mantiene repetición |
| Consejo, ventana conjunta de 30 s, Base productivo | 4,420 s | Condición y prohibición juntas; errores residuales |
| Mismo consejo, Small Q5_1 | 15,528 s | Mejora parcial del texto, demasiado lento |
| Relato, Base productivo | 4,792 s | Conserva pasado, pero deforma verbo subordinado |
| Mismo relato, Small Q5_1 | 15,971 s | Recupera subordinada, demasiado lento |
| Solicitud final, Base productivo repetido al final | 5,367 s | Hipótesis idéntica al control inicial |

La cuantización de Small **no fue más rápida** que su versión sin cuantizar en esta ejecución. No se extrapola a otros equipos ni se presenta como propiedad universal.

## Protocolo y límites

- Comparaciones por intervalo: misma fuente, selección de frames y SHA de matriz normalizada; normalización productiva y padding a 3000 frames.
- CPU8, español, beam indicado, contexto completo de 1500, flash attention desactivado; una muestra por configuración, sin calentamiento explícito.
- Controles Base y ventana conjunta por JNI productivo cancelable. Candidatos por ruta experimental `benchmark_tuned`, no declarados desplegados. El control experimental beam5 coincide textualmente con Base productivo en este intervalo; esto no demuestra equivalencia universal.
- Orden secuencial con control inicial/final; sin control térmico formal. Los tiempos no son p95 estadístico, latencia en llamada ni demora hasta alerta; no incluyen carga del modelo.
- La ventana conjunta del consejo cambia la segmentación y no es una comparación de modelos sobre el intervalo final. No se cambió el planificador en vivo para imitarla: podría aumentar la espera.
- Revisión cualitativa respecto al guion declarado, no WER ni exactitud de fraude: falta referencia alineada con waveform y corpus independiente.

Fixture de prueba restaurado byte a byte desde copia interna; resultados anteriores preservados por append y hashes de modelos verificados. No se modificaron pesos/perfil productivos ni firmware. La siguiente mejora no consiste en instalar automáticamente el modelo que recuperó algunas palabras, sino en buscar un ASR adaptado al español que supere conjuntamente la puerta de calidad y coste.
