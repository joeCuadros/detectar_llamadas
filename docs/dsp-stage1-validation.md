# DSP stage1: contrato y validación

## Alcance

Incremento acústico local, **sin clasificar robocall/fraude**. No modifica PCM1, SPP BASIC, CVSD8k, Wi-Fi no inicializado ni watchdogs. No Android, ASR, LLM o metadatos nuevos por Bluetooth.

## Dependencia fijada

- [ESP-DSP oficial1.7.0](https://components.espressif.com/components/espressif/esp-dsp/versions/1.7.0): manifest `firmware/main/idf_component.yml` con versión exacta1.7.0.
- [Manifest de esa versión](https://github.com/espressif/esp-dsp/blob/v1.7.0/idf_component.yml) requiere IDF>=4.2; compilación en IDF5.4.1. [Licencia Apache2.0](https://github.com/espressif/esp-dsp/blob/v1.7.0/LICENSE).
- Component Manager verificó hash `42dce32d46ac93dc11f60d368e29a830e9661c7345d794b8a45c343479cae636`; lock generado ignorado por política existente del repositorio, manifest exacto versionado.
- ESP32 usa `dsps_fft2r_fc32_ae32` optimizado, seguido de bit reversal. FFT compleja256 con entrada real e imaginario0; se conservan129 bins positivos. No se interpreta salida empaquetada de otra API ni se duplica su escala. Kconfig del componente permite máximo mínimo512; la operación y tabla de trabajo reales usan256.

## Contrato `stage1-v1`

| Parámetro | Definición |
|---|---|
| Entrada | PCM16LE mono8k, normalización /32768; sin preénfasis/AGC/DC removal |
| Ventana | Hann simétrica `0.5-0.5cos(2πn/199)` sobre200 muestras25ms |
| Salto |80 muestras10ms; primer resultado sólo tras200 muestras reales |
| FFT |256, relleno ceros después de ventana; FFT sin normalizar |
| Potencia |129 bins0..128, `(Re²+Im²)/256`, sin duplicar interior |
| Mel | HTK `2595log10(1+f/700)`,26 triángulos continuos0–4000Hz,28 bordes equiespaciados en mel; sin redondeo a bins/normalización de área |
| Log | Log natural `ln(max(sum(power*weight),1e-12))` |
| DCT | DCT-II ortonormal,13 coeficientes C0..C12; C0 conservado, **no reemplazado por logenergía**; sin liftering/deltas |
| RMS | RMS normalizado de200 muestras sin aplicar Hann |
| Posición | Sesión, peer epoch y sample_offset de la primera muestra de ventana |

Filtros dispersos: por bin como máximo dos bandas/pesos; no matriz26×129. Tablas, scratch y buffers se generan/asignan sólo al inicializar. Tras EOS no se inventa relleno para el tail incompleto.

## Aislamiento frente al audio

- Callback Bluetooth intacto; SPP owner tap una sola vez al formar una trama validada, antes de enviar. No tap en cada fragmento/reintento WRITE.
- Cola DSP independiente de6 mensajes copiados, envío sin espera; nunca compite como consumidor de cola PCM. Core1 prioridad3, inferior al transporte5.
- Gap de offset/sesión/peer distinto borra overlap; offline/error transporte/overflow DSP cambia generación. Mensajes viejos se descartan; no se unen muestras antes y después de pérdidas. EOS sólo termina el estado DSP, no el canal SPP.
- Inicio numérico antes de activar Bluetooth. Si no hay memoria, falla FFT/selftest o no se puede crear tarea/cola, se libera ese estado y **sólo se desactiva DSP**. CONFIG_AUDIO_DSP_STAGE1 permite apagarlo.
- El presupuesto inicial heap/contigüidad debe verificarse en arranque: la tarea se crea antes de Bluetooth; no afirmar ausencia de regresión de memoria hasta comprobar boot BT y llamada.

## Validación offline reproducible

`firmware/tests/dsp_reference.py` usa Python math y DFT directa en doble precisión, sin llamar ESP-DSP ni reutilizar tablas C. Vectores sintéticos: silencio,440HzPCM cuantizado, impulso en muestra100 y LCG reproducible. Produce JSON y header de goldens (FFT positivo compleja, logmel, MFCC, RMS).

`sh firmware/tests/run_dsp_host.sh` en WSL compila **fuentes ANSI reales ESP-DSP1.7.0**, no un FFT fake, con shims sólo para headers de plataforma. Máximos observados: FFT2.38419e-6, logmel0.00239563, MFCC0.00173759; frontend host6608B. Tolerancias: FFT1e-4+1e-4|ref|, logmel/MFCC3e-3+1e-4|ref|, RMS1e-5. Silencio finito y sin NaN.

Regresiones streaming: bloques arbitrarios de1/3/17/80/2/137/5/240 muestras equivalentes a bloques240; offsets de ventanas; gap que descarta199 muestras acumuladas; EOS sin padding; cambios de sesión/peer; rechazo de byte impar y generaciones antiguas después de overflow/offline. Helpers de transporte previos siguen probados.

La prueba host ANSI **no valida por sí sola la implementación optimizada Xtensa**. El firmware ejecuta los mismos goldens contra su backend optimizado al boot y desactiva DSP si no concuerda. El dispositivo pasó el selftest después del despliegue autorizado, según la sección siguiente.

## Telemetría y memoria

USB cada5s: ventanas, tiempo wall elapsed promedio/máximo por ventana (incluye preempción, **no CPU exclusivo**), cola, enqueue drops/stale, resets/errors, heap/mayor bloque libre/stack libre. Resume RMS, primer logmel y MFCC0..2 de la **última ventana retenida**, con sesión/offset; tras EOS es historia, no estado de llamada actual ni diagnóstico de fraude. No logging100Hz.

Presupuesto estimado: frontend target~6.6KiB, tabla FFT1KiB+rev lookup init, estado/features~0.3KiB, payload cola3024B, stack6144B, overhead RTOS/heap. Total~18KiB, scratch<10KiB (no cuenta cola/stack). El boot imprime tamaños `sizeof` reales y heap_delta. Mediciones runtime/stack y continuidad de voz pendientes.

## Criterio antes de avanzar

### Artefactos compilados, 2026-10-03

| Variante | Binario | Tamaño | SHA256 |
|---|---|---:|---|
| DSPon | `firmware/build/firmware.bin` |727328B (`0xb1920`,54% partición libre)| `A12E09D2872DA96A05644CD735A4B2323116B2BC9BC4CE8350A4B2627A17CF69` |
| DSPoff aislado | `firmware/build/dsp-off/firmware.bin` |685712B (`0xa7690`,56% partición libre)| `8AFF7E4F17A992E0511585C1F28B2255FEA599523F2B27B55F94D38A0CDB993C` |

Builds PASS: `firmware/build/dsp-on-build-final.log` y `firmware/build/dsp-off-build-final.log`. Ambos mantienen `AUDIO_TRANSPORT_SPP=y`, `BT_SPP_ENABLED=y`, diagnóstico BT-only apagado. DSPoff usa SDKCONFIG aislado, no modifica la configuración normal DSPon. El objeto Xtensa `dsp_stage1.c.obj` tiene referencias a `dsps_fft2r_fc32_ae32_`; confirma selección del backend optimizado, no su exactitud en dispositivo todavía. FFT de operación256, límite configurado512 (menor opción disponible del componente).

Regresiones host: `firmware/build/dsp-host-validation.log`; referencia cuatro vectores, streaming y helpers de transporte PASS. `git diff --check` PASS. Rollback pre-DSP preservado con SHA256 `2BBC36918CF1A442BB81E6D9B4BD9DF3013D8F088662D3990008ECA6CF94BA09`. Sin flashear ni usar COM6/ADB durante esta implementación.

### Despliegue y selftest ESP32, 2026-10-03

Después de autorización y comprobación de teléfono idle/sin `.part`, se instaló **DSPon** con hash anterior, sin borrar NVS ni instalar/modificar APK. Logs: `firmware/build/dsp-stage1-flash.log` y `firmware/build/dsp-stage1-boot.log`.

- Selftest optimizado real **PASS**: máximo FFT2.145767e-6, logmel0.003494263, MFCC0.001487732; comparación usa tolerancia absoluta **más relativa**, no sólo absoluta.
- DSP core1 prioridad3; `sizeof(frontend)=6592`, estado7848B, cola payload3024B, stack6144B. Heap consumido al iniciar18360B; antes de Bluetooth heap177968B/mayor bloque110592B.
- Bluetooth y SPP BASIC arrancan normalmente; **Wi-Fi no inicializado**. Después de BT: heap146844B/mayor bloque110592B, stack DSP libre3680B en idle. No panic/reinicio ni error/drops DSP durante20s observados.
- Originales preservados:16PCM,4001520B, mismos nombres/tamaños; ninguna `.part`. Metadata pre/post `firmware/build/dsp-preinstall-recording-metadata.txt` y `dsp-postinstall-recording-metadata.txt`.
- No se inició llamada, captura ni reproducción automáticamente. Puerto COM6 cerrado para monitor de próxima llamada. **Pendientes**: tiempo por ventana y presión de cola bajo voz real, estabilidad SCO/SPP y nueva grabación comparada; boot correcto no demuestra ausencia de regresión bajo carga.

### Primera llamada DSP1: extracción correcta, transporte aún no validado

Prueba del 2026-10-03, archivo `Llamada_8698151870563648258.pcm`: **521040B /32.565s**, publicado14:36:59 con motivo `no-pcm-incomplete-eos-missing`. El monitor serial de240s había expirado antes de esta llamada; las métricas ESP32 son retenidas, no una cronología del intervalo activo.

- DSP: **2730 ventanas**, wall elapsed promedio222µs/máximo591µs, cola final0, drops0/stale0/errors0, resets117. El coste incluye preempción; no es CPU exclusivo. Los resets son compatibles con discontinuidades observadas, no demuestran que DSP las causó.
- SCO:4797/4816 paquetes correctos (**99.605%**),1 erróneo/18 no recibidos, TX4814/discarded0. No reaparece el antiguo patrón periódico30ms activo/67.5–75ms cero.
- Contabilidad exacta: **655680B entrada =77520B overflow +130800B offline +447360B completados**. Android recibió esos mismos447360B, sin rechazo ni descarte. Overflow11.82% de entrada; offline equivale a8.175s de PCM, pero los contadores retenidos no localizan cuándo ocurrió.
- Android insertó **32 huecos /36840 muestras /4.605s**,14.14% de la duración guardada; hueco máximo570ms. Pico20592, sin clipping ni DC significativo. No atribuir todo cero a pérdida ni interpretar el porcentaje de bloques activos como calidad global: excluye bloques totalmente perdidos.
- Logs Android: canal HFP RFCOMM abierto14:36:15.872 y SPP14:36:24.431, **8.559s después**. Esto respalda un canal de datos no preparado desde el principio, pero apertura HFP RFCOMM **no equivale al instante de apertura SCO**, ni prueba que los130800B offline correspondan íntegramente a ese intervalo.
- EOS ausente: la cola PCM de24 callbacks típicos120B cubre aproximadamente180ms, no720ms; una pausa breve puede provocar overflow aun con errores/failed finales0. Los caminos preexistentes de cola llena al insertar EOS o cambio de peer epoch al desconectar HFP pueden perder marcador/tail; sin serial durante la llamada no se determina cuál sucedió.

**Conclusión:** extracción DSP numérica y bajo coste observados, pero **audio end-to-end no validado**. La pérdida en cola/transporte empeoró frente a la llamada pre-DSP; no está demostrada causalidad del DSP. No se redimensionan colas, cambian prioridades ni filtra audio por conjetura.

Siguiente prueba: monitor serial activo y confirmación `SPP connected=1` **antes de marcar**, manteniendo DSPon; observar deltas de cola/congestión/offline/EOS hasta colgar. Si persiste, A/B DSPoff con el mismo procedimiento y condiciones. Artefactos: `firmware/build/dsp-call1-retained.log` y `firmware/build/dsp-call1-quality/android.log`; WAV local conserva el payload PCM sin alteraciones. No se reprodujo, transcribió ni subió audio durante este análisis.

### Llamada entrante DSPon preconectada: overflow y bucle de power management

Log completo `firmware/build/dsp-incoming-call-live.log`, sesión2. SPP estaba conectado antes de la llamada. Tiempos siguientes son **uptime ESP32 en ms**, no timestamps de recepción USB (el monitor agrupa/fragmenta texto).

| Uptime | Evento/estado observado |
|---:|---|
|13402456|CALL_IN_PROGRESS, solicitud audio ESP_OK, SCO CONNECTING|
|13402556|SCO CVSD CONNECTED, sesión2|
|13402606|Primer comando sniff ACL, rechazo modechange ACTIVE/status0x20|
|13404946|cola18, connected1/cong0/flight0; pending504B/cursor0 recién creado; overflow ya +15120B|
|13409976|cola18; overflow acumulado sesión +44640B; completados +71040B|
|13414996|cola18; overflow +60240B; completados +135840B|
|13420026–13420046|cola20, flight1, pending504B/cursor0/age40ms; overflow +72960B|
|13422426|SCO DISCONNECTED, CALL0; sin cerrar canal SPP|
|13425086|cola0/flight0, connected1, failed0/errors0; sesión drenada|

Delta sesión: **316560B entrada =81840B overflow (25.853%,5.115s) +234720B completados**, offline adicional0. Grabación316560B/19.785s publicada por `call-end`; Android completa40920 muestras faltantes5.115s, incluida contribución final del offset EOS. Por tanto esta prueba **sí finalizó con EOS**, a diferencia de la anterior; el firmware no registra cada envío EOS individual y la publicación Android confirma la finalización. Sin clipping ni antiguo patrón periódico, pero las pérdidas irregulares importantes impiden validar continuidad.

DSP añade1397 ventanas y36 resets; conserva promedio wall222µs/máximo591µs, drops/stale/errors0, heap final141016B/mayor bloque110592B/stack3648B. Snapshot SCO2334RX/2313correctos99.100%,21none/err0; fue consultado antes de terminar, **no necesariamente contador completo hasta colgar**. No WARN3s/CLOSE10s, callback de congestión SPP ni fallo WRITE observados. Snapshots5s no excluyen pauses más cortas o cambios entre mediciones.

Hallazgo independiente: **483 comandos sniff,482 rechazos modechange0x20 y482 errores BT_APPL hci_status32**, empezando50ms después de SCO CONNECTED, repetidos habitualmente20–30ms durante la llamada; último intento13422366. [Bluetooth SIG define0x20 como Unsupported LMP Parameter Value](https://www.bluetooth.com/wp-content/uploads/Files/Specification/HTML/Core_v6.3/out/en/architecture%2C-change-history%2C-and-conventions/controller-error-codes.html), no error de formato PCM. Un bucle y logging tan frecuentes son una hipótesis concreta de presión en BT/UART; **coincidencia temporal no certifica causa del overflow**.

Lectura del SDK instalado5.4.1: `bta_dm_pm_sniff` llama `BTM_SetPowerMode`, que emite HCI sniff; `bta_dm_pm_btm_status` marca modo fallido al rechazo, mientras `bta_dm_pm_cback` limpia esa marca ante un nuevo evento de servicio. RFCOMM WRITE pasa por busy de JV y el servidor SPP usa perfil PM JV_ALL. Fuentes primarias: [PM](https://github.com/espressif/esp-idf/blob/v5.4.1/components/bt/host/bluedroid/bta/dm/bta_dm_pm.c), [JV](https://github.com/espressif/esp-idf/blob/v5.4.1/components/bt/host/bluedroid/bta/jv/bta_jv_act.c). No se determina el iniciador de cada intento sin trazas internas adicionales. La [API GAP pública5.4](https://docs.espressif.com/projects/esp-idf/en/v5.4/esp32/api-reference/bluetooth/esp_gap_bt.html) no ofrece setter de sniff/force-ACTIVE; QoS/t_poll y controller sleep no son sustitutos demostrados. No se modificó SDK/configuración/código.

Siguiente discriminación recomendada: **A/B DSPoff** con SPP preconectado y serial activo, comparar overflow y frecuencia sniff bajo mismo procedimiento. Si persiste el bucle, investigar política PM/costes de logging separadamente; no ocultar errores ni usar API privada como reparación no verificada. El baseline pre-DSP disponible no contiene sniff repetido, pero no demuestra comparabilidad completa de filtro, dirección de llamada y estado PM.

### Ensayo A/B DSPoff preparado; resultado pendiente

El usuario autorizó «Hazlo». Root comprobó ambos `mCallState=0` y ausencia de `.part`, cerró el monitor previo e instaló **sólo la aplicación de firmware en0x10000**: `firmware/build/dsp-off/firmware.bin`,685712B, SHA256 `8AFF7E4F17A992E0511585C1F28B2255FEA599523F2B27B55F94D38A0CDB993C`. Esptool verificó hash y terminó con código0; **NVS, bootloader, tabla de particiones y APK intactos**. Log: `firmware/build/dsp-off-ab-flash.log`.

Monitor DSPoff iniciado por root por600s: `firmware/build/dsp-off-ab-call-live.log`, sesión de proceso6443; COM6 reservado, no abrir simultáneamente. Estado idle observado: SCO0, contadores0, SPP connected1, heap160144B. **La llamada comparativa del usuario y sus resultados siguen pendientes**; este estado verifica preparación y no demuestra que apagar DSP elimine overflow o el bucle sniff.

### Intento DSPoff sin SCO: comparación A/B no válida

Después de que el usuario indicó «colgué», root observó estado retenido entre uptime220895–230915ms: **SPP connected1, SCO0/session0/callbacks0 y contadores entrada/drop/completed0**. Android también registró PCM packets0/bytes0 mientras aumentaban los heartbeats; listado de archivos sin nueva PCM (última14:47). Esto sólo demuestra que **no llegó un enlace SCO/audio al ESP32 desde ese arranque**; no permite concluir que el usuario no realizó una llamada ni evaluar pérdida/calidad con DSPoff.

Además, el monitor `firmware/build/dsp-off-ab-call-live.log` falló14:56:40 por `UnicodeEncodeError` al imprimir en stdout cp1252 bytes decodificados corruptos; el archivo contiene los bytes anteriores al fallo. Root realizó después lectura robusta UTF-8 por12s, guardada en `firmware/build/dsp-off-ab-retained.log`, y liberó COM6. El fallo del monitor no es prueba de fallo del firmware ni de ausencia de llamada.

**A/B inconcluso. DSPoff permanece instalado.** Pendiente confirmar si la salida Bluetooth «ESP32» quedó seleccionada después del reinicio y repetir con canal SPP preparado/SCO verificado y monitor robusto. No se modificaron fuentes ni hardware en esta actualización documental.

### Segundo intento DSPoff: pérdida grave también sin DSP

El nuevo intento sí recibió SCO. Retención `firmware/build/dsp-off-ab-retained2.log`: **513480B entrada =485640B overflow (94.578%) +27840B completados**, offline0/failed0/errors0; SPPconnected1 y cola final0. Snapshot SCO3941RX/3857correctos97.869%,84none, callback máximo8086µs; DSP permanecía apagado desde la instalación sin otro reinicio. Android generó14 pequeños PCM que suman27840B/1.74s (58 tramas), ninguno finalizado por call-end;9 por falta de PCM/EOS y5 por cambio de sesión/gap grande.

No hubo serial live válido durante ese intervalo: **no es una comparación limpia de rendimiento**, pero demuestra que el DSP no es condición necesaria para el fallo de transporte. No adjudicar94.58% exclusivamente a DSP, sniff o UART sin cronología del intento.

### Reparación local acotada del owner SPP, pendiente de ensayo

Se identificó una latencia artificial preexistente: `spp_stream_task` hacía `vTaskDelay` al final de **cada** iteración incluso con completion/backlog. Con tick100Hz, la petición5ms se redondeaba explícitamente a1tick (hasta≈10ms según fase), no5ms. Si gaps impiden agregar y se envían120B por iteración, esa penalización puede limitar drenaje y amplificar overflow; por sí sola no explica los contadores anteriores.

Cambio autorizado exclusivamente en firmware propio: conservar handle del owner creado antes de Bluetooth (no se elimina con BT activo), notificar desde WRITE/CONG/SRV_OPEN/CLOSE **después** de locks. Las notificaciones son pistas contadas, no sustituyen epoch/gate/cursor protegidos. Pending wire espera un evento hasta10ms para mantener watchdogs; completion ya disponible se procesa sin tick extra. Sin pending wire se vuelve a `xQueueReceive`, que bloquea cuando idle y drena backlog inmediato. No busy-spin, resize de cola, API BT privada, parche SDK ni cambio de protocolo/codec/DSP tap.

Regresión C del helper usado por el owner: espera finita pendingwire, espera0 para completion/nextframe, cursor parcial24+120 sobre144B sin header nuevo. Se mantienen las regresiones de epochs, watchdogs y frontend DSP. Estos tests no simulan ni certifican scheduling FreeRTOS/Bluetooth real; la mejora end-to-end requiere llamada controlada posterior. No se desplegó hardware al implementar esta reparación.

Builds de reparación PASS: `firmware/build/spp-event-dsp-on-build.log` (727360B/0xb1940) y `firmware/build/spp-event-dsp-off-build.log` (685760B/0xa76c0). Frontend ANSI/referencia/streaming y helpers C PASS; `git diff --check` PASS. No cambios Android ni instalación. DSPoff anterior continúa instalado hasta autorización de despliegue de la reparación.

### Reparación owner desplegada con DSPoff; llamada pendiente

Root comprobó ambos estados de llamada idle y ausencia de `.part`, e instaló sólo la app firmware en0x10000: **DSPoff685760B**, SHA256 `5A6FBDEBA0A37B5318EBDC56B319FE6816F288FFA78CA20E9666DC54372B1B44`. Esptool verificó hash y terminó exit0; log `firmware/build/spp-event-off-flash.log`. NVS, bootloader, tabla de particiones y APK intactos.

Monitor robusto ASCII con `backslashreplace` activo por600s, `firmware/build/spp-event-off-call-live.log`, proceso root34496; **COM6 reservado**. Estado de preparación: SPPconnected1, contadores0, SCO0, heap160124B. DSPoff con reparación de owner permanece instalado. **Prueba del usuario pendiente**; el despliegue y estado idle no certifican continuidad ni reducción de overflow.

### Prueba DSPoff event-wake: backpressure sostenido y EOS perdido

Log contemporáneo `firmware/build/spp-event-off-call-live.log`: SCO conectado uptime203475ms, desconectado239375ms (35.9s); SPP permanece connected1. **571680B entrada =267000B overflow (46.704%) +304680B completados**, offline0/failed0/errors0. SCO snapshot4334RX/4317correctos99.608%,4err/13none, callbackmáximo9078µs. DSP apagado.

| Uptime ms | Cola | Cong/flight | Pending age | CompletadosB |
|---:|---:|---|---:|---:|
|205865|24|1/0|480ms|24960|
|210885|24|1/0|560ms|65280|
|215905|24|1/0|420ms|94080|
|220925|16|1/0|110ms|143040|
|225945|24|1/0|420ms|180360|
|230965|12|1/0|90ms|229320|
|235985|10|1/0|70ms|272520|
|241005|0|0/0|0ms|304680|

En intervalos completos5s, entrega aproximada5.74–9.75kB/s frente a entrada≈16kB/s. Pending permanece504B/cursor0: espera a descongestión antes de emitir nuevo WRITE, no un header parcialmente reenviado. Las pausas70–560ms superan el presupuesto habitual180ms de cola, pero no alcanzan watchdog3s/10s. Al colgar239375ms aparece **`EOS queue full` explícito**; después drena en≈1.63s sin cerrar SPP. Estos snapshots demuestran backpressure/overflow, no su origen remoto/controller exacto ni duración de cada transición.

**Cero** comandos sniff/rechazos0x20/APPL32 en este log completo: el storm anterior no es condición necesaria, al igual que DSP. Event-wake elimina una latencia real, pero **no resuelve** pérdida sostenida; comparar46.70% con94.58% anterior no aísla causalidad porque condiciones/llamadas no son idénticas.

Android recibió304200B/634 paquetes y rechazó1 trama480B: no afirmar igualdad perfecta con304680B completados. Dos archivos suman553080B =304200B recibidos +248880B de relleno explícito (15.555s); sin call-end, motivos gap grande/EOS ausente. Perdidos133500samples, de los que9060samples/1.1325s no se rellenan al separar archivos. No se reproducen ni transcriben.

#### Opciones siguientes, todavía no implementadas

- **Batch mayor:** PCM480+24/30ms requiere16800B/s;960+24/60ms16400B/s, ahorro2.38% y mayor latencia. No cubre déficit sostenido6–10kB/s ni justifica aumentar buffer para ocultarlo.
- **QoS público acotado:** [esp_bt_gap_set_qos](https://docs.espressif.com/projects/esp-idf/en/v5.4/esp32/api-reference/bluetooth/esp_gap_bt.html) solicita poll ACL entre master/slave, unidades625µs; límites SDK6/40default/4096slots. Debe registrarse retorno y callback QoS completado/status/t_poll, no asumir éxito sólo por enqueue. SDK `bta_dm_qos.c` envía service_type NO_TRAFFIC, token_rate/peak_bandwidth0 y latency625*t_poll a HCI_QOS_SETUP: **no reserva ni garantiza ancho de banda16kB/s con SCO**. Un ensayo único puede discriminar scheduling, no promete reparación. `esp_spp_cfg_t.tx_buffer_size` es sólo VFS, no cambia MODE_CB usado.
- **Reducir demanda mediante IMA ADPCM:** codec4bit documentado por [Microsoft](https://learn.microsoft.com/en-us/previous-versions/windows/hardware/modem/ff543277%28v%3Dvs.85%29). Propuesta mono8k: bloque independiente240 muestras/30ms, predictor/index4B y≈120B de nibbles, más24B transporte ≈4.93kB/s. Es **compresión con pérdida**, no PCM original; requiere nueva identificación de codec/versión, count/offset en muestras, longitud estricta, predictor/index por bloque y comprobación de integridad; decoder Android con resync después de pérdidas/EOS, salida etiquetada como decodificada. DSP usa PCM fuente antes de codificar. Se debe validar error numérico e inteligibilidad/ASR posteriormente; no se garantiza calidad por reducción de tasa. Cambia firmware y app, necesita elección explícita del usuario; no implementado en este análisis.

No más cambios de colas/prioridades, filtros, SDK privado ni despliegues en esta comprobación. Transportar con menor demanda o elegir canal/hardware alternativo es distinto de demostrar el origen exacto de backpressure.

DSPon y DSPoff compilados con normalSPP/noWiFi; selftest Xtensa PASS; Bluetooth arranca y graba sin cambiar originales; llamada contestada muestra extracción sin drops/errores ni degradación del PCM/SCO. Sólo después decidir protocolo de características o ASR. No hay prueba de fraude ni detector entrenado en este incremento.
