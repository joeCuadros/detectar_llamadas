# 16. Reanudación conservada en llamada; congelamiento SPP aún sin causa de origen

Fecha: 2026-10-04. Se evaluó otra llamada con la integración de continuidad y
cancelación. Esta etapa es análisis, **sin nuevos cambios de código, instalación
ni ejecución de la puerta de pruebas**. La última puerta conocida sigue siendo
114 pruebas JVM sin fallos ni errores. No se declara cumplido el objetivo de cinco
segundos ni mejorada la precisión del detector de fraude.

## Cobertura de características y continuidad de identidad

El receptor aceptó **5975 frames MEL únicos**, cubiertos por **seis finales ASR
disjuntos**. Un paquete repetido añadió ocho frames al registro bruto, pero fue
rechazado para procesamiento: duplicación no equivale a fuente perdida.

Se detectaron tres huecos reales: **80 ms, 80 ms y 13,4575 s**, un total de
**13,6175 s** ausentes. El EOS de fuente corresponde a **73,3725 s**; el margen
centrado final de aproximadamente **5 ms** es normal y no se suma a los huecos.
Procesar todos los frames disponibles no convierte esta captura en llamada íntegra.

La telemetría muestra **un solo inicio de sesión**, dos épocas de socket y
generación ASR **1** conservada. La pausa de tres segundos no inventó EOS y la
reconexión no reinició la transcripción. Los prefijos reales anteriores a huecos
se conservaron como finales disjuntos, sin sintetizar características ni mezclar
contexto acústico de ambos lados. Esto valida el contrato de reanudación en esta
llamada; no recupera los segundos que nunca llegaron.

## Por qué Android cerró el socket y qué sigue desconocido

La secuencia registrada fue:

1. Los datos MEL dejaron de avanzar; a los tres segundos se señaló pausa/incompleto.
2. A los **12 segundos sin datos válidos**, el watchdog produjo cierre de socket.
3. Se aplicó backoff y se reconectó conservando identidad fuente.

Entre pausa y watchdog transcurrieron **8995 ms**, y entre watchdog y socket
reconectado **1339 ms**, medidos dentro del reloj de lifecycle.

El contador raw quedó fijo en **427313 bytes**. Dos muestras explícitas del diario
lo mantuvieron durante **5001 ms**; el mensaje posterior del watchdog conservó el
mismo contador. No es una situación en que el parser siguiera recibiendo muchos
bytes y descartándolos durante el congelamiento.

Antes hubo **509 bytes descartados por el framer** y dos pequeños huecos fuente.
Esos indicios justifican investigar integridad de transporte, pero no prueban que
causaran el posterior congelamiento sin bytes. **Se conoce la causa inmediata del
cierre en Android; el origen del bloqueo de flujo en firmware/radio permanece
desconocido**. No se atribuye automáticamente a CPU8 ni a acciones del usuario.

Los relojes absolutos del manifiesto y del diario de lifecycle tienen orígenes
distintos. El análisis utiliza intervalos relativos dentro de cada dominio, no
restas directas entre sus valores absolutos.

### Defecto fuente confirmado, no causa demostrada de esta llamada

