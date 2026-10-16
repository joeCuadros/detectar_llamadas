# Contrato de diagnostico y deteccion progresiva

Fecha: 2026-10-04. Requisito del usuario: detectar conforme transcurre la llamada, acumular contexto de fragmentos y minimizar espera. No operar a ciegas. El modo ASR30s es referencia de calidad, NO aceptacion de deteccion en tiempo real.

## Lo que se implementa ahora

1. Referencia PCM fuente8k por USB del ESP32 clasico: tee antes del frontend, cola propia acotada, task de baja prioridad, offsets/sesion/CRC y EOS. No duplicar PCM en SPP ni bloquear BT/DSP. Captura temporal <=120s, opt-in de firmware diagnostico, perdida visible. USB921600 para no crear deficit de ancho de banda. WAV solamente para intervalos contiguos, sin ceros que disfracen huecos.
2. Android conserva paquetes MEL1 exactos en almacenamiento local mediante actor de disco independiente de ASR/receiver. Archivos por boot/sesion con controles, limites y metadata de EOS/drop/error/inicio parcial. Permite reconstruir matriz desde el mismo transporte real y repetir modelos/decoders sin otra llamada.
3. Metricas por ventana: offset/duracion fuente, modelo, tiempo de cola y de inferencia, timestamps monotonic. Separar espera para reunir contexto de tiempo de computo: RTF<1 no demuestra baja latencia de alertas.
4. A/B sobre la MISMA llamada: PCM->frontend oficial vs PCM->frontend ESP esperado vs mel recibido; integridad, waveform inteligibilidad/RMS/clipping/DC y errores por banda/coefficient; mismo decoder/modelo. Luego WER/CER contra referencia verificada. No cambiar cinco parametros simultaneamente ni insertar guion como prompt.

Todo local, sin subir llamadas a servicios. Preservar audios, NVS, modelos y transcripciones existentes. No reiniciar/flashear/instalar en llamada activa o con .part pendiente.

## Como se pasara a baja latencia (no implementado aun)

- Contexto acustico deslizante hasta30s, actualizaciones objetivo cada3-5s SOLO si tiempo de inferencia medido permite esa cadencia; ventanas solapadas y prefijos estables por LocalAgreement, no concatenacion duplicada de textos.
- Texto provisional separado de confirmado; revisiones y huecos marcados. Cancelar generaciones de llamadas antiguas, no la inferencia final por EOS. Cola acotada/coalescing de snapshots para no acumular retraso creciente.
- Medir/optimizar CPU del Samsung con variantes oficiales ggml y fallback de instrucciones antes de prometer3s. Si la plataforma no alcanza, informar limite o comparar ruta de dos pasos sobre mismas muestras, sin vender texto provisional como definitivo.
- Fragmentos de voz utiles y silencio deben segmentarse con detector validado; un umbral energetico improvisado no equivale a VAD. No eliminar voz suave para mejorar artificialmente un benchmark.

