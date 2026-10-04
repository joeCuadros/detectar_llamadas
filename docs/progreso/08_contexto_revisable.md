# 08. Contexto revisable: eventos y procedencia

> Registro del workspace de desarrollo. Publicar este capítulo no publica automáticamente el código ni garantiza reproducción desde un clon limpio.

## Alcance

La segunda etapa conecta los resultados **aceptados** de Whisper a un historial
estructurado, local y acotado. No es todavía un detector de fraude, un modelo
entrenado, una probabilidad calibrada ni una reparación de la transcripción.
No añade inferencia en el ESP32, acceso a Internet o análisis desde la interfaz.

## Contrato

- Identidad: boot, sesión y generación del propietario ASR.
- Cada revisión conserva offset y final de fuente (muestras a 8 kHz), modelo,
  texto ASR original sin `trim`, tiempo de envío y aceptación monotónicos.
- Revisiones de 10/20/30 segundos con el mismo offset sustituyen la observación,
  no son tres evidencias independientes. Un final puede acortar el provisional;
  el siguiente rango comienza después del prefijo final.
- Rangos superpuestos de offsets diferentes se rechazan y marcan información
  incompleta. Un final ya confirmado no se reemplaza por un provisional tardío.
- Cambio de sesión limpia el contexto; generaciones viejas no lo contaminan.
  Una discontinuidad conserva finales anteriores y elimina provisionales.
- EOS (`ended`) registra fin de fuente. `resultsComplete` requiere evento
  separado `Drained`: puede llegar EOS mientras Whisper sigue calculando.
  Drenado no significa transcripción correcta ni cobertura sin pérdidas.
- Silencio omitido, errores, saturación y texto vacío son información desconocida,
  no prueba de ausencia de fraude. Los rangos disponibles quedan en el snapshot.

## Recursos y concurrencia

`ContextWorker` posee un hilo y cola de 32 eventos. El envío sólo realiza copia
acotada y operaciones de cola; no ejecuta callbacks de consumidores, inferencia,
archivos ni esperas por procesamiento. El hilo publica snapshots inmutables.
El historial limita 64 revisiones, 16000 caracteres y 16 anotaciones de desconocido.
Cualquier descarte o truncamiento marca `incomplete`. El servicio crea un worker
por propietario y lo cierra después de invalidar Whisper; cierre despierta el
hilo y rechaza nuevos envíos. No bloquea el receptor esperando finalización.

## Archivos

- `aplicativo/app/src/main/java/com/app/dectectarllamadas/context/ContextLedger.kt`:
  eventos, ledger puro, snapshots y worker.
- `aplicativo/app/src/main/java/com/app/dectectarllamadas/asr/WhisperAsrWorker.kt`:
  entrega de resultados nativos aceptados y cobertura desconocida.
- `aplicativo/app/src/main/java/com/app/dectectarllamadas/AudioForegroundService.kt`:
  ciclo de vida propietario.
- `aplicativo/app/src/test/java/com/app/dectectarllamadas/ContextLedgerTest.kt`:
  reemplazos, final reducido, solapamiento, EOS antes del final, identidad,
  discontinuidad, límites y cierre.

## Verificación y siguiente paso

Ejecutar desde `aplicativo`: `./gradlew testDebugUnitTest`.
Gate estable ejecutado: **73 pruebas JVM sin fallos/errores**, `assembleDebug`
y `assembleDebugAndroidTest` correctos. El APK fue actualizado sin desinstalar;
el hash del modelo local antes/después coincidió. La instrumentación de la etapa
anterior pasó, pero no mide semántica contextual en una conversación real.
La compilación/JVM debe verificarse antes de instalar; esta etapa no incluye
una nueva medición en llamada real ni garantiza latencia en el teléfono.

El siguiente paso consume snapshots, no cadenas de estado/UI ni archivos `.txt`:
hechos contextuales revisables, negaciones y niveles explicables en modo sombra.
Debe considerar revisiones provisionales y desconocidos antes de alertar.

## Límite de rollback

Retirar el cableado del servicio y el parámetro contextual de Whisper restaura
ASR sin consumidor contextual. No cambia firmware, modelo, grabaciones o frontend.
