# 25 — Evidencia revisable y límites de las ventanas

2026-10-04. Probe offline implementado y ejecutado con SetFit v2 y su control congelado; no política móvil de alertas.

## Contrato implementado

Comparación de contexto completo conectado frente a ventanas de uno a tres segmentos. Cada intervalo mantiene su revisión vigente; corregir/retractar/reset elimina la contribución anterior, sin máximo acumulado pegajoso. Tombstones impiden revivir versiones antiguas. Fuentes, sesiones, generaciones, gaps y solapamientos no se mezclan; solapamiento parcial exige retractación explícita. Provisional nunca se marca como transcripción final.

Límite real del tokenizador 128 tokens, sin truncamiento. Soporte atribuido a la ventana completa, **no span semántico del actor/verbo**. “Todos finales” describe estabilidad de la transcripción, no certeza del clasificador. Scores y etiquetas no son fraude ni confianza calibrada.

Doce secuencias inventadas recorren petición fragmentada, consejo corregido, negación, relato, gap, fuente distinta, generación, retractación, reset, sesión retirada y provisional. Sus offsets son artificiales, no segundos de audio medidos. No tienen gold semántico por evento: **no se calcula precisión/recall ni demora de detección**.

## Resultado observado

- Ambos motores identifican solicitudes en una secuencia fragmentada, pero también confunden objetos/tipos de petición.
- En el ejemplo de negación, el contexto completo v2 conserva `NEGATED_REQUEST`, mientras una ventana corta añade una falsa `REQUEST_REMOTE_ACCESS`.
- En el relato, ambos motores reconocen `REPORTED_REQUEST` en contexto completo; ventanas cortas también añaden una petición de acceso remoto.
- Tras retract/reset no quedan candidatos. Tras corregir el consejo se retira la petición previa, aunque SetFit v2 no recupera la etiqueta `ADVICE` que sí produce el control congelado.

**No hacer OR ni sumar ciegamente etiquetas de todas las ventanas.** Recortar el texto puede retirar la negación, el actor o el marco de relato. Una alerta futura necesita alcance y evidencia suficiente conectada, no solamente recordar el máximo score.

Los 17 tests mecánicos de secuencias pasan con scorer controlado. Los informes ML usan modelos/hash verificados y no incluyen texto crudo. Recomputar todas las ventanas por evento es una referencia conservadora con coste creciente, no optimización Android; necesitaría caché invalidable y límites antes de integración.

## Siguiente puerta

Anotar modalidad/actor/destinatario/finalidad por cláusula y evento; comparar unidades completas frente a recortes, y auditar errores del modelo sin bajar umbrales para forzar el guion. Crear test independiente revisado, medir falsas alertas y retractación. Solo después exportación, paridad y medición concurrente móvil. No hay nuevo APK ni alerta telefónica validada en esta etapa.
