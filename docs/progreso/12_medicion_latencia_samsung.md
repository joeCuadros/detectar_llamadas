# 12. Medición de latencia ASR en Samsung y puerta de calidad

Fecha: 2026-10-04. Informe público sin hipótesis de llamadas, identificadores de
dispositivos, rutas privadas ni archivos de captura. Las pruebas y sus recibos se
mantienen localmente. Estado: mediciones de desarrollo completadas; **no se activa
un cambio de ASR para producción**, porque los candidatos rápidos no pasaron la
puerta conjunta de precisión y tiempo.

## Requisito y método

El objetivo solicitado es un máximo de cinco segundos de procesamiento. Se midió
Whisper nativo en el Samsung A71, con matriz MEL original recibida del ESP32, sin
reconstruir el audio ni cambiar el contrato del frontend. El dispositivo estaba
sin llamada activa. Cada configuración tuvo un calentamiento y tres ejecuciones
medidas. Se verificaron 23 ensayos segmento/configuración: **69 inferencias
medidas y 23 calentamientos, 92 invocaciones** en total. Son muestras pequeñas:
el p95 reportado corresponde al máximo observado,
no una estimación fiable del percentil poblacional.

Se compararon hilos CPU, beam de decodificación, contexto acústico interno y una
ruta experimental Flash Attention. Reducir contexto interno es distinto de acortar
la ventana de adquisición: cambia el trabajo del encoder, pero puede afectar las
palabras reconocidas. No confundir un parámetro experimental con un cambio seguro.

Los tiempos siguientes excluyen acumulación de habla, colas, transporte, contexto
semántico y actualización visual; tampoco prueban contención simultánea con captura
o VAD. Orden de ensayos no aleatorizado y temperatura no controlada. No garantizan
latencia en vivo ni cumplimiento permanente del requisito.

## Base: resultados observados

Valores en segundos. Cada fila corresponde a tres repeticiones de un segmento;
segmentos de igual duración pueden necesitar trabajo de decodificación diferente.

| Segmento / configuración | Mediana | Máximo observado | ¿Las tres inferencias < 5 s? |
|---|---:|---:|---|
| Breve, ~3 s, contexto completo, 4 hilos, beam 5 | 4,070 | 4,137 | Sí |
| Breve, ~3 s, contexto reducido, 4 hilos, beam 5 | 0,662 | 0,695 | Sí |
| ~8 s, contexto completo, 4 hilos, beam 5 | 4,819 | 4,936 | Sí |
| ~8 s, contexto reducido, 4 hilos, beam 5 | 1,679 | 1,755 | Sí |
| Ventana larga A, contexto completo, 4 hilos, beam 5 | 3,835 | 3,845 | Sí |
| Ventana larga B, contexto completo, 4 hilos, beam 5 | 7,228 | 7,270 | **No** |
| Cola final, contexto completo, 4 hilos, beam 5 | 5,791 | 5,978 | **No** |
| Ventana larga B, contexto reducido, 4 hilos, beam 5 | 5,358 | 5,463 | **No** |
| Ventana larga B, contexto reducido, 4 hilos, beam 3 | 4,514 | 4,701 | Sí |
| Ventana larga B, contexto reducido, 2 hilos, beam 5 | 6,472 | 6,498 | **No** |

Contexto reducido efectivo del experimento: 214 pasos del encoder para segmento
breve, 464 para ~8 s, 1064 para ventana larga y 920 para cola. El contexto completo
usa el tamaño nativo del modelo. Esos parámetros describen el experimento, no un
perfil de producción aprobado.

La ruta Flash Attention CPU empeoró los tres segmentos largos probados: máximos
de 9,472, 13,783 y 11,962 segundos. No se selecciona por su nombre ni por resultados
de otro hardware; aquí no ayuda al objetivo. En la llamada concatenada comparada,
su WER estricto varió entre 21,3 y 33,3 %. No se escoge una ejecución favorable:
la ruta incumple velocidad incluso si una hipótesis aislada mejora WER.

## Precisión: no seleccionar solamente por velocidad

Se puntuó una llamada de desarrollo con lectura confirmada, concatenando tres
tramos finales disjuntos: frames 0–2000, 2000–4000 y 4000–5712. Cada comparación
reúne las salidas del mismo índice de repetición; no son tres llamadas nuevas.
La referencia y las hipótesis permanecen privadas; la comparación usa las mismas
75 palabras de referencia y normalización estricta. Los rangos son las tres
repeticiones de la llamada concatenada, no promedio de llamadas ni resultado reservado.

