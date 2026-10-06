# Validación técnica: HFP → PCM → SPP → Android

Fecha: 2026-10-02. Investigación de fuentes primarias; no especificación SDD ni garantía de calidad en hardware. No se subieron ni transcribieron grabaciones.

## Evidencia local y alcance

Las pruebas coordinadas del proyecto muestran aproximadamente **99.45% de paquetes SCO correctos sin inicializar Wi-Fi**, frente a aproximadamente **30% con Wi-Fi activo**. En PCM guardado, la conversación conservó cerca de **77% de ceros** y el patrón 30 ms de señal / 67.5–75 ms de hueco, incluso cuando MIN_MODEM redujo los gaps UDP a 1.65 s. Es evidencia fuerte de degradación upstream asociada a coexistencia; no prueba que cualquier transporte Bluetooth alternativo sea estable.

Para aislar esa causa, el firmware SPP no debe inicializar Wi-Fi, netif, escaneo, reconexión ni sockets UDP. Apagar el hotspot mientras el ESP32 sigue buscando redes **no** equivale a desactivar su Wi-Fi. La documentación oficial explica que los módulos comparten RF y se arbitran temporalmente. [Espressif, fuente v5.4.1 de coexistencia](https://raw.githubusercontent.com/espressif/esp-idf/v5.4.1/docs/en/api-guides/coexist.rst).

## Qué validan las referencias

| Referencia oficial | Uso y licencia verificada |
|---|---|
| [ESP-IDF v5.4.1 SPP acceptor](https://github.com/espressif/esp-idf/tree/v5.4.1/examples/bluetooth/bluedroid/classic_bt/bt_spp_acceptor) | Servidor SPP autenticado y eventos de conexión. Su [main.c](https://raw.githubusercontent.com/espressif/esp-idf/v5.4.1/examples/bluetooth/bluedroid/classic_bt/bt_spp_acceptor/main/main.c) declara **Unlicense OR CC0-1.0**. |
| [ESP-IDF v5.4.1 SPP initiator](https://github.com/espressif/esp-idf/tree/v5.4.1/examples/bluetooth/bluedroid/classic_bt/bt_spp_initiator) | Su [main.c](https://raw.githubusercontent.com/espressif/esp-idf/v5.4.1/examples/bluetooth/bluedroid/classic_bt/bt_spp_initiator/main/main.c) demuestra escritura parcial, offsets y congestión; **Unlicense OR CC0-1.0**. |
| [ESP-IDF v5.4.1 HFP HF](https://github.com/espressif/esp-idf/tree/v5.4.1/examples/bluetooth/bluedroid/classic_bt/hfp_hf) | [README](https://raw.githubusercontent.com/espressif/esp-idf/v5.4.1/examples/bluetooth/bluedroid/classic_bt/hfp_hf/README.md): HFP hacia smartphone, HCI/PCM y CVSD/mSBC. No es ejemplo HFP+SPP combinado. |

El [repositorio ESP-IDF](https://github.com/espressif/esp-idf) tiene [licencia raíz Apache-2.0](https://raw.githubusercontent.com/espressif/esp-idf/v5.4.1/LICENSE); no sustituye licencias particulares de archivos. Se usan estos ejemplos como referencias, sin nuevas dependencias ni copia indiscriminada. No se encontró un ejemplo primario verificado que demuestre **esta misma combinación HFP+SPP, mismo teléfono y audio continuo**. No se presentan repositorios A2DP, BLE o forks no verificados como prueba equivalente.

La combinación es técnicamente plausible, no una promesa: SCO reserva slots; ACL puede operar en los restantes, incluso con el mismo peer. SPP añade tráfico ACL y retransmisiones que pueden causar congestión o competir con SCO. La capacidad real depende de paquetes síncronos negociados, controlador y teléfono. [Bluetooth SIG, Baseband §4.3–4.4](https://www.bluetooth.com/wp-content/uploads/Files/Specification/HTML/Core-61/out/en/br-edr-controller/baseband-specification.html).

## Contratos que la implementación debe respetar

**ESP32:** inicializar una única instancia de controlador/Bluedroid, registrar HFP y SPP, mantener callbacks cortos y delegar transporte a un consumidor acotado. HFP recibe audio mediante callback únicamente con Voice Over HCI. [HFP API v5.4.1](https://docs.espressif.com/projects/esp-idf/en/v5.4.1/esp32/api-reference/bluetooth/esp_hf_client.html).

En modo SPP callback, `ESP_OK` al llamar `esp_spp_write` no demuestra recepción en Android. Esperar `ESP_SPP_WRITE_EVT`; si `cong=true`, reanudar sólo tras `ESP_SPP_CONG_EVT` con `cong=false`. Validar status, handle y generación de conexión. No enviar dos escrituras simultáneas ni usar callbacks antiguos para liberar una conexión nueva. [SPP API v5.4.1](https://docs.espressif.com/projects/esp-idf/en/v5.4.1/esp32/api-reference/bluetooth/esp_spp.html).

**Escritura parcial:** avanzar exactamente `write.len` y reenviar el resto de la misma trama antes de otra; no descartar ni repetir sus bytes ya enviados. El ejemplo initiator documenta ese caso. Mantener la trama inmutable y su offset hasta completion, fallo definitivo o cierre. La [implementación BTC v5.4.1](https://raw.githubusercontent.com/espressif/esp-idf/v5.4.1/components/bt/host/bluedroid/btc/profile/std/spp/btc_spp.c) copia los bytes al encolar: conservar el buffer hasta completion es una política segura para parciales/reintentos, **no** una afirmación de que esta versión retenga el puntero original.

**Android:** seleccionar un dispositivo ya emparejado y conectar en IO con `createRfcommSocketToServiceRecord`, UUID estándar **00001101-0000-1000-8000-00805F9B34FB**; SDP obtiene el canal sin reflexión ni canal fijo. El socket seguro autentica y cifra. [BluetoothDevice API](https://developer.android.com/reference/android/bluetooth/BluetoothDevice#createRfcommSocketToServiceRecord(java.util.UUID)).

Solicitar `BLUETOOTH_CONNECT` en runtime API 31+; el flujo bonded-only no necesita discovery/SCAN. No llamar `cancelDiscovery()` sin `BLUETOOTH_SCAN`: aunque las guías recomiendan cancelar discovery, esa operación tiene permiso propio. Si otro proceso está descubriendo, advertir y reintentar con backoff en vez de provocar `SecurityException`. [Permisos](https://developer.android.com/develop/connectivity/bluetooth/bt-permissions), [cancelDiscovery API](https://developer.android.com/reference/kotlin/android/bluetooth/BluetoothAdapter.html#canceldiscovery).

Para target API 34+, declarar servicio `connectedDevice`, permiso `FOREGROUND_SERVICE_CONNECTED_DEVICE`, permiso general FGS y obtener CONNECT antes de iniciar. Lanzarlo desde acción visible del usuario, sin eludir restricciones de inicio en background. [Tipos FGS](https://developer.android.com/develop/background-work/services/fgs/service-types#connected-device).

RFCOMM es un stream: una lectura puede traer fragmento de cabecera, payload parcial o varias tramas. Acumular bytes y validar magic, versión, longitud máxima, PCM par, sesión, secuencia y sample offset antes de guardar; limitar memoria y rechazar entradas inválidas. `read` no garantiza llenar el buffer. Para interrumpir IO, cerrar el socket; no depender sólo de flag/cancelación del thread. [InputStream](https://developer.android.com/reference/java/io/InputStream#read(byte[],int,int)), [BluetoothSocket](https://developer.android.com/reference/android/bluetooth/BluetoothSocket).

## Presupuesto y verificación experimental

Estos cálculos son del proyecto, no un benchmark prometido: PCM mono 8 kHz × 16 bits requiere **16,000 B/s**. Tramas 480 B cada 30 ms más cabecera 24 B requieren **16,800 B/s** de payload RFCOMM (~134.4 kbit/s), además de overhead Bluetooth. Debe sostenerse **durante SCO**, no sólo con la llamada desconectada. Si se habilita mSBC/16 kHz, recalcular tasa y comunicarla explícitamente; no reproducir 16 kHz como 8 kHz.

Un buffer PCM de 16 KiB cubre aproximadamente 1.024 s; no resuelve congestión indefinida. Definir presupuesto de cola y antigüedad, contabilizar overflow/stale y conservar offsets reales cuando se descarta. Evitar espera, sockets, allocación pesada, detector de características o logs por muestra en el callback HFP. El futuro detector pertenece al consumidor y debe tener su propio presupuesto; ASR/LLM siguen fuera de este cambio.

Al colgar, vaciar la cola de la sesión y la trama parcial, enviar EOS con offset final **después del último PCM**, esperar completions pendientes y finalizar el archivo en Android. EOS cierra una sesión, no el canal RFCOMM: la siguiente llamada puede usarlo. Reservar una ruta para el marcador de fin para que una cola llena no lo pierda. Watchdog acotado para cola/write/congestión, y timeout Android para sesión sin EOS aun si el `InputStream.read()` sigue bloqueado; reportar archivo incompleto, no inventar cola entregada. Un timeout que simplemente borre la cola destruiría el tail.

Validar llamadas entrantes/salientes y dos llamadas seguidas, desconexión/reconexión SPP y cierre de app. Registrar contadores independientes: SCO correcto/no recibido/erróneo, muestras y ceros originales, cola descartada, latencia de write, congestión, tramas recibidas/rechazadas, gaps insertados y EOS/offset final. Comparar contenido activo, sin confundir setup/tone/silencio conversacional con pérdidas. Aceptar el cambio únicamente cuando la prueba real preserve continuidad y tail; documentación, compilación y perfiles soportados no certifican ese resultado.

## Resultado experimental SPP BASIC: primera llamada guardada

Prueba local del 2026-10-02, publicada a las **14:59:33.168, America/Lima**, por `call-end`. El archivo `Llamada_993792972914404421.pcm` contiene **725,160 B = 362,580 muestras = 45.3225 s**, PCM16LE mono 8 kHz. SHA-256: `1f424cbd1ec477bedf703e8e56306fb0af726c6e6f676a851b678f5c6d36633e`. Se conservaron las 15 grabaciones anteriores; ahora hay 16 PCM y no quedaron archivos `.part` visibles.

El contador SCO registró **5,689 correctos / 5,715 = 99.545%**, 26 sin recepción y 0 erróneos/lost/discarded. Callback máximo **8.472 ms**, muy inferior a los gaps cercanos a 100 ms previos. SPP permaneció conectado; una congestión momentánea se recuperó. Al terminar: cola 0, in-flight 0, fallos 0 y offline 0. No se observó cierre SPP ni watchdog en los logs de esta prueba.

La contabilidad cierra: **725,160 B capturados − 2,520 B descartados en cola = 722,640 B completados**, iguales a los 722,640 B PCM recibidos por Android en 1,506 tramas. Android insertó 1,260 muestras faltantes: **157.5 ms** (gaps de 960 y 300 muestras), obteniendo los **725,160 B finales**. El descarte fue **0.3475%** del PCM capturado. La publicación por EOS/call-end y esta igualdad verifican el cierre de la línea temporal observada, no recepción perfecta de todas las muestras.

| Ventana / criterio | Ceros exactos |
|---|---:|
| Archivo entero, 45.3225 s | 58.267% |
| Conversación 13–29 s | 28.277% |
| Esa ventana, sólo bloques de 30 ms con pico ≥400 | **2.229%** |
| Baseline SCOFIX 12–26 s, mismo criterio de bloques activos | **43.741%** |
| Baseline MIN_MODEM 12–26 s, mismo criterio | **41.605%** |
| Señal sostenida 40–43 s, ventana completa | **1.971%** |
| Señal sostenida 40–43 s, bloques activos | **0.632%** |

El setup termina aproximadamente en 12.65 s según el evento `CALL_IN_PROGRESS`; el clip incluye 7.225 s iniciales casi exactamente cero, señal de establecimiento alrededor de 10 s y pausas posteriores. Por eso el porcentaje global de ceros no mide por sí solo degradación. **En la ventana de llamada contestada no aparecen las repetidas ráfagas exactas de 240 muestras ni los huecos exactos de 540/600 muestras** que dominaban las pruebas anteriores. El antiguo chopping periódico 30 ms / 67.5–75 ms no se observa en esta captura. Pico 13,347, DC −0.682 y 0 muestras saturadas: no hay evidencia de clipping.

Conclusión acotada: **mejora objetiva importante de continuidad en una llamada de aproximadamente 45 s**, con pérdida pequeña identificada y rellenada explícitamente, frente al audio previo periódicamente mutilado. Los ceros restantes son compatibles con setup, pausas y bajo nivel; no se atribuye cada uno a silencio genuino sin escuchar. No se evaluaron inteligibilidad subjetiva, exactitud ASR, dos llamadas seguidas, llamadas entrantes ni estabilidad prolongada.

Artefactos privados locales: `firmware/build/spp-quality-call2/metrics.json`, `comparison.json`, `android.log` y `Llamada_993792972914404421.wav`. El WAV sólo añade cabecera 8 kHz / mono / PCM16: **no corta, filtra, normaliza ni modifica las muestras**. No se reprodujo, transcribió ni subió audio durante el diagnóstico.

## Resultado de implementación y despliegue

- Firmware SPP normal compilado e instalado en COM6: 685,088 bytes; SHA-256 `AD6076805B73E00271A2F98D64A07CD6A0714C56B826AAA630B9196A83B1371E`.
- Arranque verificado: consumidor de audio en core 1, `NORMAL SPP`, Wi-Fi sin inicializar; sin panic observado.
- APK actualizado mediante `install -r`, sin desinstalar. SHA-256 instalado verificado: `F8464DD27B54FEF5A2F581F9E233B94FDE3223F61A4E7CD8672EDB6DC65276BE`.
- 19 pruebas Android sin fallos y pruebas C de helpers de transporte correctas. Son pruebas unitarias, no sustituyen una llamada simultánea HFP+SPP.
- Se conservaron los nombres y tamaños de las 15 grabaciones originales (3,276,360 bytes); no había archivos `.part` ni llamada activa al desplegar.
- Cierre sin EOS conserva audio y registra motivo incompleto; EOS puede perderse si la cola está llena, con finalización por timeout como fallback. No se afirma entrega íntegra en esa condición.
- Pendiente: conceder permiso de dispositivos cercanos desde la app y realizar llamadas contestadas para medir SCO, congestión SPP, pérdidas y continuidad del PCM. No se inició captura, llamada ni reproducción durante el despliegue.
- Revisión receipt-driven: `disabled/unmanaged`; no se ejecutaron actores de revisión ni se fabricó aprobación.

## Prueba real 1: RF recuperado, canal SPP bloqueado durante SCO

- Retención del ESP32 tras llamada: SCO RX 3,266; correctos 3,171 (**97.09%**), no recibidos95, err/lost0. Mejora frente a~30% con Wi-Fi, pero no prueba entrega al móvil.
- PCM origen440,520 B =391,080 B descartados sin canal +45,120 B overflow de cola +3,840 B completados localmente (8 tramas de480 B) +480 B fallidos. Un flight terminó por watchdog. Los WRITE_EVT locales no certifican recepción remota.
- Android: cero tramas PCM, cero PCM bytes/rechazos/bytes descartados. Heartbeats funcionaron antes/después de la llamada; watchdog5s cerró SPP14:33:35 tras abrir HFP14:33:28. Los canales DLCI4(SPP) y DLCI2(HFP) compartían LCID74.
- No se creó nuevo audio; se conservaron las15 grabaciones originales.
- [API oficial v5.4.1](https://docs.espressif.com/projects/esp-idf/en/v5.4.1/esp32/api-reference/bluetooth/esp_spp.html) advierte que enable_l2cap_ertm afecta toda configuración L2CAP de RFCOMM. El código local rfc_l2cap_if.c usa esa opción global, no sólo SPP.
- Próximo ensayo controlado: **ERTM=false (modo BASIC)**, sin modificar codec, colas ni watchdogs. Añadir conteo Android de bytes wire/control y estado firmware del flight. Hipótesis de incompatibilidad/flujo compartido, **no causa confirmada ni calidad resuelta**; medir nuevamente HFP+SPP durante llamada.

### Estado al cerrar la comprobación
El ensayo básico (ERTM=false y telemetría de bytes/control) está compilado y pasa 20 pruebas Android y pruebas C, pero NO está instalado aún. ADB ya no detecta el teléfono e3f30312; COM6 sigue disponible. Se pospone el despliegue para comprobar primero llamada inactiva y ausencia de grabaciones parciales al reconectar. La mejora de SCO no certifica entrega PCM ni calidad de la grabación; la primera prueba SPP produjo cero grabaciones nuevas.

## Auditoría de cierre de canales y tolerancia de pausa

- `CALL_IN_PROGRESS`, `CONNECTING` redundante y `CONNECTED` duplicado no cierran RFCOMM ni reinician la sesión SCO activa. `SCO DISCONNECTED` termina sesión con EOS; EOS cierra el archivo Android, **no** el socket SPP. La siguiente llamada reutiliza el canal.
- Cierres legítimos conservados: Stop usuario/destrucción del servicio, EOF/I/O real, callback CLOSE SDK, peer distinto (privacidad), error/longitud inválida de WRITE y error de enqueue; no se añade permiso para consultar el estado de llamada del móvil.
- Primera prueba: hay un stall firmware contabilizado y timeout Android14:33:35; sin serial durante la llamada no puede demostrarse cuál inició primero el cierre. No atribuir orden exacto usando sólo contadores retenidos.
- Ajuste bounded: firmware avisa a3s, retiene **la misma** trama y cursor, cierra tras10s sin progreso WRITE positivo; sólo bytes efectivamente completados reinician ese deadline. Congestión no lo prolonga. Android avisa a5s sin wire válido y cierra a12s; PCM1.5s sigue finalizando archivo incompleto independientemente del canal y de heartbeats.
- Regresiones: límites exactos, pausa recuperada, vencimiento finito, wrap de uptime, SCO duplicado/colgar/segunda llamada sin cerrar gateSPP, EOS y dos archivos aislados usando mismo receptor/canal.
- Esto aumenta resiliencia ante pausa transitoria, **no crea ancho de banda ACL** ni garantiza que Android mantenga la conexión. El ensayo incluye BASIC y tolerancia bounded; su resultado no puede probar causalidad exclusiva de ERTM.
