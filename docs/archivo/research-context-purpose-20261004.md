# Investigación: propósito de llamada, evidencia contextual y detección temprana

Consulta de PDFs, repositorios y páginas primarias: **2026-10-04**. Se utilizó también Consensus para localizar literatura y se recuperaron los registros completos antes de citarlos. No se enviaron textos privados, no se descargaron modelos/datasets y no se alteraron firmware/app. Documento de investigación, no validación ni garantía de detector.

## Mejor dirección para esta tesis

**Recomendación de arquitectura, no ganador medido:** encoder español/multilingüe pequeño ajustado para reconocer **hechos y propósito**, política contextual incremental revisable y estado explícito de incertidumbre. Primera comparación práctica: MiniLM multilingüe + ajuste/cabeza multietiqueta (SetFit cuando resulte apropiado); mmBERT-small como alternativa. La calidad de sus etiquetas retenidas y coste concurrente en A71 decidirán, no una tabla de leaderboard general.

Un LLM puede servir de profesor/ayuda de anotación y para generar ejemplos públicos auditados; no debe ser el único anotador ni recibir nuestras llamadas privadas. Su ejecución continua por fragmento no es necesaria. La línea base de reglas SHADOW aporta controles, pero no sustituye entrenar y evaluar el componente semántico.

## Cuatro trabajos prioritarios y qué demuestran

### 1. Primitivas semánticas — ACL Findings 2026, julio

