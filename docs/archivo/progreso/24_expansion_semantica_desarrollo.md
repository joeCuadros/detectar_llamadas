# 24 — Expansión española y nuevo entrenamiento

2026-10-04. Desarrollo local, sin nuevo modelo instalado en el celular.

Se generó un corpus v2 nuevo: **512 variantes / 64 familias / 16 plantillas de situación**, 384 train y 128 dev. No modifica los 90 ejemplos originales ni fabrica un test. Cada acción tiene 24 positivos train y ocho dev; no todas las clases están balanceadas. SHA256: `49af804d51fa483a4b0e33ef153949f57027ddbebaeaa18eadbe6ef02a365191`.

Contrastes: petición, consejo, negación, relato, acción del propio hablante, prefijo incompleto, verbo ininteligible y solicitud con presión/secreto. Metadatos separan actor, objeto y finalidad declarada; todavía no se aprenden como cabezas independientes. Las variantes de cada plantilla completa permanecen juntas en una partición.

La guía de anotación exige revisión humana independiente, adjudicación y futuro test con nuevas familias/autores. Los ejemplos son combinatorios, pueden ser poco naturales y tienen perturbaciones artificiales: **512 variantes no equivalen a 512 conversaciones independientes**. No son llamadas reales ni verdad de fraude; `fraud_truth=null`.

## Entrenamiento ejecutado y controles

MiniLM multilingüe fijado a la revisión de etapa 22, SetFit 1.2.0, CPU1, semilla42, cabeza balanceada y contraste `modality-v1`, 64 pasos completados en 182,23 s incluyendo preparación y guardado. Umbral 0,5 fijo, sin calibración. Entradas mayores de 128 tokens rechazadas. Cabeza del encoder congelado persistida con hash para comparaciones posteriores, solo carga local confiable.

| Desarrollo v2, 128 filas | Macro-F1 | Recall micro de peticiones | Falsas peticiones en 48 controles negativos |
|---|---:|---:|---:|
| SetFit v2 | 0,9433 | 1,0000 | 0/48 |
| Encoder congelado + cabeza balanceada | 0,8961 | 0,9375 | 1/48 |
| Control léxico independiente, no Android | 0,3744 | 0,4063 | 1/48 |

Estas cifras son de **desarrollo sintético templado**. No se comparan directamente con el macro-F1 del corpus anterior como mejora porcentual: cambió el conjunto. No validan fraude real, robustez acústica, robocall ni rendimiento móvil. El antiguo test ya consultado sigue consumido; no se reutiliza como retenido.

Control adicional de transferencia: sobre las 18 filas de **desarrollo v1 previamente consultado**, sin reentrenar ni cambiar umbral, SetFit v2 obtiene macro-F1 0,5697, recall de peticiones 1,0000 y una falsa petición entre seis controles negativos. El encoder congelado obtiene 0,5633, recall 0,8333 y dos falsas peticiones. Es un diagnóstico de cambio de redacción, no test retenido; la caída frente a dev v2 impide interpretar 0,9433 como exactitud general.

Puerta ejecutada: **51 pruebas Python correctas**, incluyendo ocho nuevas de corpus, cinco de particiones explícitas y 17 de secuencias. Por defecto sigue siendo obligatorio train/dev/test; `--development-only` opta explícitamente por train/dev y el evaluador rechaza solicitar test inexistente. Superar contratos no valida significado.

Los resultados de secuencias de [etapa 25](25_ventanas_revisiones_semanticas.md) impiden todavía desplegar el modelo como detector. Sin cambios en APK, firmware ni Whisper esta etapa. Publicación curada de documentación; código experimental, pesos y recibos locales. Revisión `disabled/unmanaged`.
