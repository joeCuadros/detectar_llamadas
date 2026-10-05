# 17. Telemetría acotada para identificar bloqueos SPP

Fecha: 2026-10-04. Este avance incorpora diagnóstico de transporte; **no declara resuelto el bloqueo observado durante una llamada**.

## Objetivo y límites

Identificar dónde se detiene el envío Bluetooth cuando el audio fuente continúa avanzando: solicitud de envío, resultado inmediato, callback WRITE, congestión o cierre. La causa de la pausa real de aproximadamente 13,46 segundos aún no ha sido observada con esta telemetría UART; queda pendiente una prueba durante llamada.

El usuario acepta aproximadamente 7–8 segundos de procesamiento ASR. Esa tolerancia no constituye un máximo medido ni garantizado de latencia extremo a extremo, ni autoriza demorar indefinidamente el transporte. Este documento no presenta resultados de detección de fraude.

## Qué se implementó

- Registro numérico de SUBMIT, RESULT, WRITE, CONG, OPEN, CLOSE, aviso y timeout: tiempo, secuencia local observada, epoch de conexión, estado del gate, tamaño/cursor de trama pendiente, edad, offset de fuente y estado SCO. No registra audio, transcripciones, teléfonos ni direcciones Bluetooth.
- Almacenamiento fijo de **12 eventos críticos y 8 muestras normales**. La extracción prioriza críticos; al saturarse conserva los primeros y contabiliza descartes explícitamente. El primer evento crítico queda retenido para diagnóstico: **no implica que sea la causa raíz**.
- Todos los eventos incrementan contadores; SUBMIT/RESULT/WRITE rutinarios se muestrean al primero y cada 128 eventos. OPEN/CLOSE/CONG se registran dentro del límite de almacenamiento. Errores, resultados ignorados, progreso parcial y timeouts reciben tratamiento crítico según el evento.
- Cada 5 segundos se publican contadores agregados y estado actual: modo de trama, fuente, cola de origen, gate, cursor y edad. Sin trama pendiente, la metadata se limpia a cero.
- El logging UART nuevo pertenece a una tarea separada, en core 1 y de baja prioridad. Los productores solo copian metadata acotada bajo el lock existente: **sin IO UART dentro del lock ni logging nuevo desde los callbacks**.
- La tarea se crea después de inicializar Bluetooth para preservar sus asignaciones grandes de memoria contigua. Los eventos tempranos pueden guardarse en almacenamiento estático, sin allocation adicional. Si falla la creación de la tarea, se deshabilita la captura y se informa; el transporte permanece sin cambios.

## Seguridad de interpretación

`observed_seq` identifica el estado local observado; **no correlaciona de manera demostrada un callback anónimo con una solicitud concreta**. La API fijada puede notificar errores WRITE sin un handle atribuible. Esos errores ahora quedan visibles y contabilizados, pero continúan diferidos: no se libera ciegamente la flight actual ni se avanza su cursor.

El caso ambiguo sigue sin una corrección causal validada. No se presupone orden FIFO entre todas las rutas de callbacks ni se asocia un resultado tardío de una conexión anterior con una nueva. No cambiaron el gate, el retry de la misma cola parcial, el watchdog, el protocolo de características ni los modelos ASR.

## Validación realizada por el operador

1. **Host:** dos ejecutables MSVC, compilados con `/std:c11 /W4 /WX`, pasaron: telemetría SPP y audio flow. Cubren almacenamiento acotado, prioridad, retención del primer crítico, saturación y preservación de la flight ante errores anónimos, además de los contratos existentes del flujo.
2. **Firmware:** build ESP-IDF 5.4.1 exitoso. Binario de aplicación de **742 064 bytes**, con aproximadamente **53 % libre** en su partición.
3. **Despliegue:** escritura exclusivamente de la aplicación en `0x10000` sobre ESP32; esptool confirmó verificación de hash. **NVS, bootloader y tabla de particiones permanecieron intactos.**
4. **UART en reposo:** captura de 30,04 segundos y 10 761 bytes, límite de 2 MiB, sin error de captura. Los contadores SUBMIT/RESULT/WRITE alcanzaron 85; no se observaron errores anónimos, WRITE ignorados, descartes de telemetría, avisos ni timeouts.
5. **Recursos en reposo:** heap observado de 87 372 y posteriormente 87 272 bytes; bloque libre mayor de 86 016 bytes. High-water marks observados: DSP 5 728 bytes y VAD 2 524 bytes. **No representan una medición de stack de la nueva tarea de telemetría durante llamada.**

La prueba fue en reposo, **sin llamada y con SCO = 0**. Verifica compilación, despliegue y funcionamiento inicial del diagnóstico; no prueba simultaneidad bajo carga, integridad completa de captura ni desaparición del bloqueo.

## Próxima comprobación

Realizar una llamada consentida conservando la telemetría UART acotada y alinear sus tiempos con el diario del receptor. Identificar el primer evento relevante, evolución de fuente/colas y último progreso WRITE; distinguir error anónimo, congestión, ausencia de callback y cierre/reconexión. Mantener el watchdog finito: no ampliarlo para ocultar la pausa.

## Privacidad y estado de entrega

Trabajo sobre el checkout local, no sobre un clon limpio. El modo de revisión permanece **disabled/unmanaged**; no se fabrica una aprobación de revisión. Los respaldos privados se conservan. Este informe evita rutas privadas, hashes identificadores, MAC y datos de llamadas; no se subió audio ni contenido de conversaciones.
