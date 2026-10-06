# Diagnóstico incremental offline — no política de fraude

`incremental_probe.py` compara **todo el componente conectado vigente** con ventanas de **1–3 segmentos** (configurable hasta 8). No activa alertas, no estima una probabilidad de fraude y no integra Android. El propósito es observar si una solicitud desaparece al mezclar más contexto y comprobar que una revisión no duplica ni deja evidencia antigua adherida.

## Contrato temporal

Las 12 secuencias de `public_synthetic_sequences.jsonl` son inventadas y de desarrollo, **no un conjunto independiente de exactitud**. Sus offsets son unidades sintéticas del origen, **no tiempos medidos de audio, milisegundos ni latencia de una llamada**. Deben declarar `timing_semantics=invented_source_offsets_not_measured_audio`.

Cada evento contiene `session`, `generation`, `operation`; upsert/retract añade `source`, `start`, `end`, `revision`. Upsert añade `text`, `status` (`provisional`/`final`) y opcional `gap_before`. Una revisión superior sustituye **el mismo intervalo exacto**. Las revisiones iguales/inferiores se ignoran. Un solapamiento parcial se rechaza: se necesita retract explícito antes de insertar los intervalos de reemplazo. Retract conserva una lápida de revisión; reset elimina segmentos vigentes y conserva lápidas. Una generación superior inicia estado limpio; una anterior se ignora. Una sesión abandonada se retira, evitando reingresar sus callbacks antiguos.

No se conectan fuentes distintas, generaciones/sesiones distintas, offsets no contiguos ni segmentos con `gap_before`. El estado se recalcula íntegramente con la evidencia vigente, sin máximo histórico pegajoso. Un segmento provisional puede producir candidatos **provisionales**, nunca candidatos con `all_final=true`. `all_final` describe estabilidad de texto, **no corrección del clasificador ni fraude confirmado**.

## Puntuaciones y privacidad

La salida registra soporte por intervalo, revisión y estado, etiquetas/puntuaciones del clasificador y candidatos vigentes; **no incluye texto crudo**. Los soportes son atribución a ventana, **no spans token a token**, ni inferencias verificadas de actor, objeto o propósito. No se agregan candidatos de distintas ventanas en una alerta. El umbral 0.5 es fijo y no calibrado.

Si una ventana excede los 128 tokens, se reporta `token_overflow_no_truncation`; no se corta ni se llama al modelo. Otras ventanas pequeñas del mismo componente pueden seguir puntuándose. El motor lexical usa solo un proxy de espacios, expresamente **no la cobertura del tokenizer del modelo**.

## Motores locales

- `--engine lexical`: control ilustrativo existente de `evaluate_pilot`, no paridad con reglas Android; sin dependencias ML.
- `--engine setfit --trained <directorio>`: verifica SHA de los artefactos del recibo local y carga SetFit offline, CPU, `trust_remote_code=false`. Compatible con pilotos anteriores.
- `--engine frozen --trained <directorio>`: verifica snapshot original y `frozen_head_sha256` del nuevo recibo; carga exclusivamente el `frozen-head.joblib` generado localmente. Un recibo antiguo sin cabeza persistida falla explícitamente. **joblib/pickle no es seguro para archivos arbitrarios**: SHA solo prueba integridad, no procedencia confiable. No cargar modelos ajenos aunque traigan su propio recibo.

No descarga modelos ni envía textos. El informe requiere ruta nueva y rechaza sobreescritura. `cpu_wall_seconds` incluye repetidas inferencias del diagnóstico; **no es latencia de producción, ASR, A71 ni llamada extremo a extremo**.

## Ejecución desde raíz

```powershell
python -m unittest discover -s tools/semantic_fraud -p test_incremental_probe.py -v
python tools/semantic_fraud/incremental_probe.py --sequences tools/semantic_fraud/public_synthetic_sequences.jsonl --engine lexical --output firmware/build/probe-lexical-new.json
# Usar el Python del entorno ML privado para setfit/frozen:
python tools/semantic_fraud/incremental_probe.py --sequences tools/semantic_fraud/public_synthetic_sequences.jsonl --engine setfit --trained <piloto-local> --output <informe-local-nuevo.json>
```

17 tests verifican revisión/retract/reset, generaciones/sesiones, fuentes, gaps, provisional/final, solapamientos, cobertura sin truncamiento, puntuaciones inválidas y ausencia de texto en informes. Estos tests prueban el contrato mecánico con un scorer de juguete; **no la exactitud semántica**. Las secuencias públicas recorren solicitud fragmentada, consejo corregido, negación, relato y límites; las etiquetas del modelo pueden ser incorrectas. Para decidir despliegue faltan corpus revisado, test independiente y validación móvil.

## Límites de evaluación y trazabilidad

No hay gold semántico por evento en estas secuencias. Los informes no calculan precisión/recall y **no permiten afirmar mejora de detección**. Se necesita anotación independiente para eso. La recomputación de todas las ventanas en cada evento es una referencia mecánica conservadora, **no una optimización lista para móvil**; crece con la conversación e incluye ventanas redundantes. Un runtime futuro necesitaría caché con invalidación por revisión y medidas móviles independientes.

La salida incluye SHA del recibo de entrenamiento, corpus, artefactos/source-files, revisión pública y versiones, sin rutas locales ni texto. `--corpus`, si se proporciona a motor ML, verifica su hash contra el recibo; no reentrena ni consume etiquetas para decidir la secuencia.