La inspección de solo lectura encontró otra ruta problemática: la implementación
fijada de
[ESP-IDF 5.4.1](https://github.com/espressif/esp-idf/blob/v5.4.1/components/bt/host/bluedroid/btc/profile/std/spp/btc_spp.c)
puede notificar un fallo asíncrono SPP con **handle 0 y longitud −1**. El gate local
de envío ignora esa identidad de error; esa ruta no libera el envío pendiente y
puede dejarlo ocupado hasta la recuperación por timeout/watchdog.

El defecto está confirmado **en código**, no mediante telemetría UART de la llamada:
no se observó ese callback correlacionado con el congelamiento. No se atribuye aún
el stall real a esa ruta ni se libera a ciegas el flight actual ante un error sin
identidad. Podría pertenecer a una conexión anterior; tampoco hay garantía FIFO
demostrada para resolver esa ambigüedad. Primero se requieren instrumentación,
correlación segura por época y pruebas, antes de cambiar el manejo de error.

## Cancelación y planificación: mejora funcional, no deadline cumplido

Se registraron **nueve trabajos nativos**, uno de ellos provisional cancelado.
No se observaron fallos de cancelación. El retorno del trabajo cancelado ocurrió
**37,605 ms después de enviar el final que lo sustituía**, y la cola de ese final
fue **38,042 ms**. Son tiempos del flujo registrado, **no un timestamp capturado
del callback nativo de abort**; no se afirma una medida directa de latencia de ese
callback en la llamada.

Persistieron esperas de otros finales: aproximadamente **3,851 s, 5,656 s y
1,157 s** detrás de finales legítimos. Cancelar un provisional obsoleto no debe
cancelar esos finales ni sacrificar cobertura para reducir el contador de cola.

| Medida observada | Resultado |
|---|---:|
| Primer resultado desde primer MEL recibido | **14,946 s** |
| Último resultado desde EOS | **7,214 s** |
| Ensamblaje/dispatch del final desde EOS | 16,953 ms |
| Cola del último final | 6,874 ms |
| Inferencia del último final | **7189,926 ms** |

El primer resultado no se mide desde la primera palabra hablada. El último final
ya tiene muy poca cola, pero la inferencia sola supera cinco segundos. La
cancelación resuelve cómputo obsoleto, no el coste de todos los trabajos necesarios.
La primera solicitud normal sigue en 1000 frames, aproximadamente diez segundos;
no se introdujeron ventanas tempranas sin validar su calidad.

## VAD: no confundir ausencia de cobertura con pérdida de paquetes

La unión de ambas épocas evaluó **428604 muestras** sobre **586980** de fuente.
Quedaron **158376 muestras desconocidas/no evaluadas: 26,9815 %**. Este valor
incluye hueco de reincorporación y extremos no observados; **no es tasa de pérdida
de paquetes VAD**.

Separando intervalos propios:

- Primero: **10,7848 %** desconocido, incluyendo huecos explícitos y cola sin evaluar.
- Posterior: **6,2662 %** desconocido; comprende incorporación tardía local y un hueco.

El prefijo de incorporación tardía del segundo escritor incluye fuente ya evaluada
en la primera época: sumarlo sin unión duplicaría incertidumbre. El último score
EOS evaluó **60 muestras reales**; **196 muestras de padding** pertenecen únicamente
a la decisión del backend y no cuentan como cobertura recibida.

Los contadores observados de cola/backend VAD fueron cero en las épocas registradas.
Eso no equivale a cero descartes del firmware ni identifica la causa del flujo
ausente. VAD permanece SHADOW y no recorta MEL.

## Precisión y siguiente paso

**WER no calculado en esta etapa:** la confirmación de lectura literal continúa
pendiente. No se usa el guion previsto como verdad sin confirmación, ni se afirma
legitimidad a partir de una transcripción incompleta o de «sin indicios».

Trabajo siguiente propuesto, **no implementado ni probado por este informe**:

1. Instrumentar UART de forma acotada y correlacionar épocas fuente/socket, callbacks
   SCO, envío SPP, respuestas y congestión sin añadir I/O bloqueante al receptor.
2. Completar la correlación de la ruta de error asíncrono ya identificada en código
   y probar quién conserva el permiso de escritura pendiente antes de corregirlo.
   Un error ambiguo no autoriza a liberar un envío perteneciente a otra época;
   no asumir identidad de handle ni orden FIFO sin evidencia del contrato.
3. Repetir llamada para distinguir stall de publicación, transporte/radio y ruta
   de audio con evidencia simultánea; no asumir causa a partir de un único contador.
4. Con captura estable, volver a optimización ASR y ventanas tempranas; después
   comparar precisión de clasificación con transcripciones y cobertura verificadas.

No hubo actualización de firmware en esta etapa. Se mantienen base/es, contexto
completo, beam 5, CPU8, SHADOW y ausencia de bloqueo
automático. Los datos de llamada y recibos permanecen privados; código y artefactos
de integración siguen locales. La publicación documental no garantiza reproducción
del APK desde un clon limpio del repositorio público.
