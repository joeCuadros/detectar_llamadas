# Compatibilidad Silero / MEL1 — implementación 2026-10-04

## Decisión

Conservar la ruta feature-first del ESP32: Whisper recibe el MEL1 original, sin invertir mel a audio, interpolar bandas ni recalcular características a partir de audio con pérdida. Añadir **VAD1**, un flujo lateral de PCM8k comprimido IMA ADPCM, únicamente para que el móvil pueda ejecutar Silero.

Silero no acepta las matrices MEL1 actuales. Su contrato fijado es waveform float32 8kHz, chunks256, contexto32, estado recurrente `[2,1,128]`. El modelo oficial v6.2.3 se incorpora localmente, con licencia MIT y hash SHA256 `1a153a22f4509e292a94e67d6f9b85e8deb25b4988682b7e174c65279d8788e3`. Android usa ONNX Runtime Android1.27.0, fijado para mantener paridad con el control host; no se envían llamadas a servicios externos.

## Contrato VAD1, versión1

Header32bytes LE: magic `VAD1`; boot@4, session@8, source_offset en muestras8k@12, rate8000 u16@16, count1..240 u16@18, payload_length u16@20, codec1 IMA byte@22, channels1 byte@23, flags u16@24, version1 u16@26 y CRC32@28. CRC cubre header0..27 y payload desde32.

Flags:0 datos,1 EOS,2 heartbeat. Controles count0/payload0. Payload: predictor int16LE de la primera muestra, índice0..88, reservado0 y nibbles restantes LSB primero; nibble final no usado=0. No se afirma compatibilidad con un contenedor WAV IMA genérico.

Cada bloque incluye el estado de decodificación inicial: la pérdida de un paquete no propaga corrupción a los siguientes. El encoder puede conservar el índice de paso entre bloques, pero el decoder nunca depende de paquetes anteriores. IMA modifica el waveform; las decisiones VAD se deben comparar con las tomadas sobre PCM original, **no asumir equivalencia por tener la misma duración**.

## Concurrencia y aislamiento

- Duplicar el PCM después del único consumidor raw, antes del frontend. Nunca añadir otro consumidor a la cola SCO.
- Compresión fuera del callback Bluetooth; colas acotadas y envíos no bloqueantes. Sobrecarga lateral implica cobertura desconocida y contadores, nunca bloquear MEL/captura.
- Único propietario RFCOMM, un paquete en vuelo; no intercalar bytes de dos paquetes durante una escritura parcial. Scheduler acotado sin prioridad ilimitada.
- Identidad boot/session/source_offset para ambos flujos. Mantener generación local adicional al reconectar. Gaps no se convierten en silencio observado por VAD.
- Worker Silero separado del receptor; inferencia CPU1thread, cola acotada, reset de estado/contexto ante discontinuidad, cancelación de resultados obsoletos y EOS coordinado. Padding EOS únicamente para inferencia, no para audio ni mel.
- Silencio/estado telefónico no cierra canales, resetea sesiones ni genera EOS.

## Activación gradual

La compatibilidad se implementa primero en **modo observación (shadow)**: se reciben audio VAD y MEL sincronizados y se producen scores con offsets, pero no se eliminan frames ni se cambia la transcripción automáticamente. Así se pueden medir carga Bluetooth, pérdidas, tiempos y decisiones sin degradar Whisper por un filtro aún no validado.

Caudal teórico VAD1 con bloques240:156bytes/30ms≈5.20kB/s, adicional al MEL. MEL observado en la referencia≈3.88kB/s; suma≈9.08kB/s sin overhead Bluetooth. Son estimaciones, no capacidad sostenible demostrada junto a SCO.

## Validación pendiente

1. Vectores IMA/CRC idénticos entre C, Kotlin y control Python; malformed y fragmentación mixta rechazados.
2. VAD PCM original vs ADPCM en22 fixtures y llamada real; hashes y offsets preservados, matrices ASR siempre originales.
3. Builds firmware shadow on/off, tests JVM y modelo ONNX real en Samsung.
4. Instalar/flash únicamente sin llamada ni grabación parcial; conservar modelos, grabaciones y NVS.
5. Medir una llamada real: SCO/MEL/VAD pérdidas, colas, heap, latencia y calidad. No confundir build/tests técnicos con precisión o capacidad live.

## Resultados del coordinador

