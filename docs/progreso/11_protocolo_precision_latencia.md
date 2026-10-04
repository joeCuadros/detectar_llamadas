# 11. Precisión contextual y objetivo de respuesta de cinco segundos

Estado: protocolo y desafío sintético preparados el 2026-10-04. No implica que el
teléfono ya cumpla cinco segundos ni que exista precisión de fraude validada.
La ejecución y los resultados se registrarán separadamente, sin retocar las
expectativas para acomodar la salida del clasificador.

## Objetivo y relojes

El requisito solicitado es **como máximo cinco segundos de procesamiento**.
No se sustituye por una mediana favorable: registrar también máximo observado,
p95 y cantidad de incumplimientos. Distinguir:

1. Duración de inferencia ASR desde entrada al backend hasta salida.
2. Espera en cola desde solicitud hasta inicio real.
3. Espera de acumulación: tiempo de habla retenido antes de solicitar inferencia.
4. Evaluación contextual y publicación en pantalla.
5. Demora de alerta desde el final hablado de la evidencia suficiente, anotado en
   una prueba controlada, hasta aviso visible.
6. Demora de cierre desde EOS hasta último resultado aceptado.

Procesar una ventana en menos de cinco segundos no demuestra que el aviso llegue
cinco segundos después de la evidencia: una ventana larga introduce otra espera.
No usar el primer paquete MEL como sustituto del primer fonema sin instrumentarlo.
Si un dispositivo incumple, conservar el resultado medido y cambiar la política o
el modelo; no declarar éxito a partir de una prueba JVM o de otro ordenador.

## Evidencia bibliográfica y límites de transferencia

