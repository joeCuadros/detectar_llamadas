# 31 — Gramática corregida, portabilidad y coste

Fecha: 2026-10-05. Trabajo local, documentación pública curada. No equivale a publicar la implementación completa ni garantiza reproducción desde un clon limpio.

## Fallos observados y correcciones

El replay real del lote revisado descubrió omisiones que las pruebas anteriores no detectaban: conjugaciones y peticiones indirectas, relatos, entrada propia de credenciales, canal chat/portal, control remoto y separación entre “no consultes” y una petición posterior. Se corrigieron las estructuras generales, no se añadieron excepciones por ID o frase completa.

Ahora distingue entrada propia de divulgación; código postal de autenticación; factura de dinero genérico; negación de dinero de una solicitud posterior de código. La finalidad subordinada con “yo controle” no cambia el actor de la instrucción principal. Los canales/finalidades siguen declarados, no verificados. Referencias pronominales se enlazan únicamente con antecedente adyacente e inequívoco; no se reconstruye un ASR roto.

## La puerta Android encontró un fallo real

Java del PC necesitó límites Unicode para verbos con acento final. La primera solución `(?U)` pasó 196 pruebas JVM pero falló en Samsung: `PatternSyntaxException`. La extracción asíncrona correctamente se abstuvo, ocultando el detalle detrás de insuficiencia; se añadió extracción directa al smoke para exponer el traceback. La [documentación Android](https://developer.android.com/reference/java/util/regex/Pattern) confirma que `UNICODE_CHARACTER_CLASS` no está soportado allí.

Se sustituyó por límites explícitos de letras, marcas, números y guion bajo, compatibles con Java/ICU, sin modificar texto ni offsets. Se añadieron controles Android de negación con acento, pago de tercero y spans UTF-16 después de emoji.

## Regresión de rendimiento y corrección medida

El primer fix portátil pasó cinco pruebas Android, pero compilaba repetidamente los patrones: **p50 648,451 ms, p95 651,317 ms** para una cláusula corta. No se ocultó esa regresión.

Se añadió una cache compartida, sincronizada y acotada a 128 **patrones constantes**; no almacena transcripciones como claves, hechos ni resultados. Matchers se crean por llamada. Tests de concurrencia y textos variables verifican predicciones idénticas y ausencia de crecimiento por entradas. Los doce replays antes/después de la cache son idénticos.

Samsung, mismo workload sintético en reposo, treinta muestras tras cinco calentamientos:

- Cache caliente: p50 **1,518 ms**, p95 **2,789 ms**.
- Primera extracción de ese test, incluyendo constructor: **890,038 ms**. No se garantiza proceso realmente frío ni máximo de inicialización.

No son mediciones de Whisper/HFP concurrentes, interfaz renderizada, batería ni latencia desde el habla. El objetivo ASR de 7–8 s sigue sin ser una garantía total.

## Entrega verificada y límites

**200 pruebas JVM correctas, ninguna omitida; cinco pruebas Android correctas.** APK actualizado conservando datos, sin llamada ni `.part`, mediante `install -r`; hash `7a345d3cd91f7e528c383065abdfb0324eb50a323ba104adb0837758b642ea06`. Whisper verificado sin cambios; firmware sin flash.

La gramática agrupa todavía PIN/contraseña, no resuelve plenamente entidades distintas de terceros ni objetos múltiples. Frases no reconocidas pueden permanecer como observaciones ordinarias: eso no acredita comprensión ni legitimidad. Las correcciones se hicieron sobre desarrollo conocido, no demostraron generalización a llamadas nuevas.

La política de evaluación, el clasificador anterior y las alertas automáticas no se cambiaron. Todo continúa SHADOW. Pendientes: nueva llamada concurrente con referencia, coste sostenido y corpus independiente más amplio; no se da por completa la validación de los cinco pasos.
