# 14. Llamada real con CPU8: cobertura incompleta y latencia todavía excesiva

Fecha: 2026-10-04. El usuario confirmó que la otra persona leyó el guion literalmente
y que no percibió cortes audibles. Esta confirmación permite usar el texto previsto
como referencia descriptiva, pero no demuestra continuidad del flujo recibido por
la app. Se analizaron localmente matrices, manifiestos y métricas; no se publican
audio, hipótesis, identificadores ni nombres privados de captura.

## Qué se recibió y qué procesó ASR

La captura quedó dividida en dos épocas de recepción de la misma fuente:

- Primera: **855 frames registrados, 847 únicos**. Un paquete de ocho frames se
  repitió idéntico al final. Es duplicación, no pérdida hacia adelante. La época
  no recibió EOS y termina en un intervalo fuente de **8,47 segundos**.
- Posterior: **4772 frames**, incorporación tardía y EOS recibido/escrito. El
  intervalo fuente abarca aproximadamente **47,73 segundos**.
- Entre ambas faltan **105840 muestras a 8 kHz: 13,23 segundos** de fuente.

Los finales aceptados de Whisper cubren **847 + 2000 + 2772 = 5619 frames únicos**,
igualando los intervalos MEL efectivamente recibidos. Esto verifica cobertura de
las características disponibles, **no cobertura de toda la llamada**. No puede
recuperarse la información ausente mediante contexto o corrección de palabras.

El contador de discontinuidad del primer manifiesto refleja la repetición hacia
atrás. El hueco real hacia adelante está entre las dos épocas. La segunda captura
está marcada inicialmente parcial; ambas constan como incompletas. La fuente total
observada hasta EOS dura aproximadamente **69,43 segundos**, de los que se dispone
de **56,19 segundos de hops MEL únicos**, más las condiciones del frontend.

## Causa del reinicio: no establecida

Los registros muestran una interrupción/reincorporación del receptor, pero el
primer error de ciclo de vida ya no estaba en el histórico disponible. No se
atribuye la causa a CPU8, Bluetooth, el interlocutor ni una acción del usuario.
La primera interrupción ocurrió antes de reunir 1000 frames, es decir, antes del
primer disparo provisional normal de Whisper; esto limita explicaciones que la
atribuyan automáticamente a una inferencia concurrente.

Los contadores del tramo posterior registran cero descartes del framer SPP y no
fallos contados de cola/backend/disco VAD en ese alcance. **No prueban ausencia de
fallos durante el intervalo inicial**, cuyo registro causal falta. El usuario
confirmó que no cambió nada durante la lectura. Esta confirmación descarta cambios
manuales declarados, pero no identifica la causa técnica de la reconexión.

## Latencia en llamada: el requisito no se cumple

| Medida observada | Resultado |
|---|---:|
| Trabajos nativos | 6 |
| Trabajos con inferencia superior a 5 s | **5 de 6** |
| Mediana de inferencia | **6,337 s** |
| Máximo de inferencia | **13,283 s** |
| Primer resultado desde primer MEL recibido | **16,797 s** |
| Último resultado desde EOS recibido | **17,421 s** |

El primer resultado se mide desde MEL, **no desde la primera palabra hablada**.
La división de captura y el cierre temprano hacen que no sea un ensayo limpio de
latencia continua desde comienzo de voz. Los resultados no se sustituyen por los
tiempos favorables de reproducción sin llamada de la etapa anterior.

El último resultado se descompone aproximadamente en **0,141 s** hasta ensamblar
el final, **5,374 s** de cola y **11,907 s** de inferencia. Los relojes de cada
etapa se conservan: no atribuir toda la demora a dibujo de UI o solo a Whisper.

Un trabajo provisional obsoleto de 20 segundos fue correctamente **suprimido de
la publicación**, pero aun así consumió cómputo y terminó **5,514 s después de EOS**.
Suprimir texto viejo evita resultados incorrectos; no cancela el trabajo nativo
que ya estaba ejecutándose. Esta diferencia explica una oportunidad de mejora de
la planificación, pero la cancelación todavía **no está implementada ni validada**.

## Reconocimiento: resultado descriptivo, condicionado por la captura

La comparación estricta con la lectura confirmada dio **18 errores sobre 75
palabras: WER 24,0 %**. Es una sola llamada de desarrollo, no exactitud general ni
precisión de fraude. La captura incompleta dificulta comparar causalmente ese WER
con llamadas o reproducciones anteriores: una referencia correcta no restituye
los 13,23 segundos ausentes en el flujo.

No seleccionar una hipótesis favorable ni presentar una puntuación obtenida con
otra tokenización como si fuese esta medida. También deben evaluarse errores
decisivos de negación, destinatario, petición y códigos; WER agregado no basta.
Una salida «sin indicios» con esta cobertura no permite concluir legitimidad.

## VAD SHADOW: denominadores separados

Ambos escritores reiniciaron su generación local; archivo/época de proceso forma
parte de la identidad analítica. No unir únicamente por fuente y generación.

| Alcance | Fuente desconocida/no evaluada |
|---|---:|
| Primer intervalo propio, abierto | **2,5266 %** |
| Intervalo posterior propio hasta EOS | **1,5746 %** |
| Unión de ambas épocas respecto a toda la fuente hasta EOS | **20,4465 %** |

Primer intervalo: 1364 muestras de huecos explícitos y 348 finales no observadas.
Intervalo posterior: 5792 muestras de huecos explícitos y 220 de incorporación
tardía dentro de ese intervalo. El gran prefijo «late join» también incluye fuente
ya puntuada en la primera época; sumarlo sin considerar unión duplica incertidumbre.

El **20,4465 %** global está dominado por la interrupción entre épocas. **No es una
tasa de pérdida de paquetes VAD**. Los huecos explícitos incluyen muestras parciales
que no se pudieron evaluar después de una discontinuidad; su causa de transporte
o firmware requiere otros contadores. El anterior 24,19 % tuvo otro alcance y no
demuestra que CPU8 haya mejorado VAD. SHADOW no recorta MEL ni decide legitimidad.

## Estado y orden de trabajo siguiente

CPU8 continúa configurado. Esta evaluación no cambió APK, modelo ni firmware.
La última puerta de integración conocida sigue siendo **101 pruebas JVM sin
fallos ni errores**; no se reporta como una nueva ejecución de esta etapa.

Prioridad propuesta, aún **no implementada ni probada**:

1. Telemetría persistente y acotada del ciclo de vida, error de socket, generación
   y reincorporación, para localizar la primera interrupción sin perder el registro.
2. Contrato de reanudación de sesión que conserve y señalice huecos reales, sin
   mezclar épocas, inventar continuidad ni cerrar silenciosamente canales.
3. Evitar cómputo provisional obsoleto cuando ya existe un final que lo sustituye;
   estudiar cancelación cooperativa segura sin destruir el contexto nativo activo.
4. Solo después validar ventanas tempranas, con revisiones, precisión y cobertura.
   El disparo normal de 1000 frames, aproximadamente diez segundos, sigue intacto.

La entrega observable de UI elimina un sondeo añadido, pero no puede arreglar
estos problemas de captura, cola y cómputo. No se promete máximo de cinco segundos
ni mejora validada de detección a partir de esta llamada.

## Reproducción y publicación

Los recibos y código de integración permanecen locales. Esta documentación no
afirma que un clon limpio público reproduzca el APK y los experimentos actuales.
Las llamadas no se subieron a servicios externos. No hay cambio de implementación
en esta etapa que revertir; CPU8 mantiene su reversión explícita descrita en
[la etapa 13](13_optimizacion_asr_cpu_publicacion.md).