- Android compilado: **55 tests JVM, cero fallos/errores**, APK y APK de instrumentación construidos. APK instalado mediante actualización, sin desinstalar ni borrar modelos/grabaciones; SHA256 local e instalado coinciden: `af1491ac25dfded0f878478dfee91c71c52a44dc3f99e49ab61d3814f85f7726`.
- Modelo real Silero en Samsung A71: control de cinco chunks cero/reinicio PASS. Replay privado de la llamada completa, bloques60/120/240: **1187 decisiones por caso**, spans y padding correctos, máximas diferencias con host `2.0266e-6`, `1.8477e-6`, `1.6689e-6`. Tiempo del replay1.52–1.63s para37.98s de audio, **sin SCO/Whisper simultáneos**, no latencia live garantizada. Audios privados solo en directorios locales ignorados/app-private; temporales `/data/local/tmp` propios retirados tras las pruebas.
- Seis tests Python PASS. Cinco vectores C/Python y Kotlin exactos; codec C/Python sobre303840muestras: wire y PCM reconstruido idénticos, con EOS final correcto.
- ADPCM no es neutro: cambia algunos scores/segmentos. En esta llamada, umbral0.3 con bloques60/120/240 conserva el mismo intervalo `[77520,285120)` y tensor MEL original. Los bytes laterales reales son8.80/6.40/5.20kB/s respectivamente: **no presupuestar siempre bloques240**.
- El fixture de dígitos cambia metadata a569frames aunque el tensor coincide con el anterior572frames+65muestras de cola. Se volvió a inferir con569frames: conserva4/7/2/9 y10; WER estricto5/15, equivalencia numérica0/16. Tiempo48.1s bajo compilación simultánea/presión de memoria host, expresamente **no benchmark de latencia**. Ningún guion/referencia se introdujo en el decoder.
- Builds IDF shadow OFF y ON PASS. Primera prueba hardware ON detectó **stack overflow al emitir telemetría**, con reinicio a los5s; no se presentó como validación satisfactoria. El task tenía3072bytes frente a buffers locales más formateo de logs. Se amplió a6144bytes y añadió `stack_min_bytes`; la estabilidad del firmware corregido debe validarse antes de la llamada.

### Evidencia

`firmware/build/vad-compat-20261004/`: logs de builds, instalación/validación nativa, flash/verify y estabilidad. `firmware/build/asr-vad-compatibility-20261004/`: corpus, packets privados, expected scores, hashes, variantes de bloques y vectores sintéticos. `firmware/build/vad-host/`: codec C y cross-check completo. Véanse también `docs/android-vad-shadow.md` y `docs/vad-adpcm-compatibility.md`.

Los errores semánticos de Whisper no se declararon resueltos. El ASR desplegado sigue con su modelo previo; VAD es observación sincronizada, sin gates o pérdida deliberada de frames ASR.

### Despliegue corregido y estado de cierre

Firmware corregido **instalado y verificado por digest** en0x10000, SHA256 `a3daae564dd1624fb1901588a5e7a82deb8d7cdff1671837ebb9cbbea394b2c3`. Se preservaron bootloader, tabla de particiones, NVS y grabaciones. Configuración actual: MEL1 y lateral VAD1 activos, USB REF desactivado, consola115200, Wi-Fi no inicializado.

Después de ampliar la pila, **40segundos /8ciclos de telemetría sin overflow ni panic**. Mínimo libre de pila VAD2556bytes; heap idle96496bytes. Esto corrige el reinicio observado en idle, **no demuestra aún estabilidad durante una llamada concurrente**. El fallo inicial permanece documentado en su log, no se borró evidencia.

Resumen de sesión: compatibilidad implementada por flujo lateral versionado, modelo y runtime locales fijados, codecs cruzados y replay Android validados, APK actualizado y firmware corregido flasheado. Próximo paso: llamada20–30s con app en Iniciar y ESP32 seleccionado; comprobar ambos EOS, boot/session/offsets, watermark/UNKNOWN, pérdidas, stack bajo carga y ASR sin cambiar ni filtrar palabras. No añadir LLM/clasificador hasta validar esta captura y la precisión por separado. Recibo reproducible: `firmware/build/vad-compat-20261004/deployment-receipt.json`.

## Continuidad

Esta es documentación normal de implementación directa, no una fase SDD. Review mode sigue disabled/unmanaged. No se escribirá Engram mientras el hook no registre identidad runtime; nunca se inventa session_id.

## Primera llamada real — 2026-10-04

