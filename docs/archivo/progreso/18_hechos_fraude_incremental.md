# 18 · Hechos contextuales incrementales para sospecha de fraude

Fecha: 2026-10-04. Estado: implementación local compilada e instalada; gate JVM y comprobaciones móviles sintéticas confirmados. Nueva llamada concurrente pendiente. **SHADOW experimental**, sin bloqueo ni veredicto de fraude. Review: disabled/unmanaged.

## Qué se implementó

La línea base española conserva sus niveles ordinales: información insuficiente, sin indicios observados, indicios y sospecha elevada. Añade una representación estructurada de hechos, candidatos, suficiencia y motivos, sin introducir un modelo semántico pesado ni cambiar Whisper.

- `ContextFacts`: tipos para petición de credenciales, dinero o código, identidad declarada, presión, secreto, candidato ASR y contexto de pago declarado.
- Fuerza `EXPLICIT_TEXT` frente a `WEAK_CANDIDATE`. «Explícito» significa que existe un patrón en **la transcripción**, no que el audio, la identidad o el fraude se hayan verificado.
- Actor `ADDRESSEE` o `UNKNOWN` según la forma textual soportada. La finalidad permanece «No verificada». No se deducen una cuenta, un importe, una contraseña, un destinatario real ni una finalidad legítima ausentes.
- Intervalo fuente, literal y provisionalidad por hecho. El intervalo corresponde al **grupo de revisiones utilizado**, no a timestamps de palabras ni a una alineación exacta del objeto solicitado.
- Suficiencia separada: insuficiente, parcial, convergente o captura incompleta. Los motivos explican qué evidencia permitió el nivel y qué límites impiden concluir.

La interfaz existente recibe el resumen actualizado; esta etapa no cambia su publicación por StateFlow, el receptor, el modelo ni los parámetros ASR.

## Progresión y revisión

Una identidad alegada o la urgencia aisladas quedan como hechos parciales, no como fraude. Una petición sensible explícita permite mostrar indicios. Una petición final y al menos dos apoyos explícitos dentro de un mismo grupo conectado permiten sospecha elevada experimental. Una revisión provisional no basta para elevarla.

Ejemplo **sintético**, no transcripción de una llamada real:

1. «Soy del banco»: identidad declarada, contexto abierto, evidencia insuficiente para acusar.
2. «Es urgente»: apoyo parcial, todavía sin petición sensible.
3. «Dígame su contraseña»: petición explícita; si los fragmentos son finales y conectados, convergencia de señales.

El ledger conserva la sustitución de una revisión provisional por su resultado final. El clasificador vuelve a evaluar el estado vigente: una corrección que elimina la petición retira los hechos afectados y puede reducir el nivel. Las revisiones del mismo audio **no se suman como votos independientes**. Una revisión final ya comprometida no se sobrescribe arbitrariamente.

«Sin indicios observados» solo se utiliza con contexto entendible y resultados completos; nunca significa llamada legítima. Fin de fuente y resultados ASR drenados son estados distintos.

## Límites de contexto y huecos

La vinculación de hechos sigue limitada a **tres revisiones contiguas y 1800 caracteres**, misma generación e intervalos conectados. No se amplía a toda la llamada ni se atribuye causalidad entre grupos separados. Estos límites controlan coste; no son una ventana óptima demostrada.

- Un `Unknown` entre revisiones impide unirlas para converger.
- Un `Unknown` interno al intervalo del grupo, o sin límites conocidos, también impide elevar sospecha: no hay timestamps léxicos que permitan situar la negación o los apoyos a cada lado del hueco.
- Una petición explícita conservada puede mantener **indicios** y advertencia de captura incompleta; no se borra automáticamente porque falte otro tramo.
- Si un grupo claro y conectado está fuera de un hueco conocido, puede conservar su nivel ordinal, pero la suficiencia global sigue mostrando captura incompleta. No se convierte la ausencia de información en legitimidad.

Este mecanismo no reconstruye muestras perdidas ni resuelve la congelación radio/SPP. La continuidad del receptor y la instrumentación del transporte se verifican por separado; no se atribuye el fallo de origen a una palabra o a un nivel contextual.

## Precisión conservadora ante ASR y negativos difíciles

«Contra señas», «con las señas» o «contra señal» se conservan literalmente como candidatos débiles. **No se reescriben como contraseña**, no entran en hechos de petición de credenciales y no elevan por combinarse con autoridad o urgencia. Una candidata débil puede ser informativa para revisión futura, pero no una reparación comprobada del reconocimiento.

