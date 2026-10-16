# Decisión de investigación: intención contextual y alerta temprana

Fecha: 2026-10-04. Recomendación para el siguiente experimento; **ningún nuevo modelo entrenado, instalado o aprobado**. Sin cambios en captura, Whisper, firmware o APK. Review disabled/unmanaged. Material real privado; no conversaciones enviadas a proveedores.

**Actualización posterior:** el párrafo anterior describe el estado al formular la recomendación. Ya se ejecutaron [tres entrenamientos y controles](progreso/22_piloto_semantico_espanol.md), y se desarrolló un [contraste de modalidad](progreso/23_contraste_modalidad_setfit.md). La precisión sigue siendo insuficiente; ningún modelo semántico nuevo fue desplegado. El [diario contextual](progreso/21_diario_contextual_incertidumbre.md) sí se instaló en un APK posterior, conservando Whisper.

## Recomendación concreta

Sustituir la dependencia de verbos exactos por un encoder semántico multietiqueta adaptado al español y errores ASR, con memoria revisable de evidencias y política separada de alertas. Primer candidato de desarrollo: `sentence-transformers/paraphrase-multilingual-MiniLM-L12-v2` ajustado mediante SetFit; comparar un encoder `jhu-clsp/mmBERT-small` y un LLM pequeño como controles, no asumir ganador por novedad o parámetros.

La recomendación corresponde a una arquitectura adecuada al coste de Android y a nuestro fallo observado, no a precisión medida. MiniLM preentrenado genera embeddings; **no viene entrenado para fraude**. SetFit permite clasificación multietiqueta y requiere etiquetas de dominio. Cosine con ejemplos o softmax no calibrado no constituye riesgo de fraude.

