# Captura de referencia PCM alineada con MEL1 (diagnostico local)

2026-10-04. Solo ESP32 classic; sin cambios de codec, SPP, modelo o ASR.

## Punto y propiedad de captura

`whisper_transport.worker` envia copia no bloqueante del `audio_frame_t` consumido **antes** de remuestrear/frontend. El mismo boot_id, session, peer_epoch y source sample offset8k viajan en referencia y MEL1. No copia desde callback BT ni agrega PCM al SPP. Si rawqueue perdio muestras antes del consumo, sus offsets revelan el hueco; el tee no las reconstruye.

Cola propia8frames, capacidad maxima3840B PCM (+metadata), tarea core1/prio1/stack4096 inferior a DSP3 y SPP5. Solo esa tarea formatea, calcula CRC y escribe stdout; `flockfile` + un `fwrite` por linea evita mezclar console logs en medio de un registro. EOS/metadatos tienen4slots reservados fuera de dataqueue y se ordenan despues del tail de su sesion. Fallo asignacion desactiva diagnostico, no frontend.

Captura se desarma tras120s desde la primera muestra fuente (sin timer desde boot que caduque antes de la prueba). KindSTOP2 indica el offset limite; no se vuelve a armar sin reboot. Una llamada posterior puede publicar EOS sin PCM: el manifest marca stop, no audio inexistente. Diagnostico no sustituye transporte real-time progresivo ni se ejecuta normalmente.

## REF1

Una linea ASCII: `@REF1 ` + hex de paquete binario + newline. Sin audio en salida de tools/colector; serial-private.log local contiene audio sensible.

Cabecera32B little endian:

|Offset|Campo|
|---|---|
|0|REF1 magic4|
|4|boot_id u32 (igual MEL1)|
|8|session u32|
|12|peer_epoch u32|
|16|offset source8k u32; EOS cursor final|
|20|payload bytes u16 <=480, par|
|22|kind u16: data0, EOS1, STOPcap2, ARMED3|
|24|dropped PCM samples u32 acumulados del tee|
|28|sequence u32 de registros USB|

PayloadPCM16LE, despues CRC32IEEE sobre cabecera32+payload, excluye su CRC4. Controles payload0. Maxline1039B. Control_drops aparece en log agregado AUDIO_REFERENCE cada5s; no se suma a muestras (unidades diferentes). Una linea incompleta/corrupta se rechaza, nunca se repara por silencio.

UART921600 es obligatorio al compilar el flag. PCMhex16kB/s=>32kB/s payload mas cabecera (~42kB/s con callbacks120B), debajo de921600/10=92.16kB/s teoricos. **No garantiza** ausencia de drops por scheduling/USB: contadores, CRC, seq y offsets deben validarse en llamada. +~8KiB RAM diagnostico; heap/stack reales pendientes.

## Build aislado / rollback

Flag `CONFIG_AUDIO_USB_REFERENCE` defaultn; configuracion normal sigueOFF/console115200. Build preparado en `firmware/build/usb-reference/`, sdkconfig propio copiado del normal con USB_REFERENCE=y y ESP_CONSOLE_UART_BAUDRATE=921600. Seleccionar ESP_CONSOLE_UART_CUSTOM (misma UART0, TX1/RX3): IDF5.4 deja el baud readonly/default115200 bajo UART_DEFAULT. Eliminar/alinear aliases legacy CONFIG_CONSOLE_UART_* de la copia para no reactivar DEFAULT. La guard de compilacion rechazo los primeros intentos115200; no se desplegaron. Defaults diagnosticos reproducibles: firmware/tests/usb-reference.defaults, cargados despues de los normales. No tocar NVS, bonding, APK ni archivos originales.

```
idf.py -C firmware -B D:/proyectos/proyecto/detectar_llamadas/firmware/build/usb-reference -D SDKCONFIG=D:/proyectos/proyecto/detectar_llamadas/firmware/build/usb-reference/sdkconfig -D "SDKCONFIG_DEFAULTS=D:/proyectos/proyecto/detectar_llamadas/firmware/sdkconfig.defaults;D:/proyectos/proyecto/detectar_llamadas/firmware/tests/usb-reference.defaults" build
```

Root autoriza flash solo tras idle/SCO0/sin.part; luego confirmar boot/selftest y UART921600, heap, SPP conectado antes de llamada. Guardar/restaurar app normal despues del ensayo cuando usuario este idle; no dejar flag diagnostico como produccion.

## Colector

Ejecutar solo cuando COM6 reservado para este colector y root verifica el estado. Directorio salida **nuevo/vacio**; nunca append a captures anteriores:

```
python firmware/tests/capture_audio_reference.py --port COM6 --seconds 600 --out firmware/build/reference-call-UNIQUE
```

