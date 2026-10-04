# 15. Continuidad MEL, finales preservados y cancelación cooperativa ASR

Fecha: 2026-10-04. Integración local compilada: **114 pruebas JVM sin fallos ni
errores**, APK y APK de instrumentación construidos correctamente. APK instalado
y pruebas nativas/reproducciones locales en teléfono verificadas.
Esta etapa no garantiza cinco segundos de procesamiento ni precisión de fraude.

## Defectos confirmados frente a causa todavía desconocida

La prueba de llamada anterior registró un hueco fuente de **13,23 segundos**.
Su causa inicial sigue **desconocida**: faltaba el primer registro causal y no
corresponde atribuirlo a CPU8, Bluetooth, inferencia ni una acción manual.

La inspección sí confirmó dos defectos independientes del receptor:

1. Tras tres segundos sin datos MEL, se ejecutaba `close(true)` en el assembler.
   Ese cierre marcaba definitivamente cerrada la sesión para recepción: aunque siguieran
   llegando heartbeats y el socket continuara vivo, paquetes posteriores de la
   misma fuente eran rechazados.
2. El assembler se recreaba por cada socket. Una reconexión de transporte podía
   producir un nuevo evento de inicio para la misma fuente y reiniciar contexto
   de sesión/transcripción, perdiendo la continuidad entre épocas.

Corregir estos defectos no demuestra que fueran la causa inicial del hueco
observado. La telemetría añadida busca obtener esa evidencia en otra llamada.

## Pausa y reanudación sin inventar una llamada nueva

El assembler ahora vive durante la generación propietaria del receptor, no durante
un solo socket. Mantiene identidad fuente, offset esperado, duplicados rechazados
y sesiones retiradas a través de reconexiones.

Una pausa de tres segundos o interrupción de socket:

- Finaliza el prefijo real acumulado **una sola vez**, como intervalo disjunto.
- Señala cobertura incompleta y un límite de continuidad incierta.
- **No inventa EOS**, no reinicia identidad y permite que la misma fuente reanude.
- No agrega silencio, frames MEL ni muestras ficticias para rellenar una pausa.

El límite incierto de pausa es un intervalo de longitud cero en el offset conocido,
no una afirmación de que faltaron muestras. Cuando una reincorporación trae un
offset posterior, se registra el hueco real mediante sus límites fuente. Las
ventanas anteriores y posteriores permanecen acústicamente separadas.

El cierre definitivo sigue correspondiendo a EOS válido, cambio efectivo de fuente
o parada del receptor. La tolerancia del frontend centrado alrededor de EOS se
conserva; no se etiqueta su pequeño margen normal como una pérdida grande.
Heartbeats y watchdog de **12 segundos** siguen manteniendo sus funciones originales.
Un timeout MEL de tres segundos por sí solo no cierra el canal Bluetooth.

## No perder finales al señalar un hueco

Antes, una discontinuidad podía vaciar el prefijo real y aumentar generación ASR,
invalidando finales aún pendientes. Ahora un hueco dentro de la misma fuente,
incluido un hueco antes de EOS, conserva el prefijo mediante un final y emite
`Incomplete` con límites del intervalo desconocido. No invalida los finales previos.

El contexto recibe esos límites y no debe unir hechos atravesando el intervalo
desconocido. La fuente textual no se repara; se conserva incertidumbre explícita.
Una nueva sesión real mantiene la invalidación correspondiente: esta corrección
no autoriza mezclar llamadas ni reaceptar paquetes de sesiones retiradas.

La prueba de separación acústica ahora exige conservar 3000 frames anteriores al
hueco y un frame posterior, en dos finales disjuntos. Comprueba matrices normalizadas
exactas y offsets de ambos lados; no se relajó para aceptar mezcla de contexto.

## Cancelar cómputo provisional obsoleto, no solo ocultar su texto

La etapa anterior suprimía resultados provisionales obsoletos al publicarlos, pero
la inferencia nativa podía continuar consumiendo CPU y retrasar el final. Se añadió
cancelación cooperativa usando el mecanismo de abort de whisper.cpp **1.7.6**.

El contrato utiliza identificadores de trabajo monotónicos y un watermark atómico:

- Solicitar cancelación no espera el mutex de inferencia ni cierra el modelo activo.
- Una cancelación que llega antes del inicio también alcanza el trabajo obsoleto.
- Un provisional sustituido puede abortarse; los **finales aceptados permanecen
  protegidos** y su orden/cobertura no se reemplaza por una salida parcial.