Llegaron ambos flujos, pero la prueba NO pasa: MEL321paquetes CRC correctos/2539frames contiguos, sin EOS; VAD671scores y50UNKNOWN_GAP,31080muestras desconocidas hasta202856 (15.32%,3.885s), sin EOS. Móvil sin drops/backend failures. Serial posterior muestra VAD dropped_raw28/dropped_wire260, frontend2746frames/resets56 frente a2539recibidos, SPPerrors1. Android cerró RFCOMM tras12s sin datos válidos y reconectó; el corte de datos fue anterior al cierre Android. Final ASR por inactividad, no cierre íntegro. Transcripción conserva7294 pero confunde palabras y hora: precisión no resuelta. Captura serie180s previa expiró antes de esta llamada; el serial posterior no certifica el orden HFP al colgar. Investigación de firmware pendiente, shadow sin gating. Evidencia privada local: firmware/build/vad-live-call-20261004/analysis-receipt.json y logs asociados.

### Corrección tras primera llamada

Corregido el reset por cada bloque offline en el drenaje SPP: descartar transporte no reinicia una fuente DSP continua. La diferencia207frames se explica en203frames offline; los4restantes no están localizados. Se conservan las invalidaciones de fallos reales de paquetes en vuelo y la protección de identidad/peer. Coalescing VAD15→30ms, máximo240muestras reales contiguas, sin padding ni cruces de gaps; el promedio observado antes era88.8muestras/paquete. Se captura una única EOS fuente ante ambos órdenes HFP/SCO antes de cambiar identidad. Esto NO garantiza entrega tras desconexión: peer antiguo sigue bloqueado. Nuevos contadores distinguen EOSqueued/processed/published/received/sent/offline.

Build IDF PASS; C estricto ordenEOS/cola/coalescing/gaps/tail e IMAgoldens PASS;4checks estáticos de contrato PASS, no emulan concurrencia RTOS. Firmware actualizado solo app0x10000, digest verificado, SHA256 `98dc388b258cfe853009da0caca9f1e0b9d04bd5728e75110f2c009b15b1e97d`,739504bytes. App/modelos/grabaciones/NVS sin cambios.40.14s idle conectado, sin panic/overflow, invalidaciones0, pilaVAD mínima2524bytes, heap91724bytes; Android recibe heartbeat. Lectura opcional de backup anterior interrumpida durante progreso, no declarada íntegra; backup previo existente conservado.

Estado: firmware instalado, validación live repetida PENDIENTE. No se afirma reducción de gaps ni mejora de WER; Whisperbase sigue equivocando palabras. Pedir usuario «listo» antes de abrir próximo registro serie para que no expire esperando la llamada. Usar el mismo guion, registrar toda llamada y colgado, correlacionar contadores EOS y UNKNOWN. Recibos: firmware-diagnosis-and-fix.json y deployment-fix-receipt.json en firmware/build/vad-live-call-20261004. Review disabled/unmanaged; memoria runtime no registrada, continuidad conservada localmente.

## Repetición controlada — 2026-10-04

MEL boot871038247/session1 completo:385CRCvalid,3069frames, fuente245580samples/30.6975s, gaps0,EOStrue,incompletefalse. Firmware frames3069=wire3069,SPPerror0/offline0/invalidations0, ambasEOSqueued/processed/published/received/sent1. Heartbeats permanecen sin cierre/reconexión observado. VADwiredrops260→0;rawdrop43 aún presente. Tras Detener Guardado normal se vació writer:953rows completas,945SCORE+1SCORE_EOS+1EOS+6UNKNOWN_GAP;242040samples evaluadas,3540UNKNOWN442.5ms/1.44149%. UNKNOWN incluye parciales descartados al reset de continuidad, no representa necesariamente radio loss. Referencia anterior15.32% era sobreprefijo sinEOS; no afirmar comparación idéntica de cobertura global.

ASR independiente sigue mal: sólo3000frames;69frames690ms omitidos deliberadamente por min100frames del assembler, residual fuente adicional7.5ms centrado. IncompleteASR NO implica transporte incompleto. Última inferencia7.761s; resultado37.577s despuésprimerMEL y7.087s despuésEOS; no latencia desde inicio telefónico. Palabras erróneas sin WER exacto hasta referencia literal confirmada. Próximo: resolver cola corta con contexto/versionado sin duplicaciones y validar modelos/precisión antesclasificador.

Corregida observabilidad writer:flush alEOS+cada1s en diskthread, sinI/Oreceptor.58testsJVM,0failures/errors,buildPASS. APK actualizado-rSHA2565655bcc1e9610a19fda1ce5e19b3f4c3a50e77693581d57413746ffdc65332ac; firmware/modelos/grabaciones/NVS no cambiaron. Grabación detenida normalmente paraflush; APKinstalación no borra datos. Serie propia detenida tras colgado/telemetría y puertoCOM6liberado; logflusheadoen cada lectura. Recibo completo firmware/build/vad-repeat-call-20261004/analysis-receipt.json. No declarar precisiónASR resuelta niVADsinUNKNOWN.
