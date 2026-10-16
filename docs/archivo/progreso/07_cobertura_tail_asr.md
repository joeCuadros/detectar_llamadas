# 07. Cobertura de la cola ASR y revisiones de contexto

> Registro del workspace de desarrollo. Publicar este capítulo no publica automáticamente el código ni garantiza reproducción desde un clon limpio.

## Problema y alcance

Una captura íntegra de 3069 frames MEL entregaba al ASR solo 3000: el ensamblador omitía colas inferiores a 100 frames (690 ms en este caso). Esto es una pérdida de cobertura del consumidor ASR, no evidencia de pérdida de transporte ni una medida de exactitud de palabras.

## Corrección determinista

- JNI acepta duraciones reales de 1..3000 frames (antes 10..3000). El decoder upstream retorna texto vacío para entradas inferiores a 100 ms; no se infla `duration_ms` ni se etiqueta padding como audio real.
- El límite nativo sigue siendo 3000 frames reales, 30 segundos.
- Los snapshots de 1000 y 2000 frames son provisionales y reemplazables, identificados por sesión y offset fuente. Nunca se concatenan como tres evidencias distintas.
- Con EOS exactamente en 3000 frames se finaliza esa misma ventana completa.
- Si llega otro frame real, se finalizan los primeros 2000 frames y se conservan los últimos 1000 **originales** para el siguiente contexto. No se sintetizan frames perdidos ni se reconstruye MEL desde ADPCM.
- En EOS se finaliza cualquier cola no vacía, incluso de 1 frame. Los finales son rangos disjuntos: 3069 → 2000 + 1069; 5999 → 2000 + 2000 + 1999; 6000 → 2000 + 2000 + 2000; 6001 → 2000 + 2000 + 2001.
- El texto del final reemplaza la revisión provisional del mismo offset, incluso si tiene menos frames. No hay unión textual por coincidencias que pueda borrar o repetir negaciones.
- El worker conserva hasta dos finales pendientes, además de una inferencia activa. EOS no los cancela. Una saturación mayor se señala explícitamente como incompleta: la memoria es acotada, no una garantía contra sobrecarga ilimitada.
- Una inferencia provisional que termina después de programarse su final ya no publica texto obsoleto. Cambios de sesión y discontinuidades invalidan trabajos de generaciones previas.
- Diagnósticos incluyen `source_offset`, `source_end_offset` y `revision_operation`. Son offsets de muestras fuente a 8 kHz; un frame avanza 80 muestras.

## Compromisos y límites

Esta corrección garantiza segmentación sin omisión corta en condiciones sin huecos ni sobrecarga; **no garantiza reconocimiento correcto**. Al desbordarse una ventana, finalizar 20 segundos puede cortar una frase o negación. Los snapshots provisionales mantienen hasta 20 segundos de contexto; el buffer final conserva hasta 30 segundos, pero eso no convierte los finales disjuntos en decodificación conjunta. No se promete una mejora WER ni una latencia nueva sin pruebas acústicas reales.

Un hueco invalida el contexto sin interpolación y mantiene la marca de incompleta. Ventanas acústicamente silenciosas siguen sujetas al comportamiento de no transcripción existente. El padding requerido por el tensor nativo no cuenta como duración real. No cambia firmware, VAD, modelo ni clasificación de fraude.

## Verificación reproducible

Desde `aplicativo`, con JDK y Android SDK configurados:

```powershell
.\gradlew.bat testDebugUnitTest --tests com.app.dectectarllamadas.MelPipelineTest --tests com.app.dectectarllamadas.WhisperWorkerTest
```

Pruebas deterministas: colas de 1/69/99/100 frames, límites 3000/3069/5999/6000/6001, matrices MEL originales, offsets disjuntos, huecos, EOS repetido, sustitución de revisión larga, dos finales pendientes bajo inferencia bloqueada, sobrecarga explícita y sesión nueva con resultado tardío. El recognizer simulado valida contratos de cobertura/concurrencia, **no exactitud acústica de Whisper**.

Validación ejecutada por el integrador: `testDebugUnitTest`, `assembleDebug` y `assembleDebugAndroidTest` completaron BUILD SUCCESSFUL; **61 pruebas JVM, cero fallos/errores** en el primer gate. La repetición focalizada de cobertura y worker pasó 20 pruebas. Tras añadir la etapa contextual, el gate completo pasó 73 pruebas.

Se actualizó el APK con `install -r`, conservando el modelo local. La instrumentación nativa de entradas cortas pasó **1 prueba** en el teléfono: duraciones reales de 1/9/69/99/100 frames, y rechazo de 0/3001. No se realizó una llamada de validación. Con silencio sintético, los casos de 69/99/100 frames produjeron tokens: esta observación confirma que admitir el input no evita alucinaciones y **no valida precisión acústica**.

## Archivos y reversión

- `aplicativo/app/src/main/java/com/app/dectectarllamadas/asr/MelSessionAssembler.kt`: redistribución de frames originales y rango fuente.
- `aplicativo/app/src/main/java/com/app/dectectarllamadas/asr/WhisperAsrWorker.kt`: sustitución de revisiones, cola acotada de finales y diagnósticos.
- `aplicativo/app/src/main/cpp/whisper_jni.cpp`: validación de duración real mínima.
- `aplicativo/app/src/androidTest/java/com/app/dectectarllamadas/asr/WhisperShortInputTest.kt`: contrato nativo con silencio sintético, no prueba de exactitud.
- `aplicativo/app/src/test/java/com/app/dectectarllamadas/MelPipelineTest.kt` y `WhisperWorkerTest.kt`: contratos deterministas.

Revertir estos cambios como una unidad restablece la política anterior que omitía colas menores a un segundo. No requiere modificar grabaciones, modelos ni firmware. La siguiente etapa es el ledger contextual revisable, separado de esta corrección.

## Ajuste posterior: evitar inferencia provisional de 3000 frames

Una llamada real de 5712 frames mantuvo cobertura final 2000 + 2000 + 1712, pero dos inferencias provisionales de 3000 frames terminaron suprimidas y consumieron 4713,85 + 9626,97 ms (14,34 s). El resultado final llegó 16,915 s después del EOS. Son mediciones de esa llamada, no una distribución de latencias ni una predicción de ahorro.

Se eliminó el disparo automático del provisional de 3000 frames. Se mantienen los provisionales 1000/2000 y la misma redistribución de matrices reales. Al llenarse el buffer se conserva, sin programar otra inferencia, hasta el siguiente frame real (finaliza prefijo de 2000) o EOS (finaliza los 3000 completos). Los heartbeats no provocan una inferencia ni alteran el buffer.

**Compromiso explícito:** mientras EOS/siguiente frame no llegue no hay un nuevo resultado provisional a los 30 segundos; permanece la revisión de 20 segundos, y la memoria sigue limitada a 3000 frames. No se garantiza una latencia menor ni una mejora de exactitud antes de medir nuevamente en llamada real.

Verificación preparada para este ajuste: ninguna ventana provisional de 3000 en 3069/5712 frames, final completo en EOS exactamente 3000 (incluido EOS retrasado con heartbeats), finales disjuntos 5712 → 2000 + 2000 + 1712, y comparación exacta de cada matriz final y rango fuente para 1/69/99/100/3000/3069/5712/5999/6000/6001. Resultado de este ajuste: pendiente de ejecutar Gradle y validación posterior por el integrador. Los resultados históricos anteriores no se presentan como validación de este nuevo cambio.
