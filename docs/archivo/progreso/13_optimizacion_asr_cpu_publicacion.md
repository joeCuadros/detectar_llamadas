# 13. Optimización parcial de CPU ASR y publicación observable

Fecha: 2026-10-04. Estado de esta etapa: perfil de ocho hilos configurado en el
Samsung, APK instalado verificado y reproducción por la ruta JNI productiva
completada. La validación durante una llamada concurrente sigue pendiente.
No se declara cumplido el máximo de cinco segundos.

## Alcance y comparación

Se reutilizó localmente la matriz MEL original de una llamada de desarrollo con
lectura confirmada: 5712 frames, repartidos en tres tramos finales disjuntos
0–2000, 2000–4000 y 4000–5712. La evaluación de texto concatena los tres tramos del
mismo índice de repetición frente a una referencia privada de 75 palabras.
No son tres llamadas nuevas ni un conjunto reservado para generalización.

La exploración añadió **21 ensayos segmento/configuración**: nueve de pesos originales
y cuantizados, seis de decoder y seis de hilos CPU. Son **63 inferencias medidas
y 21 calentamientos, 84 invocaciones nuevas**. La confirmación por la ruta productiva
añadió tres ensayos con nueve inferencias medidas y tres calentamientos: total de
esta etapa **24 ensayos, 72 inferencias medidas, 24 calentamientos, 96 invocaciones**.
El registro acumulativo contiene
también ensayos anteriores; no se cuentan otra vez como evidencia de esta etapa.
Cada configuración tiene tres repeticiones medidas. Orden no aleatorizado,
temperatura no controlada y teléfono sin llamada activa. Las mediciones son
duraciones nativas; excluyen adquisición, espera en cola y renderizado de UI.

## Perfil aplicado: ocho hilos, misma arquitectura y decodificación

El candidato conserva Whisper base multilingüe, pesos originales, entrada MEL80,
contexto acústico completo y beam 5. Solo cambia la cantidad de hilos de cuatro a
ocho, mediante perfil explícito para el Samsung; no es una nueva preferencia
universal para cualquier teléfono.

| Tramo | Máximo con 4 hilos | Máximo con 8 hilos |
|---|---:|---:|
| Primer tramo final | 3,848 s | 2,837 s |
| Tramo final intermedio | 7,278 s | **6,031 s** |
| Cola final | 5,889 s | 4,855 s |

La suma de las nueve inferencias medidas bajó de **49,917 s a 40,511 s**, reducción
de **18,84 %** en esta comparación. No es un promedio de demoras de usuario ni una
medida extremo a extremo. El tramo intermedio sigue incumpliendo cinco segundos.

### Confirmación mediante ruta JNI productiva

Tras instalar el APK y configurar el perfil, se repitieron los mismos tres tramos
con un calentamiento y tres inferencias medidas por tramo, esta vez mediante el
camino de inferencia que utiliza la app, no únicamente el benchmark avanzado.

| Tramo | Mediana productiva, 8 hilos | Máximo productivo, 8 hilos |
|---|---:|---:|
| Primer tramo final | 3,546 s | **4,890 s** |
| Tramo final intermedio | 6,272 s | **6,288 s** |
| Cola final | 4,805 s | **5,179 s** |

Las nueve inferencias productivas sumaron **44,563 s**, frente a **49,917 s** del
control de cuatro hilos: reducción observada de **10,73 %**. Esta es la confirmación
más relevante del perfil aplicado; no presentar el 18,84 % del benchmark como una
mejora universal o como el resultado productivo. Las condiciones de ejecución no
permiten atribuir por completo las diferencias entre ambas series a un factor.

También hubo retrocesos que se conservan: máximo inicial productivo **4,890 s**,
frente a **3,848 s** del control; cola **5,179 s**, superior a cinco segundos. El
tramo intermedio también incumple. No hay garantía de deadline.

Las **nueve transcripciones crudas** coincidieron con las nueve del control de
cuatro hilos, comparadas por tramo e índice de repetición. Eso es más específico
que igualar WER: en estos ensayos no apareció una diferencia textual por aumentar
hilos. No garantiza identidad en otras llamadas, carga concurrente o hardware.
Las nueve salidas de la confirmación JNI productiva también coincidieron con el
control; no se escogió solamente una repetición favorable.
El WER estricto de la llamada concatenada mantiene el rango **24,0–33,3 %**, con
media **28,0 %**. Por tanto, la optimización de CPU no corrige los errores ASR.

## Candidatos no seleccionados

