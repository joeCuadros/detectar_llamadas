# 01 — Captura de audio y transporte concurrente

> Alcance de publicación: este hito documenta cambios y pruebas ejecutados en el workspace de desarrollo. La implementación y los fixtures privados pueden no estar publicados en estos commits; los comandos requieren el código y entorno correspondientes, no se certifica reproducción desde un clon limpio.


## Problema y decisión

Las primeras capturas presentaban silencios, ruido y cortes periódicos. Se separaron adquisición SCO, cola, transporte, persistencia y reproducción para no confundir silencio de establecimiento con pérdida de conversación.

El camino elegido fue **ESP32 clásico HFP + SPP/RFCOMM hacia el mismo teléfono**, con Wi-Fi sin inicializar. Apagar el hotspot no desactiva un firmware que sigue escaneando/reconectando Wi-Fi. En los ensayos locales, SCO correcto pasó de aproximadamente 30 % con Wi-Fi activo a aproximadamente 99,45 % sin inicializarlo; es evidencia de esas condiciones, no garantía universal de coexistencia.

## Implementación y contratos

- Callback HFP corto: entrega a colas acotadas; sin FFT, inferencia, disco ni espera de red.
- Trabajo de procesamiento/transporte fuera del callback, con consumidor y tareas en core 1.
- Stream versionado con identidad de sesión, secuencia/offset de muestras y validación de longitud.
- Una escritura SPP en vuelo; avanzar sólo bytes confirmados, conservar el resto en escrituras parciales y respetar congestión.
- Sesión y peer protegidos: callbacks antiguos no liberan una conexión nueva ni envían audio a otro teléfono.
- EOS ordenado después del último bloque; finaliza archivo/sesión, **no** el socket RFCOMM.
- Pausas temporales no se interpretan inmediatamente como cierre. Deadlines finitos y contadores de pérdidas/incompletitud, sin ocultar huecos.

Componentes: `firmware/main/firmware.c`, colas/helpers de transporte y receptor/persistencia en `aplicativo/app/src/main/java/com/app/dectectarllamadas/`.

## Evidencia histórica

Una prueba SPP BASIC produjo 45,3225 s de línea temporal PCM: 99,545 % de SCO correcto, 157,5 ms de huecos contabilizados y 0,3475 % de bytes descartados en cola. La contabilidad de fuente, entregado y relleno cerró; no fue una captura sin pérdidas.

Pruebas posteriores mostraron backpressure aun con DSP apagado: entrega aproximada 5,74–9,75 kB/s frente a entrada PCM cercana a 16 kB/s, overflow y EOS perdido por cola llena. Esto descartó atribuir toda degradación al DSP y motivó reducir demanda transportando características. Aumentar buffers no crea capacidad sostenida.

La configuración BASIC y ajustes de tolerancia se probaron juntos; no se afirma causalidad exclusiva de ERTM. Un completion local de escritura no demuestra recepción Android.

## Reproducción y aceptación

Compilar firmware y APK; emparejar y comenzar servicio antes de una llamada consentida. Registrar durante llamada y colgado: SCO, muestras fuente, overflow/offline, escritura parcial/congestión, paquetes recibidos, offsets, EOS y motivo de cierre. Ensayar entrante, saliente, dos llamadas seguidas y reconexión. No usar ceros globales como única métrica: incluir establecimiento, voz activa y pausas por separado.

Rollback: mantener firmware/APK previos y restaurar sólo una pareja compatible sin borrar NVS ni grabaciones. Nunca flashear con llamada o archivo parcial activo. La ruta inicial de uplink HFP es silencio; añadir altavoz/micrófono físico y grabar ambos participantes requiere trabajo específico.

Fuentes primarias: [HFP ESP-IDF 5.4.1](https://docs.espressif.com/projects/esp-idf/en/v5.4.1/esp32/api-reference/bluetooth/esp_hf_client.html), [SPP](https://docs.espressif.com/projects/esp-idf/en/v5.4.1/esp32/api-reference/bluetooth/esp_spp.html), [BluetoothSocket Android](https://developer.android.com/reference/android/bluetooth/BluetoothSocket).