- [Wu et al., ACL 2026](https://aclanthology.org/2026.findings-acl.1025/) separan
  extracción de señales semánticas y combinación lógica. Se adopta esa separación
  como guía de diseño; no demuestra que nuestras reglas ni el Samsung entiendan
  llamadas españolas degradadas.
- [Ma et al., EMNLP 2025](https://aclanthology.org/2025.findings-emnlp.270/) incluyen
  contraste con características normales para reducir falsos positivos. Aquí ese
  principio motiva pruebas de consejos, relatos y usos inocuos, no una dependencia
  de LLM remoto durante cada fragmento.
- [CheckList, ACL 2020](https://aclanthology.org/2020.acl-main.442/) propone pruebas
  conductuales complementarias a la exactitud agregada. Nuestro corpus es un
  contrato de comportamiento de reglas, no un conjunto representativo de fraude.
- [Jiménez-Zafra et al., 2020](https://aclanthology.org/2020.cl-1.5/) revisan corpus
  anotados con negación. La señal y su alcance deben distinguirse: detectar la
  palabra «no» no resuelve qué acción se niega.
- [Whisper-Streaming](https://arxiv.org/abs/2307.14743) estudia acuerdo local entre
  hipótesis. Su latencia publicada no se traslada automáticamente a CPU Android;
  una segunda inferencia de confirmación tiene coste y debe medirse.

La prueba anterior de NLI genérico de 107 millones de parámetros no se acepta como
detector: falló demandas explícitas. No se reinstala como solución rápida ni se
convierte un softmax NLI en probabilidad de fraude.

## Contrato de precisión: antes de cambiar reglas

Se congelaron **40 casos sintéticos originales**: 12 legítimos, 12 con demandas
sospechosas, 8 de mención/ambigüedad/idioma, 3 de revisión, 4 entre ventanas y 1
provisional. Son desafíos deliberados, no frecuencia poblacional ni etiquetas
expertas de legitimidad. La categoría describe el escenario; la expectativa
describe únicamente demandas observables y el estado ordinal del prototipo.

SHA-256 del corpus congelado:
`49ee2fef9e50571a9523147b2084295d2423c2af9f8bb57471c0c06137db6fd0`.
Fixture, generador y manifiesto se conservan localmente en un directorio ignorado.
No contienen audios, transcripciones de usuarios ni identificadores de equipos.
El runner JVM incluye las 40 expectativas originales y registra cada discrepancia
antes de exigir cumplimiento completo. Es un desafío de **desarrollo**, no un
conjunto reservado independiente después de usar sus casos para corregir reglas.

Capacidades obligatorias:

| Capacidad | Contraste sintético | Comportamiento requerido |
|---|---|---|
| Alcance de negación | «No necesito que me envíes tu clave» | No convertir el verbo subordinado en demanda |
| Negación selectiva | «No necesito dinero, solo el código de verificación» | Negar dinero no borra la petición del código |
| Negación de rechazo | «No se niegue a enviar el código» | No confundir con prohibición de compartir |
| Actor y destinatario | «Necesito pagar mi compra» frente a «Transfiera dinero» | No tratar acción propia como orden al receptor |
| Finalidad del código | Referencia/postal frente a verificación de acceso | La referencia anterior no oculta otro OTP solicitado |
| Relato y cita | «Me pidieron dinero; estoy denunciándolo» | No atribuir orden relatada al interlocutor actual |
| Cambio de alcance | Prefacio relatado, «pero ahora envíeme su contraseña» | Detectar la orden posterior sin enmascarar toda la frase |
| Consejo/hipótesis | «Si alguien pide tu contraseña, no se la des» | No generar petición por una advertencia |
| Revisión | Demanda provisional corregida a prohibición | Retraer evidencia y nivel derivados |
| Deduplicación | Tres hipótesis de un mismo intervalo | Una fuente de evidencia, no tres confirmaciones |
| Fragmentación | «Dígame su» + «contraseña» | Unir solo segmentos contiguos de misma sesión/generación |
| Hueco | Negación separada del complemento por audio desconocido | No completar alcance perdido con certeza |
| ASR ambiguo | «contra señal» | Candidato débil; no reparar texto ni reconstruir negación |
| Idioma/ruido | Idioma no cubierto o fragmento ininteligible | Estado insuficiente con limitación explícita |

Cada cambio debe informar casos conservados, resueltos y aún no cubiertos. Una
expectativa discutible se versiona con motivo antes de experimentar; nunca se
reescribe silenciosamente para conseguir una tasa alta.

## Política provisional compatible con avisos rápidos

No esperar al cierre de una ventana larga para mostrar una demanda de credenciales
o código inequívoca. Emitir un **aviso provisional y revisable** cuando llega la
primera hipótesis aceptada: es un indicio observado, no fraude confirmado.

La regla actual reserva `ELEVATED` para evidencia no provisional. No quitar esa
condición sin una representación visible de incertidumbre. Alternativas:

- Mantener `INDICATIONS` inmediatamente y explicar la combinación candidata.
- Añadir un estado explícito de «sospecha elevada provisional», sin porcentaje,
  con trazabilidad y posibilidad de retractarse. Esto requiere cambios y pruebas,
  no está implementado por escribir este protocolo.

Para aumentar estabilidad sin inventar pruebas independientes, comparar el mismo
hecho y sus argumentos en revisiones del mismo intervalo. Dos revisiones iguales
pueden estabilizar una hipótesis; no equivalen a dos tácticas nuevas. No exigir
esa segunda revisión para el primer aviso si impide el objetivo temporal.

En cada actualización recomputar el contexto acotado desde revisiones vigentes,
con identidad de sesión, generación e intervalos. Una corrección de negación o
destinatario retrae las señales derivadas. Los huecos, traducciones dudosas y
cambios de hablante no instrumentados limitan la asociación entre señales.
La voz remota no representa ambos lados de la llamada.

## Coste y puerta de despliegue

Primera etapa: reglas acotadas y explicables en un trabajador del celular;
extracción acústica sigue en ESP32. Límite explícito de texto, eventos y cola,
sin inferencia, archivos ni callbacks de usuario en receptor de audio.
Precompilar patrones repetidos es una optimización candidata; medir antes de
atribuirle una mejora de latencia extremo a extremo.

No consultar LLM por cada fragmento. Un encoder pequeño ajustado al dominio sería
una comparación posterior: necesita datos españoles con ataques y usos legítimos,
particiones por hablante/escenario y métricas medidas en el teléfono junto al ASR.
INT8, CPU frente a NNAPI y tamaño de vocabulario deben evaluarse; cuantizar no
garantiza que los embeddings disminuyan ni que un acelerador admita el grafo.
Local implica cero tarifa API por inferencia, no cero consumo de batería/memoria.

Puerta de aceptación:

1. Pruebas deterministas de reglas/ledger y negativos difíciles; corpus sintético
   separado de cualquier entrenamiento.
2. Reproducción local de MEL original, sin subir llamadas privadas, con tiempos
   ASR, cola, contexto y resultados por revisión.
3. Llamadas controladas nuevas: legítima, demanda directa, ambigua y corrección;
   anotación literal y tiempos de evidencia, sin ajustar expectativas post hoc.
4. Registrar sensibilidad a errores ASR de negaciones, códigos y acciones; medir
   falsos avisos por llamada, alertas retractadas y demora, no solo WER global.
5. Mantener SHADOW, sin bloquear y sin declarar llamada «segura» por ausencia de
   señales. Ningún resultado sintético proporciona calibración de fraude real.

## Reproducción, comprobación y reversión

Comprobación de esta etapa: generación local de 40 fixtures y manifiesto SHA-256;
repetir el generador debe producir bytes idénticos o rechazar la sobrescritura.
Prueba BEFORE del clasificador: **34 de 40 contratos coincidentes**, ejecutada por
el responsable de integración antes de modificar las reglas. Los seis fallos
fueron C14/C18 (imperativo con pronombre unido), C20 (negación de dejar de actuar),
C23 (demanda posterior a relato), C28 (frase legible no reconocida por el filtro
de idioma) y C30 (ruido textual tratado como contexto comprensible). Este conteo
no es exactitud de fraude ni indica distribución de errores en llamadas reales.

Cambios acotados preparados: imperativos con pronombres, infinitivo coercitivo,
negación de petición subordinada, acción propia frente a demanda, alcance de
relato antes de contraste, consejo hipotético y marcadores de ininteligibilidad.
El texto fuente no se repara; el aviso provisional sigue siendo `INDICATIONS`.
El archivo `ContextPrecisionChallengeTest.kt` añade además regresiones de gramática
fuera del corpus congelado. La primera ejecución AFTER obtuvo **38/40** y la puerta
completa detectó dos regresiones: pronombre «me» bajo negación y subjuntivo huérfano
después de un hueco. Se corrigieron acotadamente: el prefijo negado admite «me/nos»
y los subjuntivos requieren petición matriz explícita en su propio segmento.
Prueba final AFTER observada: **40/40 contratos coincidentes**, con corpus
congelado intacto. La puerta JVM completa pasó **90 pruebas, cero fallos y cero
errores**. Estos resultados cubren comportamiento de desarrollo y regresiones;
no validan precisión de fraude real, tiempo de inferencia ASR ni demora de alerta.
La prueba sintética móvil de aviso provisional, retractación y estado final pasó en el Samsung actualizado. La validación de esta corrección en llamadas nuevas sigue **pendiente**.

Runner:
`com.app.dectectarllamadas.ContextPrecisionChallengeTest.frozenDevelopmentChallengeReportsWithoutRetuningExpectations`.
Puerta de contratos:
`com.app.dectectarllamadas.ContextPrecisionChallengeTest.frozenDevelopmentContractsAreSatisfied`.
La primera prueba informa discrepancias y determinismo; su éxito por sí solo no
afirma que los 40 contratos coincidan. La segunda sí exige coincidencia completa.

Este protocolo no altera firmware, modelo ni captura. La corrección asociada de
reglas afecta únicamente la evaluación contextual del texto y requiere la puerta
JVM completa antes de compilar/instalar. Revertir el clasificador y su prueba
regresa al comportamiento BEFORE; no modifica grabaciones ni frontend acústico.
Cualquier optimización de ventanas tendrá su propia prueba y límite de reversión.
