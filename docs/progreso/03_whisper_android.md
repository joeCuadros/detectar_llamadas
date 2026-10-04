# 03 — Whisper local en Android

> Alcance de publicación: este hito documenta cambios y pruebas ejecutados en el workspace de desarrollo. La implementación y los fixtures privados pueden no estar publicados en estos commits; los comandos requieren el código y entorno correspondientes, no se certifica reproducción desde un clon limpio.


## Ruta implementada

MEL1 → validación CRC/codec → reconstrucción y normalización → matriz externa JNI → whisper.cpp **1.7.6** → texto español. El móvil no reconstruye audio para Whisper ni repite FFT/filtros del ESP32.

La primera integración usó tiny multilingüe; el baseline desplegado después es **base multilingüe**, español, beam 5, temperatura 0 y sin contexto previo. Modelo/pesos descargados se verifican fuera de Git. Vosk queda para comparación posterior, no está integrado al pipeline actual.

## Concurrencia y presentación

- Receptor Bluetooth separado de inferencia e I/O de transcripciones.
- Contexto nativo exclusivo, generaciones y trabajo pendiente acotado: resultados viejos no se atribuyen a otra llamada.
- Revisiones provisionales a 1000/2000 frames y cierre de bloque a 3000, equivalentes a 10/20/30 s de características.
- Gaps y resets invalidan continuidad; EOS permite terminar inferencia final, sin cerrar RFCOMM.
- Navegación/desplazamiento de texto en la interfaz para revisar la transcripción extensa.
- Diagnósticos MEL independientes del ensamblador: pueden demostrar cobertura de transporte aunque ASR omita una cola.

Componentes: `AudioForegroundService.kt`, `MelSessionAssembler.kt`, `WhisperAsrWorker.kt`, JNI/CMake y UI en `aplicativo/`.

## Optimización nativa verificada

La compilación Debug original no optimizaba el motor nativo. Se activó `-O3` para dependencias y JNI, manteniendo ARMv8-a portable, assertions y sin fast-math. La misma suite instrumental de dos pruebas pasó de 122,124 s a 9,381 s. **Es tiempo total de suite, no una sola inferencia ni promesa de latencia sostenida.**

Los tests verifican entrada mel externa, matrices equivalentes, rechazo de valores inválidos, lifecycle y ejecución nativa. Construcción reproducible con Gradle:

```powershell
cd aplicativo
./gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest
```

Instalar sólo con teléfono autorizado, sin llamada ni archivos parciales; `install -r` preserva datos. Compilar/instrumentar no sustituye una llamada real.

## Estado actual de cobertura y demora

En la repetición reciente llegaron **3069 frames / 30,6975 s fuente** con EOS, pero ASR procesó 3000: la regla que omite tails menores de 100 frames descartó **69 frames / 690 ms**. No es pérdida Bluetooth. Pendiente resolver cola corta con contexto/versionado, respetando límite 3000 del modelo y sin duplicar frases.

En esa prueba, primera revisión a **15,944 s desde primer MEL**; resultado final a 37,577 s y 7,087 s después de EOS. No son tiempos desde inicio telefónico ni p95. Persisten sustituciones lingüísticas; no se certifica precisión telefónica ni detección de fraude.

Rollback: conservar contrato frontend/perfil, runtime y modelo compatibles. No cambiar dimensiones, segmentación y modelo al mismo tiempo si se pretende aislar una mejora.

Fuente: [whisper.cpp v1.7.6](https://github.com/ggml-org/whisper.cpp/tree/v1.7.6).
