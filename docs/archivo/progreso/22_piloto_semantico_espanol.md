# 22 — Desarrollo y evaluación del piloto semántico

Fecha: 2026-10-04. **Tres entrenamientos CPU ejecutados**, no selección de un modelo listo para alertar.

## Corpus y contrato

90 textos españoles inventados, 30 familias: 54 entrenamiento, 18 desarrollo y 18 test, sin familias compartidas. Doce etiquetas de hechos observables: peticiones de credencial, código, dinero y acceso remoto; mención sensible, autoridad, presión, secreto, consejo, negación, relato y acción irresuelta. Actor, objeto, modalidad y propósito se anotan aparte; no son todavía cabezas aprendidas adicionales.

`fraud_truth=null`: una petición puede ser legítima. No se reutilizaron conversaciones privadas ni su guion en el corpus público sintético. No existe anotación humana independiente ni diversidad suficiente; algunas clases tienen solamente dos positivos de entrenamiento.

Se desarrollaron validador, guardas de separación, entrenamiento SetFit multietiqueta, control encoder congelado + regresión logística y control léxico independiente. **21 pruebas Python correctas**; validan contratos, no verdad semántica. El control léxico no es equivalente al clasificador Android.

Modelo público: [MiniLM multilingüe L12](https://huggingface.co/sentence-transformers/paraphrase-multilingual-MiniLM-L12-v2), revisión `e8f8c211226b894fcb81acc59f3b34ba3efd5f42`; SetFit 1.2.0. Ejecución local/offline tras descargar pesos públicos, semilla 42 y umbral fijo 0,5. Se rechazan entradas que superan 128 tokens, sin truncarlas silenciosamente. Scores no calibrados, **no probabilidades de fraude**.

## Resultados reales del experimento

| Configuración | Pasos | Macro-F1 desarrollo | Recall micro de peticiones | Falsos positivos en seis controles negativos |
|---|---:|---:|---:|---:|
| SetFit inicial, sin balance | 16 | 0,2813 | 0,1667 | No usado para selección |
| SetFit balanceado, objetivo por etiqueta compartida | 64 | 0,5389 | 0,6667 | 1/6 |
| SetFit balanceado, objetivo por modalidad | 64 | 0,5002 | 0,6667 | 0/6 |
| Encoder congelado + cabeza balanceada | — | **0,5420** | 0,6667 | 0/6 |

El primer entrenamiento obtuvo macro-F1 **0,0972 y recall de peticiones 0 en test**. Ese test ya fue consultado: quedó consumido para desarrollo; posteriores variantes solamente se compararon en desarrollo. Se necesita un test nuevo, independiente y congelado antes de afirmar generalización. Balance y número de pasos cambiaron juntos: no se atribuye toda mejora al balance.

El objetivo por modalidad elimina los falsos positivos de esos seis controles, pero **no supera al encoder congelado**. No se desplegaron estos pesos en Android, no se midió su coste móvil concurrente y no hay ganador validado.

## Diagnóstico privado adicional

Evaluación local de dos transcripciones anteriores, sin enviar texto a servicios externos. El piloto por modalidad identifica una petición en un fragmento de cada una. En el contexto completo identifica la petición en una y la omite en la otra. Esto muestra sensibilidad a la segmentación; no demuestra comprensión robusta del propósito, progresión acumulativa ni una alerta real. No se atribuye exactitud/WER a estas llamadas.

## Siguiente puerta

1. Ampliar y revisar anotaciones españolas, equilibrando clases y contrastes petición/consejo/negación/relato; referencias ASR verificadas.
2. Comparar ventanas y memoria de hechos revisables sin inventar texto ni acumular evidencia repetida.
3. Nuevo conjunto retenido por llamada/familia/hablante, evaluación de falsas alertas, cobertura y demora desde la primera evidencia suficiente.
4. Sólo después exportación/runtime móvil y medición durante llamada. Robocall, voz sintética y fraude mantienen objetivos separados.

Documentación curada: fuentes experimentales, pesos, recibos y llamadas permanecen locales. No garantiza reproducción desde clon limpio.
