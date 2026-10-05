# 19 · Llamada con telemetría y fallo contextual observado

Fecha: 2026-10-04. Evaluación privada de una llamada controlada con guion ficticio; no una campaña de fraude real. Review: disabled/unmanaged. Conversación, características, hashes de datos y logs privados no se publican.

## Transporte y cobertura

La nueva instrumentación UART y los recibos Android permiten observar esta llamada, no asegurar que el bloqueo anterior esté resuelto en todos los escenarios.

- 761 paquetes MEL válidos, 5717 frames únicos, sin duplicados ni huecos fuente; EOS recibido y guardado.
- Cero errores y drops del escritor MEL. Tres finales disjuntos cubren todos los frames recibidos.
- El desfase final de 20 muestras fuente (2,5 ms) corresponde al contrato de frames centrados; no es un hueco de audio.
- No hubo cierre/reconexión SPP durante esta llamada. Los contadores UART no registraron watchdog, warning de vuelo, callback anónimo diferido ni escritura ignorada.
- Se observaron 379 episodios de congestión completos: máximo 440 ms, p95 250 ms. Su existencia no establece un bloqueo ni causa de error ASR. La cola auxiliar VAD no demuestra integridad de waveform.

Las muestras SCO dañadas y la precisión lingüística son límites distintos de la integridad de paquetes MEL. No se infiere calidad perceptual, grabación de ambos lados ni fidelidad de cada palabra a partir de estos contadores.

## Latencia y bloqueo de cola ASR

Se registraron seis trabajos: cuatro aceptados (una revisión provisional y tres finales) y dos cancelados, sin fallos nativos registrados.

| Medición | Resultado |
| --- | ---: |
| Primer resultado desde primer MEL | 14,309 s |
| Ensamblado de primera ventana | aproximadamente 10,187 s |
| Inferencia del primer final | 16,160 s |
| Inferencia del segundo final | 7,824 s |
| Inferencia del último final | 4,359 s |
| Cola del último final | 0,608 s |
| Último resultado desde EOS | 5,023 s |

La inferencia final de 16,160 s bloqueó un provisional posterior en cola durante 6,551 s. La cancelación de provisionales devolvió el control unos 74 y 33 ms después de la presentación de sus sucesores finales; no explica aquella inferencia lenta.

**El presupuesto aceptado de 7–8 segundos no se cumple en todos los fragmentos.** Tampoco equivale a demora desde que se habla. No hay timings desglosados suficientes ni medición térmica concurrente para atribuir la variación a ruido, saludos, búsqueda del decoder o carga CPU. El siguiente experimento debe repetir los mismos spans originales en reposo con mediciones separadas, sin elegir otro perfil a ciegas ni alterar pesos, beam o contexto.

## Fallo de detección observado

El snapshot final de la interfaz mostró «sin indicios observados» y evidencia parcial, pese a contener un objeto sensible y presión en la transcripción. El ASR había deformado el verbo de petición: el patrón de acción exacta no se activó. Esta es una omisión comprobada del prototipo, no prueba de legitimidad ni una probabilidad de fraude.

No se guardó un diario de cada evaluación contextual en vivo; el snapshot acredita solo el estado final observado. Un replay posterior no puede presentarse como evolución o latencia de alerta medida durante la llamada. Tampoco se atribuye WER exacta a una referencia prevista sin alineación humana.

## Corrección y próximos controles

La corrección local está compilada e instalada conservando grabaciones, pesos y perfil ASR. Puerta: **126 pruebas JVM sin fallos y siete comprobaciones Android**. El firmware no se volvió a flashear en esta etapa.

El fallback exige un token inicial de cláusula, forma enclítica, distancia de exactamente una sustitución de carácter respecto a un imperativo conocido, posesivo de segunda persona y objeto sensible intacto. Genera `AMBIGUOUS_REQUEST` con fuerza `WEAK_CANDIDATE` y actor desconocido, sin modificar la transcripción ni crear una petición explícita. Presión o secreto explícitos dentro del mismo grupo conectado permiten **indicios inciertos**, nunca sospecha elevada. Huecos de fuente impiden esta convergencia.

Casos de desarrollo cubren negación, cita, consejo, hipótesis, tercera persona, objetos benignos/referencias y retractación. Los candidatos de palabras sensibles divididas mantienen su tratamiento anterior y no ganan esta regla. Es una heurística acotada, no un parser lingüístico ni un modelo semántico validado; aún puede omitir otras construcciones o producir falsas candidatas.

Esta instalación se comprobó con pruebas sintéticas: no se ha observado otra llamada con la corrección ni se reconstruye retrospectivamente una alerta real.

Pendientes: nueva llamada después de instalar la corrección, registro privado acotado de revisiones/veredictos para medir progresión y retractación, replay instrumentado de la ventana lenta y corpus español retenido con negativos difíciles. No activar bloqueo automático ni presentar reglas como detector entrenado.