- **Base Q5_1 y Q8_0**: pesos cuantizados mantienen la arquitectura y el contrato
  MEL, pero no ofrecieron mejora conjunta suficiente en este dispositivo. Q5_1
  llegó a 9,095 s en el tramo intermedio; Q8_0 a 7,296 s. No se selecciona
  cuantización suponiendo que menos bytes impliquen inferencia más rápida.
- **Beam 3, contexto completo**: media WER estricta **29,78 %**, frente a **28,0 %**
  del control, y máximo del tramo intermedio 6,517 s. No se prioriza una reducción
  parcial del coste a cambio de deteriorar el reconocimiento sin cumplir tiempo.
- **Greedy, contexto completo**: WER **36,0 %** en las tres repeticiones de llamada
  concatenada; máximo observado 5,088 s. Rechazado en esta comparación.
- **Seis hilos**: mismo texto del control, pero una repetición intermedia llegó a
  **9,974 s**. Conservar el valor atípico es obligatorio; no elegir solo la mediana.

Las decisiones son locales a este experimento de desarrollo, no rankings generales
de Whisper. Los modelos alternativos no sustituyen silenciosamente los pesos
originales. Los ensayos anteriores de tiny, contexto reducido y Flash Attention
están descritos en [la etapa 12](12_medicion_latencia_samsung.md).

## Eliminar la demora adicional de publicación

Antes, el HomeViewModel leía transcripción y evaluación contextual en un sondeo
cada 1500 ms, después de listar archivos. Esa espera visible era independiente
de la inferencia. Ahora recibe **StateFlow** de snapshots conflados y de solo
lectura, con collectors en Main despachado, no `Main.immediate`.

El sondeo de 1500 ms se conserva exclusivamente para archivos y estado del servicio;
no se acelera un bucle ni se añade trabajo al receptor. Los collectors pertenecen
al `viewModelScope` y se cancelan cuando termina el ViewModel. Publicación mantiene
guardas de propietario, para que un trabajador viejo/cerrado no reemplace estado
nuevo, y no introduce callbacks de usuario bajo locks de captura/native.

La puerta inicial de publicación pasó **94 pruebas, cero fallos y cero errores**;
la integración posterior del perfil pasó **101 pruebas, cero fallos y cero errores**.
Una prueba
instrumental sintética en Samsung midió **0,921 ms** inicialmente y **2,261 ms** al repetirla en el APK final, desde publicación hasta
recepción en collector Main. **No midió dibujo Compose, inferencia Whisper ni una
alerta en llamada real**. El resultado confirma entrega sin sondeo en ese ensayo,
no una garantía del tiempo visible en todas las condiciones.

## Límites y siguiente validación

La primera solicitud ASR sigue esperando **1000 frames, aproximadamente diez
segundos** de adquisición. Ni ocho hilos ni StateFlow eliminan esa espera.
El objetivo de alerta de cinco segundos exige además segmentación temprana
validada, preservación de cola y revisiones sin duplicación. No se activan ventanas
más cortas sin probar su calidad y estabilidad.

Falta medir el perfil con captura HFP/SPP, VAD y procesamiento contextual
simultáneos: temperatura, consumo, pérdida de muestras, cola y demora desde
evidencia hablada. Los ocho hilos pueden competir con otras tareas; una mejora
en teléfono sin llamada no prueba seguridad del perfil concurrente.

El detector mantiene SHADOW, avisos revisables y ningún bloqueo automático.
No convertir evidencia textual corrupta en porcentaje de fraude ni interpretar
ausencia de indicios como legitimidad verificada.

## Publicación, reproducción y reversión

El código y los recibos de esta integración continúan **locales**; esta publicación
documental no implica que un clon limpio del repositorio reproduzca el APK medido.
No se publican grabaciones, hipótesis privadas, identificadores ni rutas de captura.
Los recibos locales conservan hashes de modelos/matrices, configuración y tiempos.

El perfil de ocho hilos quedó configurado en el almacenamiento privado de la app.
Las guardas nativas rechazaron configuraciones productivas de cero/nueve hilos
antes de buscar un handle; la prueba de perfil confirmó ocho hilos solicitados y
efectivos, contexto completo de 1500 pasos y beam 5. El hash del APK instalado se
verificó contra el archivo local, y la reproducción JNI productiva completó los
tres tramos con sus repeticiones, conforme a las métricas separadas de arriba.
El hash del modelo base permaneció idéntico antes/después de la integración.

Reversión explícita: establecer `profile=base-cpu-4` en
`files/asr-runtime.properties` del almacenamiento privado y reiniciar el trabajador
o la app **sin llamada activa**. No borrar/reemplazar pesos base ni datos de llamadas.
La optimización de publicación se revierte separadamente; no es parte del decoder.