- Un trabajo abortado no publica texto parcial como transcripción válida.
- La recuperación reutilizando el contexto nativo requiere prueba explícita;
  compilar el callback no demuestra por sí solo recuperación correcta.

No se confunde supresión de publicación con cancelación efectiva. Los tiempos y
contadores de cancelación deberán distinguir solicitud, abort observado, resultado
rechazado y continuidad del siguiente trabajo.

## Diario privado de ciclo de vida

Un trabajador dedicado persiste metadatos privados: tiempo monotónico y de pared,
época de socket/receptor, tipo de evento, clase de excepción, identidad fuente,
offset conocido/esperado y contadores periódicos. **No almacena voz, texto personal,
direcciones de equipos ni mensajes arbitrarios de excepción**.

El receptor solo encola: no realiza I/O de archivo por paquete. Límites:

- Cola: **128 registros**.
- Archivo: **2 MiB** como máximo.
- Directorio: **64 archivos** de esta telemetría; se preservan los existentes.
- Descartes por cola/cap y errores de disco son explícitos; una falla de diagnóstico
  no rompe el receptor ni autoriza a declarar que hubo cero fallos de transporte.

La cuota es una política acotada de conservación, no una promesa de registro
ilimitado. Los controles periódicos permiten revisar si la telemetría dejó de
registrar por límite o error; no deben ocultarse para presentar captura íntegra.

## Validación y límites

Puerta de integración local observada: **114 pruebas JVM, cero fallos y cero errores**.
Incluye pausa/reanudación, duplicados/sesiones retiradas, EOS real, huecos fuente,
prefijos preservados y comportamiento acotado del diario, junto a las regresiones
ASR/contextuales existentes.

**Validación móvil observada:** APK instalado conservando datos; hash del APK
instalado igual al archivo local y hash del modelo base sin cambios. Pasaron las
tres pruebas nativas de cancelación. Se observó el callback de abort real del
backend fijado y un trabajo posterior, con ID 11, completó sobre el mismo handle
después de abortar el trabajo anterior.

Solicitar cancelación tardó **0 ms** en el ensayo, pero la solicitud no es el abort:
desde solicitud hasta retorno transcurrieron **3337 ms** en la ejecución más
reciente; una anterior midió **3067 ms**. Son pruebas sintéticas sin llamada.
No se declara cancelación instantánea ni cumplimiento de cinco segundos.

La ruta productiva cancelable reprodujo tres tramos de MEL original, con un
calentamiento y tres ejecuciones medidas por tramo. Las **nueve salidas crudas
coincidieron 9/9** con la reproducción productiva CPU8 previa al cambio, emparejadas
por tramo e índice de repetición. **No significa que las tres repeticiones de cada
tramo fueran iguales entre sí**: la variabilidad previa por índice se conserva.
La comparación no publica texto de la llamada ni selecciona la mejor repetición.

En esta reproducción sin llamada, el máximo observado fue **5972,343 ms** y
**tres de nueve inferencias superaron cinco segundos**. No se atribuye una mejora
temporal causal a cancelación a partir de estos ensayos sin trabajo obsoleto real
en competencia. La llamada concurrente y la recurrencia del hueco siguen pendientes.

Whisper base/es, contexto completo, beam 5 y perfil CPU8 permanecen sin cambios
de calidad/modelo en esta etapa. El primer disparo normal continúa en **1000 frames,
aproximadamente diez segundos**. Ventanas más tempranas siguen pendientes hasta
validar continuidad y planificación; esta corrección no se vende como reconocimiento
más preciso ni cumplimiento del máximo de cinco segundos.

Después de validar cancelación/recuperación, se requiere otra llamada controlada
con diario persistente: comprobar ausencia de huecos, resultados parciales/finales,
cola y demora de alerta bajo captura HFP/SPP y VAD concurrentes. El detector sigue
en SHADOW, sin bloqueo automático ni porcentaje de fraude calibrado.

## Publicación y reversión

Esta publicación es **documentación curada**. Código, APK, pruebas y recibos actuales
siguen locales; un clon limpio público no se presenta como reproducción del estado
integrado. No se publican las llamadas ni se suben a servicios externos. El modo de
review permanece deshabilitado; no se fabrica una aprobación de revisión.

Se conservó privadamente el APK anterior para una reversión mediante instalación
`-r`, sin desinstalar ni borrar modelos o grabaciones. Esa reversión restaura
ambos comportamientos anteriores, incluidas sus limitaciones de continuidad.
No existe un interruptor de configuración para desactivar únicamente esta
cancelación; aislar los cambios exige una compilación específica. Cualquier
instalación o reinicio requiere ausencia de llamada activa y de archivos parciales.
