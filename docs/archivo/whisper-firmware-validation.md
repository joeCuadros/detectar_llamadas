# Firmware Whisper MEL1: validacion local

2026-10-03. Implementacion directa; revision de recibos disabled/unmanaged.
Contrato compartido: [whisper-feature-wire.md](whisper-feature-wire.md).

## Implementado

- Fuente HFP PCM16LE/8k preservada. Modo normal nuevo `AUDIO_WHISPER_FEATURES=y`, SPP activo, Stage1 desactivado. Wi-Fi nunca se inicializa; no se transmite PCM1 simultaneamente.
- Remuestreo lineal2x determinista: muestras pares originales, impares promedio siguiente; siguiente final0. No recupera informacion superior4k. STFT400 centrada, periodic Hann, hop160, reflect inicial y padding waveform0 final. Produce floor(N8/80) frames por segmento; discontinuidad reinicia historial, no inserta audio supuesto.
- Bluestein400 implementa la DFT exacta mediante dos FFT1024 ESP-DSP por ventana. Filtros Slaney80 oficiales OpenAI Whisper commit `86098128c0b4f24f0e2aa2994de830614b474227`, NPZ SHA256 `7450ae70723a5ef9d341e3cee628c7cb0177f36ce42c44b7ed2bf3325f0f6d4c`; coeficientes sparse201x2, licencia MIT conservada.
- log10 energia piso1e-10, potencia sin /FFT. q8 paso1/16 antes del clamp/global-normalizacion que corresponde al movil. No sustituye los HTK26/13MFCC del Stage1.
- Rice3 conserva exactamente q8, predictor/mode/k por bloque independiente. Evalua32 costos sin crear32 bitstreams; codifica solo ganador y usa raw1 si no ahorra. CRC32 IEEE cubre cabecera28B+payload.
- Callback BT solo copia al rawqueue24; unico consumidor en modo features es worker core1/prio3. Owner SPP core1/prio5 consume cola separada8bloques (~640ms), mantiene una flight con cursor parcial, epochs/peer y watchdog10s. Capacidad basada en pausas observadas560ms, no correccion de deficit sostenido.
- EOS dispone4slots de metadatos fuente y4slots wire independientes de las colas de datos. Drena tail de la misma sesion antes de EOS; EOS1 precede datos de llamada2. Recursos publicados bajo lock solo tras taskcreate exitoso; fallo init no crea falso fallback PCM ni etiqueta bytes PCM como MEL1.
- Errores, frames descartados, clipping, queue, EOS drops, heap/largest/stack y elapsed mean/max frontend/codec se registran agregados cada5s. Tiempos son wall elapsed incluyendo preempcion, no CPU exclusivo.

## Pruebas ejecutadas

`firmware/tests/run_whisper_host.sh`: compilador cc/c++ WSL Debian, frontend C real con ESP-DSP1.7.0 ANSI FFT1024.

-4 vectores ventana (silencio, tono, impulso, ruido) contra DFT400 doble independiente. FFT error max4.7683716e-6, logmel1.1920929e-6 PASS.
- Streaming chunk arbitrario, lookahead/reflect inicial, EOS0, limites, gap, session/peer, staleEOS sin borrar nueva sesion, tail perdido sin PCM fabricado, entrada no finita PASS.
-176 matrices Rice/raw, roundtrip exacto, truncacion, limites, CRC vector123456789, controles y orden EOS/tail/dos llamadas PASS.

`firmware/tests/check_whisper_host_goldens.py`:

-9 fixtures frontend independientes compartidos,40frames cada uno: silencio,450Hz,1000Hz,ruido,DC e impulsos0/79/100/3208. Error logmel max0.003745079 PASS. Son goldens numericos, no prueba WER.
-6 goldens JSON compartidos encoder C/host: codec elegido,payload, cabecera, CRC y bytes MEL1 completos coinciden exactamente PASS.
-Regresiones anteriores `run_dsp_host.sh` Stage1 y audio_flow PASS.

Logs locales ignorados: `firmware/build/whisper-host-tests.log`, `whisper-shared-goldens-tests.log`, `whisper-feature-final2-build.log`, `whisper-legacy-final2-build.log`.

## Builds

|Perfil|Binario|Bytes|SHA256|
|---|---|---:|---|
|MEL1 ON / Stage1 OFF|firmware/build/firmware.bin|734624|CDA0B65B36D15898D8966CC6E25FB9BE5F79F3629DA6F72D52E36B01736076A6|
|PCM1 legacy / ambos DSP OFF|firmware/build/dsp-off/firmware.bin|685984|821E79AB56027ED1B678271B9FE75DDECF06DE59D80D80C197D5524465DE8FC7|

Ambos IDF5.4.1 builds PASS; app partition0x180000, MEL1 ocupa0xb35a0 y quedan0xcca60 (~53%). No NVS/bootloader/partition/APK ni grabaciones modificados por estas compilaciones.

Memoria estimada: frontend host23296B, twiddle4096, stagingq640+block940, dataqueue7520B, EOS payload96B, workerstack8192 y ownerstack6144 (2048 mas que legacy). Total incremental esperado ~47KiB incluyendo colas/TCB. La medicion del target se registra abajo; no equivale a memoria maxima bajo llamada. Coeficientes/goldens constantes van a flash, no matriz densa64KiB RAM.

Benchmark independiente de audios locales autorizados: Rice voz ~5176B/s, p951s~5243 y max1s~5277 incluyendo cabecera32B; delta4 previo no cumplia presupuesto. Esto no garantiza enlace real, calidad ASR o ausencia de bursts en otras llamadas.

## Despliegue firmware y arranque verificados por raiz

La raiz comprobo COM6 en legacy e idle: SCO0, SPPconnected0, sin flight ni queue pendiente. Instalo **solo app0x10000**, 734624B, SHA256 `CDA0B65B36D15898D8966CC6E25FB9BE5F79F3629DA6F72D52E36B01736076A6`; esptool verifico hash y termino exit0. NVS, bootloader y particiones preservados. Log: `firmware/build/whisper-feature-flash.log`.

Reset controlado y arranque nuevo, log `firmware/build/whisper-feature-selftest-boot.log`:

- Selftest **OPTIMIZED Bluestein400/ESP-FFT1024 PASS**: FFTerr5.637517e-6, melerr9.536743e-7.
- Estado target29040B, dataqueue7520B, payload reservadoEOS96B, workerstack8192B.
- Antes de BT: heap141516B, largest110592B. Despues de BT: heap114288B, largest106496B; stack libre worker5728B en idle.
- SPP modoBASIC, Wi-Fi no inicializado, wireMEL1, SCO0/sin llamada activa, errores0.

**Android todavia NO instalado:** pendiente confirmar telefono objetivo SamsungA71 o POCO. El selftest real valida numerica del backend optimizado y arranque, no entrega end-to-end ni transcripcion. Este agente solo actualizo el documento; no accedio a COM6/ADB, no recompilo y no modifico codigo durante esta actualizacion.

## Gates aun pendientes

1. Arranque/selftest optimized completado en idle; pendiente medir memoria/stack/latencia bajo llamada con HFP y SPP activos.
2. Llamada con serial activo, SPP conectado antes de hablar: SCO correcto, raw/feature drops0, EOS, CRC y offsets coherentes.
3. Whisper JNI externo/inferencia local y comparacion mismo audio/modelo, WER/CER espanol, latencia/energia. No afirmar reconocimiento correcto por pruebas numericas o build.
4. Usuario/raiz confirma telefono objetivo e idle/no.part antes de instalar Android. COM6/ADB no fueron usados por este agente.