Usa pyserial configurando DTR/RTSfalse antes de abrir, sin reset. Tiempo host configurable hasta600s para esperar al usuario, independiente del limite firmware120s desde primera muestra. Log privado limitado32MiB; fallo serial/cap/interrupcion finaliza manifest marcado incompleto. Guarda serial privado y genera manifest.json; cada intervalo contiguo es su propio .pcm/.wav8k mono16. No rellenar gaps ni presentar concatenacion como waveform continua. Offset/CRC/seq/EOS/cap/drops quedan visibles; sin EOS implica captura incompleta. CLI muestra solo conteos y ruta manifest, nunca hexadecimal/transcripcion/audio.

Para log ya guardado, `--input-log PATH --out NEWDIR` en lugar de --port. Esta conversion no accede al hardware.

## Pruebas y aceptacion

`python firmware/tests/test_audio_reference.py`: 6testsPASS (contiguous+EOS, gap/order sin fill, CRC/truncation, missingtail+STOP, bounded lines/no sobrescribir, data tardia despues de EOS). `audio_reference_limit_test.c` ejecuta helper real de limites120s/idle/no-rearm y orden EOS reservado. Firmware builds normal y diagnostico; init flags+numerical optimized frontend tienen que confirmarse en hardware. Prueba debe recolectar MEL1 movil y PCM USB del mismo boot/session, conservar offsets originales, y rechazar comparar como completo si hay drops/gaps/CRC/EOS faltante.

ASRprogressive debe medirse separadamente (cola/model inference/RTF/latencia), no prometer precision o mejorar por esta captura. No subir las grabaciones, no transcribir desde este colector, no reproducir automatico.

## Artefactos verificados (sin flash por este agente)

- Diagnostico: `firmware/build/usb-reference/firmware.bin`, **736240B**, SHA256 **3FF0B16DB6D76F12E90171E5F0379858B87F9A7DCF4325EDC9CEDBA6CDCDF9DA**, IDF5.4.1 buildPASS exit0. Generado: USB_REFERENCE=y, consoleCUSTOM UART0/TX1/RX3/921600; archivo SDK aislado. Log `firmware/build/usb-reference-custom-build.log`.
- NormalOFF/115200 final buildPASS: `firmware/build/firmware.bin`, **734672B**, SHA **256F381F355C7656C55DE66D5CBF7DC196C322885637D114438D5DA19A89D2AA**; log `firmware/build/usb-reference-normal-final-build.log`.
- Rollback exacto antes de cambios: `firmware/build/usb-reference/rollback-normal.bin`, 734624B SHA **CDA0B65B36D15898D8966CC6E25FB9BE5F79F3629DA6F72D52E36B01736076A6**; no sobrescrito.
- Tests6collectorPASS `usb-reference-host-tests.log`; helper C realPASS `usb-reference-limit-tests.log`. `git diff --check` sin errores.

El gate de flash/arranque fue completado por raiz como se documenta abajo. Sigue pendiente llamada bajo carga. No afirmar que tee no perturba timing hasta medir dropped_samples/raw/featurequeues/SCO y comparar con normal. Este agente no accedio COM6/ADB ni inicio llamadas.

## Arranque hardware verificado por raiz

Tras comprobar idle y ausencia de .part, raiz instalo **solo app0x10000** del diagnostico SHA256 `3FF0B16DB6D76F12E90171E5F0379858B87F9A7DCF4325EDC9CEDBA6CDCDF9DA`. Esptool verifico hash y termino exit0, sin eraseNVS; bootloader/particiones preservados. Log: `firmware/build/usb-reference/flash.log`.

Reset controlado y captura de arranque a **UART921600**, log `firmware/build/usb-reference/boot-validation.log`:

- Selftest frontend optimizado **PASS**, FFTerr5.637517e-6, melerr9.536743e-7; Wi-Fi no inicializado.
- Referencia armada: limite120s empieza con primera muestra fuente, no desde boot.
- Idle heap105252B, largest98304B; stack libre features5760B, referencia1004B.
- Queues0, dropped_samples0, control_drops0, stopped0; SPP0/SCO0 antes de reconectar usuario.

Esto completa solamente el gate de arranque. **La llamada bajo carga y la captura PCM/MEL alineada siguen pendientes**; no se ha demostrado ausencia de impacto en timing, suficiencia de stack durante maxima carga ni calidad ASR. Futuro colector guarda @REF1 en log privado, nunca hexadecimal de audio en salida de tools. Restaurar firmware normal cuando termine el ensayo y el dispositivo este idle. Esta actualizacion solo modifica el documento: sin dispositivos ni builds por este agente.