Fuentes primarias: [MiniLM oficial](https://huggingface.co/sentence-transformers/paraphrase-multilingual-MiniLM-L12-v2), [paper SetFit](https://arxiv.org/abs/2209.11055), [repositorio SetFit Apache-2.0](https://github.com/huggingface/setfit), [multietiqueta](https://huggingface.co/docs/setfit/en/how_to/multilabel), [exportación ONNX](https://huggingface.co/docs/setfit/en/tutorials/onnx), [mmBERT](https://github.com/jhu-clsp/mmBERT).

## Qué debe aprender, no solo contar

Una representación por tramo con salidas independientes para: petición actual, mención sensible, actor/destinatario, identidad alegada, presión/amenaza, secreto/aislamiento, consejo, negación, cita/relato, finalidad declarada y acción irresuelta. Objetos: contraseña, OTP, dinero, datos personales, enlace, instalación/acceso remoto. La verdad verificada de fraude queda separada de estas etiquetas y de la sospecha observable.

Evaluar progresivamente el texto vigente y un libro de hechos con soporte literal, revisión y intervalo fuente. No sumar revisiones del mismo audio como corroboraciones independientes. Conservar apoyos previos sin transformar hechos de distintos actores, citas o intervalos desconocidos en una sola petición. Retirar o modificar evidencias cuando cambia el ASR.

Una combinación de identidad bancaria alegada, amenaza y posible mención de credenciales puede justificar un aviso precautorio explicable **si se valida esa política**, incluso cuando la acción sigue irresuelta. Ese aviso no debe afirmar que se solicitó una contraseña ni que ocurrió fraude. Una solicitud entendida con apoyos convergentes admite una alerta mayor. Consejo antiestafa, referencia de producto y citas constituyen controles negativos esenciales.

## Límites de entrada importantes

La ficha MiniLM publica `max_seq_length=128`. No enviar una transcripción completa ni nuestros 1800 caracteres y confiar en truncado silencioso: podría desaparecer precisamente la petición final. Tokenizar, dividir preservando alcance de negación/cita, medir cobertura y combinar hechos estructurados de ventanas conectadas. Tamaño/solapamiento son hiperparámetros de desarrollo, no óptimos ya demostrados. Si no cabe el contexto necesario, comparar otro encoder, no ocultar la pérdida.

Los niveles ordinales y probabilidad son conceptos separados. Calibrar umbrales por tipo de acción y política sobre datos separados. Una negación perdida por ASR puede hacer indistinguibles consejo y petición: la salida debe reflejar incertidumbre, no reconstruir la palabra faltante.

## Robocall no es sinónimo de fraude o voz sintética

Tres ejes separados: contenido riesgoso, automatización probable y voz sintética/manipulada. Una grabación humana automatizada puede no ser spoof; una persona en vivo puede estafar; una voz sintética puede dar un aviso legítimo. [ASVspoof5](https://github.com/asvspoof-challenge/asvspoof5) proporciona baselines acústicos, no un clasificador de intención fraudulenta ni una prueba de robocall.

ESP32 conserva extracción acústica. Duraciones de voz/silencio, prosodia y características pueden alimentar un futuro clasificador pequeño, pero requieren datos de llamadas automatizadas y humanas con el mismo canal telefónico. MFCC/log-MEL no detectan fraude por sí solos. La ruta actual solo observa audio remoto: no afirmar medición completa de turnos o respuesta a interrupciones sin canal local.

## Papel del LLM

Usarlo offline como comparador y ayuda para proponer ejemplos/etiquetas, con adjudicación humana. Si la tesis exige LLM durante la llamada, evaluar una segunda opinión opcional que no bloquee la primera advertencia. [Qwen3.5-0.8B](https://huggingface.co/Qwen/Qwen3.5-0.8B) y [llama.cpp MIT](https://github.com/ggml-org/llama.cpp) son candidatos reproducibles, no detectores validados ni garantía de coste en A71. El modelo oficial sitúa su escala en prototipado/ajuste específico. Cuantizar exige comprobar paridad, memoria real y calidad. No usar generación libre para rellenar frases ASR ni seguir instrucciones contenidas en la llamada.

No ejecutar una cadena generativa discriminación/reflexión/resumen por cada fragmento sin medir contención: Whisper ya utiliza ocho threads y exhibe demoras. Una cabeza multietiqueta usa una representación compartida; esa ventaja de diseño no garantiza un milisegundo concreto en el móvil.

## Experimento de tesis y puerta

1. Congelar contrastivos españoles y prefijos: solicitudes explícitas/implícitas, paráfrasis, negación, relatos, consejos, robocall legítima, humano fraudulento, audio degradado y correcciones/retractaciones.
2. Guía piloto con dos anotadores; registrar audibilidad, texto limpio, ASR, intención observable y verdad de escenario por separado. Los guiones ya iterados pertenecen a desarrollo, no a test retenido.
3. Entrenar MiniLM/SetFit multietiqueta y comparar mmBERT, reglas y un LLM. Separar familias de guion/hablantes/llamadas; todos sus prefijos y perturbaciones permanecen juntos.
4. Medir recall de solicitudes peligrosas, falsos avisos por llamada/hora, abstención, retractaciones y tiempo desde primera evidencia audible hasta alerta. Desglosar texto limpio versus ASR para distinguir responsabilidades.
5. Exportar ONNX, probar CPU/quantización y paridad con cabeza y tokenizador completos; medir PSS, batería, temperatura y p50/p95 concurrentes con HFP/Whisper. [ORT mobile](https://onnxruntime.ai/docs/tutorials/mobile/). Objetivo a comprobar: clasificación con menos de un segundo adicional; **no medido todavía**, no garantía E2E.
6. Diario privado acotado de revisiones y decisiones antes de afirmar alerta progresiva. Mantener SHADOW hasta superar la puerta. Ninguna tasa de acierto sobre datos chinos o sentimiento valida fraude español.

## Key Learnings:
1. Una alerta precautoria contextual y una petición comprobada deben tener motivos y estados distintos.
2. El límite de 128 tokens de MiniLM puede eliminar la evidencia final si no se mide cobertura.
3. La mejor arquitectura recomendada no equivale a un checkpoint ganador probado en nuestros audios.