Se mantienen las salvaguardas de negación con alcance, petición directa frente a infinitivo explicativo, cita/narración histórica, consejo e hipótesis, código de referencia frente a código de finalidad no verificada y negación de rechazo («no se niegue a…»). Se amplía la exclusión de autonarración como «necesito cambiar mi contraseña».

El contexto declarado de factura/pedido y canal oficial puede aparecer como hecho descriptivo. **No verifica ese canal ni certifica el pago**. Las reglas no constituyen un análisis sintáctico completo, no cubren todas las paráfrasis españolas y pueden fallar ante negaciones perdidas o texto fluido alucinado. No se promete entendimiento semántico general.

## Comprobaciones y alcance de resultados

El corpus congelado anterior contiene 40 contratos sintéticos de desarrollo. Sus expectativas no se modificaron para este cambio y se preservan **40/40** en el gate final. No es test retenido ni una tasa de precisión de fraude.

Se añaden **siete métodos JVM** para hechos parciales, candidatos, huecos internos/externos, sustitución/retracción, límites de contexto/generación, negativos difíciles y ruido/cobertura incompleta. Las comprobaciones móviles sintéticas añaden progresión, retractación, separación de candidatos y huecos, además de coste p50/p95 de evaluación local.

| Comprobación | Estado en este informe |
|---|---|
| Gate JVM completo y corpus40 | **121 tests, cero fallos/errores; 40/40 contratos preservados** |
| Instalación APK/modelo preservado | APK actualizado sin borrar datos; hash instalado coincide con artefacto local, modelo base y perfil CPU8 conservados |
| Smoke contextual progresivo y coste p50/p95 | Un test PASS; dos revisiones conectadas, 30 warmups y 200 evaluaciones: **p50 1,213073 ms; p95 1,369271 ms**, idle sintético |
| Publicación StateFlow y cancelación nativa | Un test de publicación, un test de reglas y tres tests de cancelación PASS; junto con progresión, **seis tests Android PASS** |
| Nueva llamada concurrente con este contexto | Pendiente; no cubierta por pruebas sintéticas idle |

El smoke de reglas existente utiliza una carga distinta de **16 revisiones**, con p50 9,057708 ms y p95 10,697813 ms. No se comparan ambas cargas como aceleración: no es una mejora de diez veces ni un experimento antes/después equivalente.

Los tiempos de reglas idle no representan latencia de aviso, Compose, captura, ASR ni una llamada concurrente. El usuario acepta aproximadamente **7–8 segundos de procesamiento**; no se garantiza ese tiempo extremo a extremo. No se cambiaron ventanas, pesos, idioma, beam ni perfil CPU ASR para este trabajo. El bloqueo de transporte observado no está resuelto; su correlación con evidencia UART sigue pendiente.

## Siguiente motor semántico: todavía no desplegado

La investigación previa recomienda construir datos españoles de hechos, actor, negación, finalidad, citas y spans antes de comparar un encoder multietiqueta adaptado al dominio. El NLI genérico ensayado obtuvo **15/28 coincidencias de contratos de desarrollo** con la formulación detallada y omitió peticiones explícitas: no se activa como detector único ni árbitro de esta línea base. La formulación concisa obtuvo 14/28; ninguna cifra es precisión móvil ni prueba retenida de fraude.

Contrato, resultados experimentales y fuentes primarias están en [la investigación de siguiente etapa](../research-fraud-next-stage.md). No se descargan ni activan nuevos pesos LLM/NLI, no se envía audio a una API y no se introduce una probabilidad de fraude. La adaptación supervisada y su evaluación retenida siguen pendientes.

## Privacidad y reproducibilidad

Este informe público contiene únicamente contratos sintéticos y resultados agregados confirmados. Grabaciones, hipótesis reales, identificadores y recibos de dispositivos permanecen locales. La publicación es documental: el código de producción y los artefactos locales **no se presentan como reproducibles desde un clon limpio** del repositorio público.

## Key Learnings:

1. Separar hechos explícitos, candidatos ASR y suficiencia evita que una reparación léxica tentativa se convierta en una credencial observada.
2. La convergencia debe respetar fuente, generación y huecos; una captura incompleta no permite concluir legitimidad.
3. Progresión revisable significa sustituir evidencia y permitir retractaciones, no acumular votos de transcripciones del mismo audio.