[Artículo](https://aclanthology.org/2026.findings-acl.1025/) · [PDF](https://aclanthology.org/2026.findings-acl.1025.pdf).

Separa detección de señales y combinación lógica; utiliza supervisión/variaciones asistidas por LLM y Bert-base-chinese. Evaluación sobre llamadas chinas de reclutamiento: corpus real privado y SynthScamCall; F1 real publicado 0.578 para la configuración Qwen3-max. Aporta una estructura adecuada para nuestro extractor de hechos, no un modelo español listo. Los autores reconocen ruido de anotación LLM y limitación de dominio/idioma. No presenta prueba A71 ni demora respecto al inicio real de fraude; no hallé enlace verificable de código/pesos propios en PDF o búsqueda exacta. Publicación ACL CC-BY4.0 no establece licencia de artefactos inexistentes. **Uso:** adaptar metodología, entrenar señales españolas y registrar soporte. No trasladar reglas de reclutamiento chino a banca española.

### 2. Reglas expertas + LLM — EMNLP Findings 2025, noviembre

[Artículo](https://aclanthology.org/2025.findings-emnlp.270/) · [PDF](https://aclanthology.org/2025.findings-emnlp.270.pdf) · [dataset del autor](https://github.com/WsgDcb/SynthCallScam_Dataset).

Combina características sospechosas y normales, reflexión y decisión. Pruebas chinas; datos reales privados. La tabla principal obtiene F1 real ~0.466–0.476, frente a resultados sintéticos mayores; no equivale a rendimiento universal. Usa APIs Qwen-long/DeepSeek/ERNIE y entrenamientos RTX3090, no inferencia telefónica local demostrada. El repositorio público contiene README y ZIP sintético; API GitHub `license=null` y raíz sin LICENSE visible. No se verificaron pesos entrenados ni un pipeline reproducible completo. **Uso:** diseñar negativos benignos, finalidad y contexto alternativo; aclarar permisos del dataset antes de incorporarlo. Evitar múltiples prompts remotos por cada revisión de llamada. Texto públicamente descargable no prueba licencia de reutilización.

### 3. StreamFraudNet — preprint arXiv:2609.20223v1

[Texto completo](https://arxiv.org/html/2609.20223v1) · [registro/PDF](https://arxiv.org/abs/2609.20223).

Opera sobre waveform 16kHz con Wav2Vec2, BiLSTM y agregación: ventana10s, actualización2s en experimento inglés sintético; comparación adicional mandarín. Cabeza0.953M, **pipeline completo95.325M**, no una red submillón autónoma. Los autores reconocen que etiquetas de llamada no validan localización de fraude y que las pruebas de prefijos no miden retraso desde evidencia fraudulenta. Latencias/RTF son servidores/laptops, no ESP32 ni A71. No encontré repo/pesos/dataset propio enlazado y verificable; licencia CC-BY4.0 del preprint no los suple. **Uso:** baseline de ventanas/prefijos y diseño de actualización, no reemplazo directo del MEL1. Upsampling de telefonía8k a16k no restaura banda ausente; necesita experimento de dominio. Su AUC sintético no acredita una alerta validada de fraude real español.

### 4. Corpus honeypot real — preprint arXiv:2609.29528v1

[Texto completo](https://arxiv.org/html/2609.29528v1) · [registro/PDF](https://arxiv.org/abs/2609.29528).

Describe10,015 llamadas entrantes reales, etiquetas automatizadas con corroboración humana y splits por caller. Detectores entrenados en sintético pierden mucha precisión al transferir: F1 reportado0.02–0.40. Esto refuerza exigir pruebas reales, pero etiquetas silver/honeypot y sesgo de tráfico no son verdad perfecta. El subset público descrito excluye llamadas legítimas; no sirve solo para estimar falsos positivos de población general. Declara datos CC-BY-NC, audio bajo acuerdo y pipeline de colección retenido; PID pendiente. No pude verificar URL operativa de entrega de datos/código: **release declarado, acceso reproducible no confirmado**, no anunciarlo como descarga disponible. **Uso:** protocolo caller-disjoint, auditoría de etiquetas y prueba de transferencia; no afirmar validación española ni reproducir benchmarks con un subset distinto.

## Robocall, voz sintética y fraude son objetivos diferentes

Una grabación de voz humana puede ser robocall; un operador humano puede cometer fraude; una voz TTS puede dar información legítima. Proponer ejes separados:

1. **Automatización/pregrabación probable**, apoyada por patrones acústicos/turnos y datos específicos.
2. **Voz sintética/replay probable**, si se entrena/valida contramedida acústica dedicada.
3. **Propósito y solicitud contextual:** acción, objeto, destinatario, presión y finalidad verificable/desconocida.
4. **Sospecha de engaño**, combinación revisable de hechos; no veredicto legal ni fraude confirmado.

[ASVspoof2021 oficial](https://www.asvspoof.org/index2021.html) ofrece datos bona-fide/spoof y baselines LFCC/CQCC/GMM/LCNN/RawNet2; datos publicados bajo Open Data Commons Attribution. [Repositorio oficial](https://github.com/asvspoof-challenge/2021) es referencia reproducible de spoofing, no etiquetas de fraude/robocall. Licencia de datasets y de cada implementación deben verificarse separadamente; API GitHub no detectó licencia global del repo. MFCC/log-Mel del ESP32 sirven para un detector acústico entrenado con contrato correspondiente, no contienen automáticamente intención ni sustituyen transcripción semántica.

## Qué debe etiquetar y probar la tesis

**Anotación propuesta:** propósito declarado/no verificado; acción solicitada; objeto (credencial, código, pago, datos, acceso remoto); actor/destinatario; petición actual vs cita/historia/consejo/hipótesis; negación; identidad alegada; amenaza/secreto/urgencia; soporte textual y tramo fuente; calidad/cobertura y revisión ASR. Distinguir verdad de guion, sospecha observable y fraude externo verificado. No convertir «menciona contraseña» o «pide pago» en etiqueta automática de delito.

Entrenar múltiples hechos con una pasada del encoder y alimentar un estado que reemplace revisiones, conserve UNKNOWN y permita retractar. La reconstrucción contextual de una palabra queda hipótesis, no sonido observado. No inventar dígitos/negación ni atribuir una petición al hablante actual cuando cita a otro.

**Test retenido:** familias de guion, hablantes y llamadas separados; todos sus prefijos/TTS/paráfrasis/errores en el mismo split. Incluir llamadas benignas bancarias/facturas, referencia vs OTP, consejos de seguridad, citas de estafadores, negación perdida, petición cortada, finalidad aclarada después, fraude sin palabras típicas y «no es estafa» seguido de solicitud real. Etiquetar momento de evidencia suficiente para medir aviso útil, no solo F1 de llamada completa.

**Métricas:** precisión/recall de hechos y negación; falsos avisos por llamada/hora; latencia desde evidencia audible, retractaciones, abstención y calibración separada. Comparar reglas SHADOW, encoder supervisado y eventual ayuda LLM sobre exactamente el mismo test. Ninguna fuente revisada demuestra ya el mejor detector español sobre audio8k ruidoso en A71.

**Coste real:** sin API por fragmento; CPU semántico inicial1thread, pending latest-only por generación/revisión y sin bloquear receiver. Medir después de ASR o en períodos ociosos para no competir con Whisper CPU8. La aceptación de7–8s ASR no elimina ventana/cola ni garantiza alerta en7–8s. Medir memoria pico, carga, temperatura y degradación ASR antes de instalar encoder; exportar ONNX/INT8 con paridad, no suponer ahorro4× de todo el modelo.

## Registro de búsqueda y límites

Consensus search/fetch confirmó registros de ACL2026 y CHI2025, pero se prefirieron PDFs/páginas del autor para afirmaciones. Registro recuperado de [ACL2026 en Consensus](https://consensus.app/papers/targeting-the-needle-ignoring-the-haystack-anchoring-wu-su/300f076251ef56a7a0f40ba5145c7a40/) y [CHI2025](https://consensus.app/papers/it-warned-me-just-at-the-right-moment-exploring-llmbased-shen-yan/e163a5881bbd5cc3a7945e20ac883ea7/). No usar abstracts de buscador con cifras llamativas como prueba de despliegue ESP32: requieren método completo, artefacto y benchmark verificables. Disponibilidad/licencias aquí observadas pueden cambiar; fijarlas antes de reutilización.

## Key Learnings:

1. El respaldo más pertinente es reconocimiento supervisado de evidencia más decisión contextual, no una lista de palabras ni un LLM universal sin evaluación.
2. Prefijos actualizados antes del fin no equivalen a demora medida desde el inicio del fraude.
3. Un repo sintético público, datos reales privados y etiquetas spoofing sirven a tareas diferentes y no acreditan detector español funcional.
