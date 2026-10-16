# 34 — Continuidad protectora e incertidumbre explícita

Fecha: 2026-10-05. APK actualizado mediante instalación conservadora en Samsung A71, sin llamada activa ni archivos parciales. **219 pruebas JVM correctas, cero omitidas, y nueve comprobaciones Android correctas.** Whisper, pesos y firmware conservados.

**Cierre corregido de esta etapa:** la inspección posterior detectó que remapear solo spans dejaba atributos del fragmento izquierdo en el hecho derecho. Se corrigió reextrayendo canal, finalidad, identidad, tácticas y participantes de consejos exclusivamente del texto derecho; el análisis unido solo autoriza modalidad y referencia pronominal explícita con sus dos soportes. No produjo alerta automática, pero era un error de procedencia. Tres regresiones JVM y una Android adicionales verifican atributos solo izquierdos, derechos y contradictorios. La versión final instalada supera **222 JVM, cero omitidos/fallos, y diez Android**. El replay real se repitió: permanece insuficiente, sin vinculaciones artificiales ni alertas.

## Cambios locales implementados

El evaluador SHADOW reconoce dos vínculos lingüísticos acotados entre fragmentos:

1. Condición protectora pendiente terminada en coma + prohibición inicial: mantiene modalidad `ADVICE`.
2. Relato pendiente terminado en «que» o dos puntos + instrucción inicial: mantiene `REPORTED`, sin atribuir al interlocutor actual los participantes de la cita.

Solo última cláusula izquierda y primera derecha, dos finales contiguos de la misma sesión/generación, ventana máxima de 4096 caracteres. Se reextrae texto literal con un separador mapeado, conservando soportes de ambos intervalos y offsets UTF-16 locales. No se concatena toda la llamada ni se vincula por mera proximidad. Huecos, provisionales, cobertura desconocida y límites excedidos impiden confirmar el vínculo. Reinicios de tema/actor/canal no heredan protección arbitrariamente.

Se añadieron doce controles JVM de continuidad y tres Android: consejo, relato, gaps, cambio de tema, límites, retractación provisional, finales inmutables y procedencia de soportes. Los controles Android ejecutan el evaluador real, no un resultado esperado precargado.

La presentación del baseline separa ausencia de patrones e insuficiencia: **«Información insuficiente · no permite descartar riesgo»** cuando corresponde. Evidencia parcial no equivale a seguridad; si existen indicios con cobertura limitada se conservan como detalle. Seis controles JVM verifican esta presentación. No cambian los valores internos de riesgo/suficiencia ni los umbrales.

## Replay privado de la llamada: el límite sigue visible

Un nuevo harness opt-in alimentó cuatro finales ASR originales al ledger y evaluador reales progresivamente, sin etiquetas esperadas, correcciones de texto ni datos del guion. Los cuatro estados fueron `INSUFFICIENT`, sin alerta automática. No se confirmó ningún vínculo de frontera: la continuación real del consejo contiene deformaciones que no cumplen la gramática explícita. Objeto/canal de la solicitud final continúan irresueltos.

Esto **no demuestra que la llamada ya se interprete correctamente**. Demuestra que las reglas nuevas funcionan en sus controles y que no se añadió una excepción al guion para ocultar la degradación real. El replay usa identidad sintética fija y rangos suministrados, no reproduce concurrencia telefónica ni calcula precisión retenida. Solo exporta enums/estados/soportes; no publica conversación ni finalidades literales.

## Verificación y operación

- Build local: `:app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest --rerun-tasks`. Replays de doce referencias y cuatro finales activados explícitamente; salidas nuevas exclusivas.
- Instrumentación: `ContextExtractorSmokeTest`, `ContextRulesSmokeTest`, `ContextProgressionSmokeTest`, `PublishedStateFlowSmokeTest`: nueve pruebas correctas.
- Instalación `-r`, sin desinstalar, borrar grabaciones ni reemplazar modelos. Modelo Base y fixture restaurado verificados por SHA. Sin flasheo.
- Corrección y controles disponibles en workspace local; la publicación Git sigue siendo documentación curada, no todo el código preexistente. Modo de revisión `disabled/unmanaged`; los tests no constituyen aprobación de fraude.

Frontera de rollback local: retirar `ProtectedClauseContinuity.kt` y su integración en `ScopedSnapshotEvaluator.kt`, junto con sus nuevos controles; revertir únicamente la presentación de `ContextAssessment.summary` y sus controles. No requiere tocar ASR, transporte, ledger ni grabaciones. Recompilar e instalar conservando datos.

## Próximo requisito

Resolver calidad ASR y coste conjuntamente; Small mejora palabras pero excede el presupuesto ([etapa 33](33_comparacion_asr_mismo_mel.md)). Medir modelos adaptados al español sobre referencias alineadas y llamadas variadas. Antes de alertas reales, evaluar falsos avisos, alcance y demora concurrente en corpus independiente. La gramática sigue siendo un control determinista limitado, no un modelo semántico general ni detector de robocall validado.