| Configuración comparada sobre llamada concatenada | Rango WER estricto |
|---|---:|
| Base, contexto completo, 4 hilos, beam 5 | 24,0–33,3 % |
| Base, contexto reducido, 2 hilos, beam 5 | 25,3–34,7 % |
| Base, contexto reducido, 4 hilos, beam 3 | **34,7–41,3 %** |

El perfil reducido de 4 hilos y beam 3 fue más rápido en la ventana larga B,
pero deterioró el reconocimiento de la llamada concatenada en esta comparación. No se instala como mejora
global. El perfil reducido de 2 hilos y beam 5 tampoco cumple cinco segundos en
esa ventana. Estas observaciones no bastan para elegir un ganador general ni para
atribuir el cambio a un solo parámetro: hilos y beam varían conjuntamente en esa
comparación. La variabilidad entre repeticiones se conserva, no se selecciona la
mejor hipótesis para presentar una mejora.

### Tiny multilingüe: rápido, pero rechazado por reconocimiento

Se probó tiny sobre el mismo MEL original, contexto completo, beam 5 y cuatro
hilos, sin cambiar el frontend. Máximos de las tres repeticiones por segmento:
**1,709 s** para ventana larga A, **3,926 s** para ventana larga B y **3,158 s**
para cola final. Todas esas inferencias medidas quedaron debajo de cinco segundos.

Sin embargo, su WER estricto en la llamada concatenada comparable fue **62,7–69,3 %**, frente
a **24,0–33,3 %** de base. Tiny se **rechaza** pese a su velocidad: no se instala
un modelo que pierde tanto contenido para cumplir únicamente el cronómetro.
Esta evaluación sigue limitada a una llamada de desarrollo y no es un benchmark
general de tiny frente a base.

WER no resume errores decisivos para seguridad. Se requieren controles específicos
de negaciones, destinatario, demanda y finalidad del código, además de WER. Una
palabra más plausible por contexto no autoriza a reconstruir una negación perdida
ni a inventar dígitos. La cobertura íntegra de MEL tampoco demuestra texto correcto.

## Contexto: mejora separada del ASR

La actualización de reglas contextuales fue instalada tras **90 pruebas JVM sin
fallos ni errores**, y el desafío sintético congelado alcanzó **40/40 contratos**.
Se corrigieron alcance de negación, formas con pronombres y atribución de demandas;
los detalles y resultados intermedios están en
[el protocolo de precisión](11_protocolo_precision_latencia.md).

Es una puerta de desarrollo, no exactitud validada de fraude real. El detector
sigue en SHADOW: no bloquea ni presenta porcentajes de fraude. Un indicio puede
mostrarse provisionalmente y retractarse con nuevas revisiones. Esa mejora no
reduce por sí misma la demora del ASR ni cambia la política de captura.

## Decisión y próximos pasos

1. **No declarar cumplimiento de cinco segundos**: el perfil actual supera el
   límite en ventanas largas, aun sin llamada simultánea.
2. No instalar el candidato rápido si pierde calidad decisiva. Mantener el perfil
   actual hasta una comparación conjunta de calidad y tiempo.
3. Tiny con contexto completo y Flash Attention CPU se rechazaron en esta
   evaluación. Se conserva base con beam 5 y contexto completo; **no cumple
   todavía el objetivo temporal**. No atribuir mejora a un candidato descartado.
4. La primera solicitud actual sigue esperando 1000 frames (~10 s de adquisición).
   No se alteró a ciegas: tiempos rápidos de una inferencia aislada no prueban una
   alerta en cinco segundos. La segmentación temprana requiere pruebas de límites,
   revisiones y calidad, sin perder cola ni duplicar evidencia.
5. Después de seleccionar candidatos, medir llamadas nuevas y carga concurrente,
   incluir máximos/incumplimientos y retractaciones de avisos, no solo mediana.

## Verificación y reversión

Los recibos locales preservan configuración, calentamiento, repeticiones, tiempos
y hashes de entrada. El scoring conserva los conteos y errores estrictos de las
repeticiones comparadas. Este documento publica solo métricas agregadas y límites.

En el Samsung pasó además la prueba instrumental sintética de reglas, reemplazo
y retractación con el APK final instalado. Esa comprobación no es una llamada
real y no valida precisión del clasificador ni latencia ASR en vivo.

No se cambió el perfil ASR de producción ni el firmware a partir de estas
mediciones. Revertir este informe no altera datos, modelos ni dispositivos; una
eventual selección de perfil tendrá su propia puerta de pruebas y reversión.
