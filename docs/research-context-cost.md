# Clasificación progresiva de llamadas: contexto, coste y modelos

Investigación de fuentes primarias consultadas el 2026-10-04. Documento de investigación, no especificación aprobada ni implementación. La fase documental no descargó pesos ni midió inferencia en Samsung; el coordinador realizó después una prueba local CPU descrita en `context-pipeline-review-20261004.md`. No se enviaron audios/transcripciones privadas a servicios externos. Los tiempos publicados para GPU/EdgeTPU NO son tiempos del A71.

## Conclusión práctica

La alternativa de menor coste recurrente es una **cascada local revisable**: reglas de hechos/negaciones → pequeño clasificador semántico supervisado → inferencia más cara únicamente cuando existe ambigüedad relevante. No ejecutar un LLM por cada fragmento. Esta es una recomendación de diseño para evaluar, no una afirmación de superioridad medida en estas llamadas.

Una transcripción imperfecta puede aportar evidencia útil, pero el contexto no convierte una reconstrucción probable en una palabra realmente oída. «Con las señas» puede generar la hipótesis «contraseñas»; hay que conservar el texto original y marcar la hipótesis como inferida, nunca sustituir silenciosamente la evidencia. Es especialmente peligroso inventar/eliminar «no», «ni», importes, dígitos, cuentas o quién solicita algo.

## Candidatos y limitaciones

| Candidato | Papel posible | Datos publicados / licencia | Limitación decisiva |
|---|---|---|---|
| `MoritzLaurer/multilingual-MiniLMv2-L6-mnli-xnli` | NLI sobre hechos: solicitud, negación, suplantación, presión | 6 capas, multilingüe; MIT; XNLI español 74,8 % | No entrenado para fraude telefónico/ASR ruidoso. No adoptar 74,8 % como precisión de nuestro detector. |
| `intfloat/multilingual-e5-small` | Representación semántica + cabeza supervisada; recuperar ejemplos | 12 capas, vector 384, límite 512 tokens; MIT; archivo F32 publicado 471 MB | Similitud NO es probabilidad ni entailment. Precisa prefijos `query:`/`passage:` adecuados. |
| `paraphrase-multilingual-MiniLM-L12-v2` | Línea base SetFit/clasificador supervisado | 384 dimensiones, 50 idiomas, Apache-2.0 | No clasificador de fraude; embedding cercano puede conservar tema y perder negación. |
| `jhu-clsp/mmBERT-small` | Encoder moderno para ajustar al dominio | 140M parámetros, 22 capas, 384 ocultas, 8192 tokens; MIT | Es MLM general, no cabeza de fraude lista. Exportación/quantización Android por verificar. |
| `google/embeddinggemma-300m` | Línea base moderna de embeddings local | 308M, 100+ idiomas, 2K tokens; licencia Gemma | No NLI. Condiciones específicas/gated. Google publica <200 MB RAM quantizada, no medición nuestra ni garantía para el A71. |
| `Qwen3-0.6B` / `Qwen3-1.7B` | Extracción contextual ocasional con salida estructurada | 0,6B / 1,7B; multilingüe; Apache-2.0; non-thinking disponible | Alucinación, cómputo adicional y competencia con Whisper. Capacidad y latencia en A71 sin medir. |

