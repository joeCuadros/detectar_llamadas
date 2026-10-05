# 36 — Conductas observables y aviso visible

Fecha: 2026-10-05. Versión final instalada en Samsung A71: **248 pruebas JVM, cero omitidas/fallos; 15 pruebas Android correctas**, incluidas gramática, coacción, publicación y renderizado/retractación Compose. Modelo/perfil Whisper y firmware conservados. No se hizo otra llamada en esta etapa.

## Cambio funcional

El motor distingue comprensión del objeto y reconocimiento de conductas: una petición actual literal con plazo acotado y consecuencia adversa puede generar **COERCIVE_REQUEST** aunque el dato siga `UNKNOWN`. No transforma errores ASR en credenciales ni afirma fraude.

Otras conductas soportadas: petición de comunicar credenciales/códigos de autenticación, movimientos/envíos/depósitos monetarios por canales externos declarados con presión, y acceso remoto con presión/obstrucción. Se ampliaron imperativos y enclíticos españoles, plural de credenciales, lectura/dictado/entrega y solicitudes indirectas explícitas con soporte literal de necesidad y subjuntivo. No se sustituyen palabras por semejanza.

Las advertencias son independientes del estado contextual insuficiente, recomputadas desde la publicación actual y revisables si el texto es provisional. Consejos, relatos, citas, negaciones y alcance protector confirmado/no confirmado no se promueven. Cada advertencia conserva intervalos fuente y spans UTF-16; un hueco propio, texto truncado o estado cerrado impiden generarla. Una cláusula anterior irresuelta no invalida automáticamente evidencia local posterior íntegra.

La pantalla muestra un banner ámbar antes de la transcripción: **«Precaución: conducta riesgosa observada»**, con explicación y disclaimer. Cuando se retira la evidencia, desaparece; no acumula sospechas irrevocables. Continúa sin bloqueo, notificaciones externas ni probabilidades calibradas. Los diarios solo añaden categorías/soportes, no conversación, identidad o finalidad literal. Historial, publicación y número de advertencias permanecen acotados.

## Resultados medidos, incluidos fallos

| Evaluación | Resultado | Límite |
|---|---|---|
| Primera versión sobre 80 frases | TP6 / FN34 / TN40 / FP0 | Cobertura demasiado estrecha |
| Versión final ampliada, mismo lote | **TP17 / FN23 / TN40 / FP0** | Desarrollo iterado, no test independiente |
| Cuatro finales originales de la llamada guardada | Primeros tres sin aviso; último **COERCIVE_REQUEST**, objeto `UNKNOWN` | Replay JVM, no nueva llamada telefónica |
| Estado estricto de esos cuatro snapshots | `INSUFFICIENT` en todos | No se fabrica comprensión completa o finalidad |
| Evaluador móvil, una cláusula sintética coercitiva | p50 **1,171 ms**, p95 **1,358 ms** | 5 warmups/30 muestras en reposo; no cold/live/e2e |

El lote tiene 40 preocupaciones propuestas y 40 negativas/abstenciones, 20 familias, texto inventado y **etiquetas no revisadas por humano**. Se congeló antes de implementar; tras examinar omisiones se utilizó para desarrollo, conservando texto/etiquetas y reportando ambos resultados. Sus números son acuerdo con expectativas normativas de conductas, **no precisión/recall real de fraude**. Ausencia de aviso incluye abstención y nunca acredita seguridad. El harness recibe solo texto; etiquetas esperadas se comparan después, no entran al evaluador.

Quedan 23 omisiones en ese lote amplio: documentos/pantalla/desactivar protecciones, referencias ambiguas, peticiones indirectas adicionales y presión separada en otras cláusulas no se cubren de forma general. No se eliminan casos fallidos, se cambian etiquetas ni se presenta 17/40 como detector completo. El control aprendido ([etapa 35](35_control_aprendido_conductas.md)) fue rechazado por falsa transferencia; no se instaló como modelo ganador.

## Defectos corregidos durante la puerta

- Plazo, consecuencia y presión negados se estaban contando: se verifica polaridad local de cada soporte sin modificar texto, preservando evidencia positiva posterior.
- Una instrucción posterior de no consultar sobrescribía la acción principal de acceso remoto: ahora la selección sigue el verbo principal y conserva la obstrucción como apoyo, sin mezclar participantes.
- Un import de Compose trataba `assertDoesNotExist` como extensión; se retiró el import incorrecto antes de compilar/pruebas móviles.
- Una build intermedia falló una regresión de acceso remoto; se corrigió y la versión final superó toda la suite. No se instaló como validada esa build fallida.

## Reproducción y rollback local

Build: `:app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest`, con tres replays opt-in y salidas exclusivas nuevas. Instrumentación: cuatro clases contextuales anteriores, `ScopedBehaviorSmokeTest` y `BehaviorConcernCardTest`; 15 tests correctos. Instalación `-r` solo tras comprobar llamada inactiva/sin parciales; SHA del APK coincide con dispositivo y Base permanece íntegro.

Rollback del cambio conductual: helper `ScopedBehaviorDetector`, campos conductuales del contrato/evaluador/worker/journal, ampliaciones gramaticales y banner/propagación en HomeState/HomeViewModel/HomeScreen, con sus pruebas. Recompilar e instalar conservando datos; no requiere modificar firmware o modelos. Código y recibos detallados permanecen en el workspace; Git público documenta hitos, no garantiza reproducibilidad desde un clon sin esa implementación.

Próxima puerta: llamada posterior a la instalación para verificar cuándo aparece/retira el banner con ASR concurrente, y corpus humano independiente con anotación de propósito/actores. Las mejoras ASR y la detección de robocall acústico siguen siendo problemas separados. No se atribuyen resultados del paper ni del lote a precisión universal.