Referencias: [Whisper-Streaming y LocalAgreement](https://github.com/ufal/whisper_streaming), [paper de autores](https://aclanthology.org/2023.ijcnlp-demo.3/), [ejemplo stream oficial whisper.cpp](https://github.com/ggml-org/whisper.cpp/blob/v1.7.6/examples/stream/stream.cpp). El ejemplo es proof-of-concept, no prueba de latency/calidad en este hardware.

## Deteccion semantica progresiva: contrato posterior

El LLM/clasificador NO esta implementado. Cada evaluacion debe conservar contexto temporal, evidencia textual y estado provisional del ASR. Una palabra aislada no demuestra fraude. Niveles propuestos para acordar con asesor: indeterminado, observacion, precaucion, alta sospecha; no porcentajes de probabilidad sin calibracion.

El estado puede subir o bajar al llegar contexto que confirme o refute una hipotesis. Histeresis/confirmacion para evitar oscilacion, eventos con rango fuente y explicacion, diferenciando robocall (patron de automatizacion) de fraude (intencion semantica). No sumar todas las sospechas irrevocablemente ni tratar riesgo como culpa demostrada.

Metricas tesis: precision/recall/FPR por nivel, WER/CER, retraso desde primera evidencia verificable hasta aviso correcto, retraso de ASR provisional/confirmado, p50/p95 bajo carga, degradacion con gaps, CPU/heap/energia y casos negativos con palabras sensibles en contexto legitimo.

## ESP32-S3 N16R8

Placa adicional reportada por usuario con antena externa. No asumir flash/PSRAM instalada ni driver hasta identificar USB/chip. En la primera comprobacion solo COM6 CP210x clasico y COM7 modem Samsung; S3 no observado. No flashear un puerto adivinado.

S3 puede estudiarse como coprocesador de DSP/VAD/clasificadores compactos conectado por cable, pero no reemplaza directamente HFP/SPP: [Espressif documenta BLE sin Bluetooth Classic](https://docs.espressif.com/projects/esp-idf/en/v5.0.9/esp32s3/api-guides/ble/overview.html). Antena externa no agrega soporte Classic. El uso de S3 exige definir enlace/cableado/datos y validar por separado; no muda Whisper al microcontrolador por tener8MB PSRAM.

## Aceptacion

Diagnostico aceptado solamente con PCM y MEL de misma sesion alineados, CRC/controles correctos y metadata completa. Precision aceptada solo con llamada de referencia verificada. Tiempo real aceptado solo con avisos parciales utiles antes de colgar y latencia p95 medida; instalar archivos o pasar fixtures no satisface estos gates.


## Optimizacion CPU medida, no promesa de alertas

APKruntime CPU inicialmente instalado SHA256bea990c851cffce9c1231d1ca2c2468c31390be1cb07a471a668723cde15bd89,41testsJVMPASS. SamsungA71 confirma backendCPUadvanced1, FP16_VA1/DOTPROD1/NEON1, HWCAP119fff. Mismo base/beam5/temp0 yfixture29.17s: inferencia8.507s frente16.792s anterior (1.974x, una comparacion puntual), WERnumeric0/60/standard5numeros, frase criticaPASS. Tiempo no es p95 bajoSCO/calor; log firmware/build/whisper-accuracy/samsung-runtime-cpu-30s.log.

Cambio progresivo implementado: snapshots crecientes del mismo contexto a 10 s y 20 s, final a 30 s/EOS. Se reemplaza el parcial al revisarlo, sin duplicarlo ni tratarlo como definitivo. Cola acotada que preserva FINAL anterior ante colisiones (nueva omisión marcada incomplete). No se implementa LocalAgreement completo, overlap de 30 s ni LLM en este cambio. Objetivo 3–5 s pendiente de pruebas/optimización; primer parcial requiere 10 s más inferencia, no mínimo final demostrado.

### Gate de instalación (2026-10-04)

- 45 pruebas JVM pasaron tres ejecuciones consecutivas. APK progresivo instalado en Samsung mediante `install -r`, sin llamada activa ni archivos `.part`; se preservaron datos/modelos. SHA256 `E1ADF5B02A67539DB25989CA1754643238026BC6873491E9602AEFC9A2BC2622`.
- Prueba instrumental local MEL1→mel→Whisper base: PASS, 21 palabras sin errores, inferencia 5282 ms sobre fixture corto. No es una llamada ni valida aún la precisión bajo SCO.
- Firmware diagnóstico app-only instalado en ESP32 clásico COM6; autoprueba de frontend PASS y colas/drops en reposo cero. PCM USB y MEL móvil alineados preparados para la siguiente llamada consentida. No se ha capturado todavía esa referencia real.
- Nueva comprobación USB tras confirmación del usuario: CP210x COM6 y Samsung COM7, sin S3 ni dispositivos USB presentes con error. S3 no identificado ni flasheado.

### Replay progresivo y S3 identificado posteriormente

Samsung, test instrumental paced con fuente local 2917 frames/29.17925 s: PASS. Primer provisional no vacío a **15.559 s desde inicio**, EOS a 29.190 s y final a 38.072 s (8.882 s tras EOS). Se ejecutaron 3 trabajos y se publicó un único FINAL, sin duplicación/incomplete y con negación crítica conservada. WER estándar 5/60 = 8.33% (números), equivalente numérico 0/60. Log `firmware/build/whisper-accuracy/samsung-progressive-paced-replay.log`. Esto mide captura simulada + cómputo en el teléfono, NO Bluetooth/SCO ni p95. Primera alerta en 3–5 s sigue sin alcanzarse; tampoco se implementó el clasificador.

Tras intercambiar físicamente el clásico por el S3 en el mismo puerto, Windows enumeró **COM8 USB VID303A/PID1001**. `esptool chip-id` identificó ESP32-S3 rev0.2, MAC44:bd:8d:6b:0d:f8, PSRAM8MB y `flash-id` verificó **flash16MB**: N16R8 confirmado. Ambas operaciones de lectura usaron stub RAM/reset, sin escribir flash/NVS. COM6 dejó de aparecer durante el intercambio. Requiere reconectar el clásico para ensayo HFP; el S3 conserva su firmware y queda disponible para evaluar DSP/coproc posteriormente.