Fuentes: [MiniLM NLI](https://huggingface.co/MoritzLaurer/multilingual-MiniLMv2-L6-mnli-xnli), [E5 card](https://huggingface.co/intfloat/multilingual-e5-small), [E5 archivos](https://huggingface.co/intfloat/multilingual-e5-small/tree/main), [MiniLM embeddings](https://huggingface.co/sentence-transformers/paraphrase-multilingual-MiniLM-L12-v2), [mmBERT card](https://huggingface.co/jhu-clsp/mmBERT-small), [EmbeddingGemma overview](https://ai.google.dev/gemma/docs/embeddinggemma), [EmbeddingGemma license/card](https://huggingface.co/google/embeddinggemma-300m), [Qwen 0.6B](https://huggingface.co/Qwen/Qwen3-0.6B), [Qwen 1.7B](https://huggingface.co/Qwen/Qwen3-1.7B).

No recomendar el ModernBERT-base original simplemente por ser moderno: su preentrenamiento es inglés/código; mmBERT es la alternativa multilingüe explícita. El antiguo `PlanTL-GOB-ES/roberta-base-bne` aparece **deprecated** en su propia ficha; pide visitar BSC-LT. Jina embeddings-v3 es multilingüe, pero 570M y CC-BY-NC 4.0 añade restricciones comerciales, sin demostrar ventaja para esta tarea. [ModernBERT](https://huggingface.co/answerdotai/ModernBERT-base), [RoBERTa BNE](https://huggingface.co/PlanTL-GOB-ES/roberta-base-bne), [Jina v3](https://huggingface.co/jinaai/jina-embeddings-v3).

### NLI: artefacto acotado para la primera prueba local

Metadatos verificados vía API del repositorio de su publicador (sin descargar pesos): revisión `0a71e92a985b6e1ad1828cf67ce9c459639c1dca`; `model.safetensors` 427997022 bytes, SHA256 `91b323ccf247ec1e3b5925d566230bae7c52de8147e6062b42e250089a3fc80b`. Hay `onnx/model.onnx` en el mismo repo, 428127016 bytes, SHA256 `79f8cda2b1230585a95ea0514a6f1bd21c5c986ba0529bb3261213a3e195fa6e`, aportado mediante contribución integrada; no significa que nosotros lo hayamos validado. No se observó artefacto quantizado oficial. Configuración XLMRobertaForSequenceClassification, hidden384/intermediate1536, seis capas/doce heads, posiciones514/vocab250002. **Orden de logits: 0 entailment, 1 neutral, 2 contradiction.** Usar safetensors sin código remoto para comparar primero y fijar tokenizador/revisión; exportar/quantizar bajo control después con prueba de paridad. [Archivos](https://huggingface.co/MoritzLaurer/multilingual-MiniLMv2-L6-mnli-xnli/tree/main), [config fijada](https://huggingface.co/MoritzLaurer/multilingual-MiniLMv2-L6-mnli-xnli/resolve/0a71e92a985b6e1ad1828cf67ce9c459639c1dca/config.json).

## Estrategia incremental propuesta

1. Guardar cada revisión ASR con sesión, intervalo de fuente, versión, texto crudo, calidad disponible y huecos. Cuando Whisper revisa el mismo audio se **reemplaza** esa evidencia: no se suma como una segunda confirmación.
2. Mantener un libro de hechos, no únicamente un resumen generado: acción solicitada, objeto, destinatario, identidad alegada, urgencia, secreto, negación/cita, tramo soporte y estado `supported/contradicted/unknown`. Nunca asumir que un «no» niega toda la llamada ni que una declaración tranquilizadora prueba legitimidad.
3. Reglas rápidas reconocen patrones inequívocos y segmentación probable, pero no alertan por una palabra aislada. «Nunca comparta su contraseña» no equivale a «dígame su contraseña». «Soy del banco» no verifica identidad ni prueba fraude.
4. Probar NLI L6 sobre un conjunto pequeño de hipótesis concretas. Ejemplos: «El interlocutor pide que le entregue una contraseña/código» frente a «El interlocutor advierte que no debo entregarlo». `neutral` significa evidencia insuficiente, no llamada legítima. Limitar hipótesis activas y tokens, reutilizar resultados no afectados por revisiones.
5. Con datos etiquetados, comparar un encoder + cabeza multietiqueta / SetFit contra NLI. Un encoder con cabeza calcula una representación por ventana; NLI exige pares por hipótesis, y puede costar más si hay muchas. Elegir por precisión/coste reales, no solo número de parámetros.
6. Escalar solo ambigüedad material a Qwen non-thinking local, con contexto acotado y salida de hechos/citas. Verificar que las citas existen en el texto crudo; una explicación convincente no agrega evidencia. El presupuesto de contexto/salida debe ser pequeño y medido. No usar el porcentaje verbal del LLM como probabilidad.
7. Mostrar `insuficiente`, `indicios`, `riesgo elevado` con motivos verificables; permitir revisión a la baja si cambia ASR/contexto. No bloquear llamadas por esta primera versión. Robocall/voz sintética y fraude son ejes independientes: la transcripción por sí sola no identifica de forma fiable una máquina.

La investigación sobre intent encoders documenta dificultades con negación/implicatura; no basta distancia coseno. [ACL 2024](https://aclanthology.org/2024.acl-long.33/). SetFit permite ajustar Sentence Transformers y una cabeza con pocos datos, pero su resultado publicado en otros dominios no certifica el dominio telefónico. [Paper](https://arxiv.org/abs/2209.11055), [repositorio oficial](https://github.com/huggingface/setfit).

## Investigación específica de fraude y dominio real

- [ACL Findings 2026, Semantic Primitives](https://aclanthology.org/2026.findings-acl.1025/): separar identificación de señales semánticas y combinación lógica del veredicto aporta respaldo directo al libro de hechos. Su evaluación no demuestra automáticamente funcionamiento incremental en español ruidoso ni latencia A71. El LLM puede ayudar a formar/enseñar señales sin ser el motor permanente de cada fragmento.
- [EMNLP Findings 2025, reglas expertas + LLM](https://aclanthology.org/2025.findings-emnlp.270/): incorpora características normales y reflexión para reducir falsos positivos. Aprovechar la idea de contrastar explicaciones benignas; no trasladar sin medir una cadena de múltiples prompts al celular.
- [Corpus real honeypot, septiembre 2026](https://arxiv.org/html/2609.29528v1): obliga a distinguir rendimiento sobre datos sintéticos del obtenido sobre llamadas reales y sus etiquetas. Preprint reciente; dominio estadounidense/inglés y etiquetas derivadas no sustituyen un conjunto español validado de tesis.
- [Detección incremental desde voz, septiembre 2026](https://arxiv.org/html/2609.20223v1): alternativa para comparar alertas por ventanas durante la llamada. Su vía de representación de voz no es un componente intercambiable directamente con el MEL1 8 kHz de este proyecto. Un resultado de AUC sobre su corpus no asegura robustez real ni compatibilidad con ESP32/A71.

## Coste y Android

Contexto de dispositivo aportado por el coordinador mediante lectura local: SM-A715F, arm64, SDK33; kernel MemTotal 5.395 GiB y MemAvailable aproximadamente 2.60 GiB en una instantánea **ociosa**, batería 25.1 °C. La app estaba detenida; no es presupuesto de memoria concurrente ni medición de consumo del clasificador. Whisper usa actualmente base/CPU cuatro threads. Empezar la prueba semántica con un thread y medir si retrasa ASR/audio; no deducir capacidad del teléfono desde RAM libre o temperatura en reposo.

- Local: **cero tarifa API por inferencia** bajo las licencias elegidas; no coste total cero. Hay batería, memoria, instalación, entrenamiento, anotación, mantenimiento y validación. No hay aquí una cifra de ahorro basada en facturación real.
- Pesos teóricos ideales a 4 bits: 0,6B × 0,5 bytes ≈ 300 MB y 1,7B ≈ 850 MB. Esto NO es tamaño GGUF ni RAM: hay escalas, pesos no quantizados, tokenizador, buffers, KV cache y runtime. Medir PSS/RSS y memoria pico coexistiendo con Whisper/Silero; no prometer que «cabe» por esos cálculos.
- Reutilizar ORT Android ya existente es la vía de menor integración para un encoder exportado. ORT recomienda empezar CPU para quantizados; aceleradores pueden degradar si particionan el grafo. Verificar salida F32 vs INT8 y negaciones/dígitos antes de aceptar. [ORT mobile](https://onnxruntime.ai/docs/tutorials/mobile/).
- Para LLM, `llama.cpp` ofrece NDK/arm64 y recomienda acotar contexto para evitar picos de memoria. Es candidato compatible con experiencia JNI existente, no implementación presente. [Android upstream](https://github.com/ggml-org/llama.cpp/blob/master/docs/android.md).
- MediaPipe LLM está en mantenimiento; Google recomienda **LiteRT-LM**, con API Kotlin y soporte Android. Esto evita elegir una integración nueva deprecada, pero compatibilidad de modelo/backend/A71 exige prueba. [Aviso oficial](https://ai.google.dev/edge/mediapipe/solutions/genai/llm_inference/android), [LiteRT-LM](https://github.com/google-ai-edge/LiteRT-LM).
- Híbrido cloud: solo opcional con consentimiento y sin cambiar la política actual de datos locales. Presupuesto = solicitudes escaladas × tokens entrada/salida × precio vigente, más red/servidor. No API por cada provisional ni reenvío de toda la llamada en cada revisión. No es necesario para iniciar el prototipo local.

## Evaluación que decide la elección

Comparar reglas solas, NLI-L6, MiniLM/E5 ajustado y LLM ocasional con el **mismo** conjunto separado por llamada/hablante/guion. Incluir prefijos incompletos, revisiones ASR, pérdida de «no», homófonos, palabras partidas, llamadas benignas bancarias, consejos antiestafa, citas/negaciones, presión sin petición aún, fraude sin palabras obvias y caller declarando «no es una estafa». Evitar fuga entre TTS derivada del mismo guion y prueba.

Métricas: recall de riesgo relevante a un límite de falsos avisos por hora/llamada; tiempo desde el evento audible hasta primera alerta útil; revisiones falsas y retracciones; cobertura/abstención; precisión de hechos/dígitos/negaciones; p50/p95 end-to-end; CPU, PSS pico, batería/temperatura y degradación del ASR concurrente. WER general solo no basta para interpretar acciones y entidades.

Calibrar logits de clasificador sobre validación representativa separada (temperature scaling como línea base), evaluar ECE/Brier/reliability y no llamar «probabilidad de fraude» a similitud, logprob ASR o un valor dicho por un LLM. [Calibration paper](https://arxiv.org/abs/1706.04599). Calibración no corrige información perdida ni valida datos fuera de distribución.

**Próxima decisión recomendada:** prototipo SHADOW de hechos/revisiones y suite adversarial primero; comparar detector supervisado y alternativas semánticas antes de añadir Qwen. La prueba posterior del coordinador encontró fallos del NLI-L6 en peticiones explícitas, por lo que no se seleccionó como detector único ni ganador. En paralelo preservar cola ASR/contexto y evaluar mejoras de reconocimiento en palabras críticas. La ficha publicada o el bajo coste de un modelo no sustituyen esa prueba.

## Key Learnings:

1. Entender el tema de una frase no equivale a comprobar su negación o a conocer la intención del interlocutor.
2. Un encoder supervisado evita generación por fragmento; NLI pequeño puede evaluar hechos sin esperar la llamada completa, con abstención y revisión de evidencia.
3. El menor coste API es local, pero RAM, batería y retraso concurrente con Whisper deben medirse antes de desplegar un LLM.
