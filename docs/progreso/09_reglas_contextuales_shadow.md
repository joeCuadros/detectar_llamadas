# 09 — Primera evaluación contextual local: reglas SHADOW

## Estado y alcance

Se implementa una **línea base determinista experimental**, no un modelo entrenado,
LLM, porcentaje de fraude ni sistema de bloqueo. El código de implementación permanece
en el árbol de trabajo local; las publicaciones previas de documentación no implican
que GitHub contenga todavía toda la implementación ni que un clon limpio reproduzca
el APK instalado.

El ESP32 sigue extrayendo características acústicas; el celular evalúa el texto
aceptado por el trabajador ASR. No se modifica firmware, modelo Whisper ni audio para
esta etapa. No se suben llamadas ni transcripciones a servicios externos.

## Secuencia aplicada

1. El trabajador contextual recibe eventos tipados de sesión/generación y revisiones
   de rangos de audio. No obtiene evidencias leyendo archivos `.txt` o la pantalla.
2. El ledger conserva únicamente revisiones activas: la hipótesis de 10/20/30 segundos
   de un mismo rango reemplaza a la anterior, no aporta tres votos independientes.
3. El trabajador recomputa las reglas sobre ese estado acotado. Una corrección que
   elimina una petición también retira la evidencia correspondiente.
4. Un estado publicado de solo lectura usa un token por instancia. Un trabajador
   anterior, cerrado o tardío no puede sobrescribir una instancia nueva.
5. La interfaz muestra **experimental / SHADOW / no confirma fraude**, motivos y
   limitaciones. Su refresco visual no dispara inferencia.

## Qué identifica y qué no

- Peticiones explícitas de credenciales, dinero o códigos, con acción y objeto.
- Urgencia/amenaza, secreto/presión e identidad declarada no verificada como señales
  adicionales. No se valida que el interlocutor pertenezca realmente a una entidad.
- Negación local al verbo/objeto y señales de apoyo; una negación de dinero no borra
  una petición posterior de código, incluso en la misma cláusula. `No es fraude,
  dígame su contraseña` no recibe una exención por la negación introductoria.
  Las citas se enmascaran solo para la búsqueda; consejos/discurso referido se
  excluyen dentro de su oración, no toda la historia. Una petición posterior no citada
  sigue siendo evaluable. Las señales negadas (`no soy del banco`, `no es urgente`)
  no elevan el nivel.
- Los infinitivos descriptivos (`para enviar dinero uso la aplicación`) no son una
  petición dirigida. Los infinitivos requieren un prefijo de obligación/petición
  acotado. Son reglas limitadas de gramática española, no un analizador semántico general.
- Un código de referencia/producto/postal no se equipara automáticamente a OTP.
- Las palabras aisladas no prueban fraude. Un fragmento como `contra señal` únicamente
  puede aparecer como candidato débil: **el texto original nunca se reescribe**.
- Se permite contexto entre un máximo de tres revisiones contiguas y 1800 caracteres;
  los huecos y cambios de generación impiden unir revisiones.
- No identifica robocalls a partir de texto o VAD. No ofrece probabilidades calibradas,
  notificaciones automáticas ni bloqueo.

Niveles: **información insuficiente**, **sin indicios observados**, **indicios** y
**sospecha elevada**. Este último exige una petición explícita y dos señales adicionales
finales del mismo contexto acotado. Las hipótesis provisionales no producen nivel
elevado. La ausencia de indicios nunca significa “llamada segura”. Un contexto abierto,
idioma no cubierto o cobertura incompleta mantiene incertidumbre explícita. Las fallas
del trabajador, desbordamiento/truncamiento y cierre dejan estado no evaluable.

## Pruebas y reproducción

Archivos principales:

- `aplicativo/app/src/main/java/com/app/dectectarllamadas/context/ContextRuleClassifier.kt`
- `aplicativo/app/src/main/java/com/app/dectectarllamadas/context/ContextLedger.kt`
- `aplicativo/app/src/test/java/com/app/dectectarllamadas/ContextRuleClassifierTest.kt`
- `aplicativo/app/src/androidTest/java/com/app/dectectarllamadas/context/ContextRulesSmokeTest.kt`
- `aplicativo/app/src/main/java/com/app/dectectarllamadas/ui/screen/home/`

```powershell
cd aplicativo
./gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest
```

La instrumentación `ContextRulesSmokeTest` no usa micrófono, llamadas, red, VAD ni
Whisper. Usa entradas **sintéticas**, comprueba sustitución/retracción y publica
tiempos monotónicos p50/p95 de las reglas tras 30 calentamientos y 200 evaluaciones
de 16 revisiones. Estos tiempos son solo la etapa de reglas en un celular ocioso:
**no son latencia concurrente del pipeline ni exactitud de detección de fraude**.
Validación ejecutada en esta etapa: **86 pruebas JVM, cero fallos/errores**;
compilación del APK y APK de instrumentación completada; actualización instalada
con `-r`, sin borrar datos. En el celular se ejecutó **una prueba sintética
`ContextRulesSmokeTest`, aprobada**. Los 1,602 segundos del conjunto de
instrumentación no representan el tiempo de evaluación de reglas.

Los tiempos individuales se emiten únicamente a `logcat`, etiqueta
`ContextRulesProbe`, con campos `scope=idle_synthetic_rules_only`, `revisions=16`,
`warmup=30`, `count=200`, `p50_ns` y `p95_ns`; la prueba no escribe un archivo ni
campos personalizados del estado de instrumentación. El intervalo medido incluye
la evaluación y su aserción de nivel. No registra texto de llamadas.

## Límites pendientes y próxima etapa

Medición ejecutada en el teléfono: 16 revisiones sintéticas contiguas, 30 ejecuciones
de calentamiento y 200 evaluaciones. Mediana **6,027239 ms**, p95 **6,896770 ms**.
Incluye una aserción por ejecución; solo mide reglas con el teléfono sin llamada,
no carga concurrente HFP/Whisper, consumo energético ni latencia desde una palabra
hasta una alerta. El APK instalado se verificó por hash y el modelo base permaneció
sin cambios. No se verificó visualmente la tarjeta porque el teléfono estaba bloqueado.

El reconocimiento sigue pudiendo omitir, fragmentar o alucinar palabras. Una prueba
nativa sintética anterior con silencio y entradas de 69/99/100 frames devolvió 15
tokens: procesar la cola técnica no demuestra que su texto sea correcto. Estas reglas
no incorporan confianza acústica calibrada, VAD como filtro ni detección robusta de
alucinaciones. El rango temporal de la evidencia es el de las revisiones utilizadas,
no un timestamp individual de palabra.

La etapa siguiente es una llamada controlada legítima, una petición sospechosa y
un caso ambiguo/con negaciones. Deben compararse lo realmente hablado, el texto ASR,
la evidencia y los tiempos; no atribuir una tasa de acierto a ejemplos de reglas.
Después se podrá contrastar un encoder pequeño ajustado con datos representativos.
No es válido considerar el NLI genérico previamente ensayado como detector ganador.

## Reversión

Para retirar esta etapa, retirar la publicación/evaluación contextual y su tarjeta
de interfaz, conservando el ledger de revisiones y las correcciones de cola ASR de
las etapas 07/08. No requiere revertir firmware, modelos ni grabaciones. No ejecutar
restablecimientos destructivos para este fin.
