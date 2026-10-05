# 37. Interpretación semántica contextual: desarrollo y límites

Fecha: 2026-10-05. Estado: **en desarrollo; todavía no desplegado en el teléfono**.

## Por qué cambiamos de enfoque

Las cuatro llamadas de prueba no validaron el detector anterior: no produjo avisos en los dos casos benignos, pero tampoco en la solicitud de un código ni en la coacción. En la última llamada sobrevivieron la solicitud, el plazo y la consecuencia adversa; el intérprete no relacionó las frases. La captura registrada no mostró pérdidas de paquetes en esos dos casos positivos. Eso no prueba calidad acústica ni exactitud de Whisper.

Ampliar diccionarios no resuelve esa dependencia. El nuevo backend interpreta contexto original sin necesitar previamente un verbo u objeto reconocido por la gramática. La gramática queda como baseline, no como filtro de entrada del modelo.

## Arquitectura implementada, todavía sin modelo móvil conectado

- Entrada desde las revisiones vigentes de `ContextLedger`, no desde texto visual acumulado.
- Componentes contiguos de fuente; no juntar frases a través de huecos desconocidos.
- Contexto acotado de segmentos completos, con omisión explícita cuando se supera el límite.
- Identificación de sesión, generación y revisión mediante huella del contenido original.
- Un trabajo en ejecución y únicamente la última entrada pendiente: reemplazar trabajo obsoleto no significa perder audio.
- Correcciones invalidan inmediatamente resultados anteriores. Una respuesta tardía no puede convertirse en aviso de otra revisión o llamada.
- La invalidación publica un estado `PENDING` sin hallazgos: no basta con limpiar una variable si la interfaz sigue mostrando el aviso anterior.
- Resultados tipados: intención, modalidad, roles, finalidad, evidencias y nivel ordinal revisable. Identidad textual no equivale a identidad verificada.
- Modelo no disponible, error o resultado inválido producen incertidumbre explícita, no una declaración de llamada segura.

Una cita exacta valida procedencia, **no demuestra que el modelo haya interpretado correctamente esa cita**. La validación semántica requiere referencias independientes. El módulo no está conectado a avisos de producción ni contiene un modelo ganador simulado.

Verificación del módulo: 11 pruebas específicas, incluyendo inferencia bloqueada y reemplazos concurrentes; suite JVM completa de 259 pruebas, sin fallos ni omisiones, y construcción del APK de desarrollo correcta. No se instaló ese APK: esto valida infraestructura, no un detector semántico móvil.

## Comparación local en curso

Se comparan inferencia multilingüe de implicación textual y modelos generativos pequeños con salida estructurada. Las transcripciones reales permanecen locales; no se envían a una API externa. Modelos, registros, respuestas y detalles privados no se publican en Git.

Hay 24 casos sintéticos contrastivos nuevos, congelados antes de observar sus resultados, junto con el lote previo de 80. Cubren solicitudes indirectas, anáforas, consejos, relatos, negación selectiva, solicitudes benignas, errores de escritura e instrucciones maliciosas dentro del contenido. Sus expectativas son de desarrollo y **no están revisadas por personas**: no son etiquetas de fraude real ni una validación clínica, legal o poblacional.

Huella SHA256 del lote nuevo: `b56a9d37a1f4d5d18790d4e628af66fce288e0441e4647ed28c7141c3ad916b7`.

Las primeras pruebas con una salida extensa de múltiples campos mostraron errores de atribución y abstenciones en modelos pequeños. Se conserva ese resultado adverso; no se presenta un modelo como ganador por ser más reciente o por responder JSON válido. Una comparación posterior con una tarea compacta es un experimento nuevo, no validación independiente después de ajustar el prompt.

## Evidencia y criterio de entrega

La selección debe considerar detecciones omitidas, avisos indebidos, confusión de modalidad, atribución incorrecta, sensibilidad a transcripción imperfecta y latencia. Los tiempos de PC no prueban rendimiento en Android ni ejecución simultánea con Whisper. El teléfono conserva la versión anterior hasta que exista evidencia suficiente para instalar la alternativa.

No se presenta porcentaje de fraude: ni softmax NLI, similitud, salida de un LLM ni precisión en frases sintéticas son una probabilidad calibrada. No hay bloqueo automático ni garantía de detectar robocalls únicamente por texto.

## Fuentes primarias

- [Wu et al., ACL 2026: señales semánticas y decisión separada](https://aclanthology.org/2026.findings-acl.1025/). Inspiración arquitectónica; no reproducción ni transferencia de sus métricas a español.
- [mDeBERTa multilingüe NLI, ficha oficial del autor](https://huggingface.co/MoritzLaurer/mDeBERTa-v3-base-xnli-multilingual-nli-2mil7).
- [Qwen3 0.6B, ficha oficial](https://huggingface.co/Qwen/Qwen3-0.6B) y [Qwen3.5 0.8B, ficha oficial](https://huggingface.co/Qwen/Qwen3.5-0.8B). Tamaño pequeño o soporte multilingüe no equivalen a aptitud para detectar fraude.
- [Ollama: salida estructurada](https://docs.ollama.com/capabilities/structured-outputs). Restringe formato, no corrección semántica.
