# Siguiente etapa: sospecha contextual progresiva y detector supervisado

Investigación/decisión del 2026-10-04. **Estado: decisión de investigación y plan de evaluación.** La línea base estructurada se compiló, probó e instaló posteriormente; sus recibos y límites constan en [la etapa 18](progreso/18_hechos_fraude_incremental.md). Este documento no convierte esos contratos sintéticos en precisión validada con llamadas. No es SDD ni un informe de aprobación de review; review mode sigue disabled/unmanaged.

## Decisión inmediata

Mantener la captura y Whisper existentes. Fortalecer la clasificación **SHADOW local** mediante un libro de hechos revisable: petición, objeto, finalidad/actor, identidad alegada, urgencia, presión y negación/cita. Contexto incompleto no impide detectar indicios, pero impide convertir su ausencia en legitimidad. No activar bloqueo, no probabilidad de fraude calibrada y no identificación de robocall a partir de texto solamente.

Usar los límites actuales de agrupación: **máximo tres revisiones contiguas y 1800 caracteres**, dentro de misma generación/cobertura conectada. Son límites de coste iniciales, no una ventana óptima demostrada. No atravesar intervalos desconocidos para completar una petición. Evidencia fuera de la ventana puede quedar registrada, pero no vincularla causalmente sin soporte.

El usuario acepta aproximadamente **7–8 segundos de procesamiento ASR**. Eso no garantiza alerta extremo a extremo en ese plazo: también intervienen ventana de audio, cola, revisión y evaluación. El clasificador inicial de reglas debe mantener coste pequeño; no añadir una inferencia pesada que compita con Whisper CPU ocho threads sin mediciones.

## Qué se probó realmente antes

Modelo `MoritzLaurer/multilingual-MiniLMv2-L6-mnli-xnli`, revisión `0a71e92a985b6e1ad1828cf67ce9c459639c1dca`; pesos safetensors verificados SHA256 `91b323ccf247ec1e3b5925d566230bae7c52de8147e6062b42e250089a3fc80b`. Pruebas locales PC/Torch CPU un thread, 28 pares públicos contrastivos con expectativa manual. Formulación detallada **15/28** coincidencias; concisa **14/28**. Las dos omitieron solicitudes explícitas de credenciales y dinero. Son casos de desarrollo, **no precisión de fraude en test retenido** ni resultado móvil. La rapidez en PC no compensa esos falsos negativos.

Recibos locales: `firmware/build/context-research-20261004/probe-fp32/public-cases.json`, `probe-fp32-concise/public-cases.json`, `sanity.json`, `model-download-receipt.json`. Resultados privados quedan separados; no copiar sus textos a documentación pública.

**Por tanto no desplegar NLI-L6 como detector único ni árbitro de las reglas.** Puede conservarse como control experimental futuro si una nueva evaluación de dominio lo justifica. El repositorio del publicador tiene ONNX F32 (~428 MB), no un quantizado oficial validado por nosotros. Gran parte de sus parámetros está en el vocabulario; INT8 de algunos MatMul no garantiza reducir todo a ~107 MB. [Modelo/archivos oficiales](https://huggingface.co/MoritzLaurer/multilingual-MiniLMv2-L6-mnli-xnli/tree/main).

## Contrato de la línea base en progreso

- **Observado vs candidato:** texto crudo permanece intacto. «Contra señas» o «con las señas» puede ser candidato débil a credenciales; nunca una contraseña observada ni causa suficiente de elevar riesgo. No fabricar «no», actor, cuenta o importe.
- **Hechos y soporte:** cada hecho tiene tipo, tramo fuente, revisión, provisionalidad y condición de soporte. Actor/finalidad desconocidos explícitos. Una identidad declarada es alegación, no comprobación.
- **Progresión:** identidad o presión aisladas no prueban fraude; petición directa puede mostrar indicios. Convergencia conectada de petición y otras señales puede elevar sospecha experimental, con limitaciones visibles. No sumar múltiples revisiones del mismo audio como confirmaciones independientes.
- **Revisión/retracción:** sustituir hechos afectados cuando ASR corrige un tramo; permitir bajar riesgo. Una alerta pasada no convierte cualquier texto nuevo en corroboración. Fin de fuente no significa que terminó ASR: esperar estado de resultados drenados para evaluación de llamada cerrada.
- **Negación/cita:** «Nunca comparta su clave» es consejo; «me pidió una clave» puede ser narración histórica. «No se niegue a darme el código» expresa una solicitud. Expresiones «no es una estafa» no anulan demandas posteriores.
- **Insuficiencia:** huecos, texto vacío, provisionalidad, idioma no cubierto o ambigüedad se muestran como límites. «Sin indicios observados» nunca significa «llamada segura».

El enfoque de señales verificables y combinación de evidencia tiene respaldo específico en [Semantic Primitives, ACL Findings 2026](https://aclanthology.org/2026.findings-acl.1025/). Contrastar explicaciones normales para reducir falsos positivos aparece en [reglas expertas + LLM, EMNLP Findings 2025](https://aclanthology.org/2025.findings-emnlp.270/). Estos estudios no prueban el rendimiento de nuestro pipeline español/A71; adoptamos la estructura de evaluación, no sus cifras como garantía.

## Siguiente motor: encoder supervisado multietiqueta

Objetivo: una representación por ventana y varias salidas de hechos, en vez de generación LLM por fragmento o K pares de NLI. La eficiencia final depende de longitud, tokenizador, arquitectura, runtime y calidad; no basta comparar número de parámetros.

Candidatos para comparar **después de construir datos**:

1. `paraphrase-multilingual-MiniLM-L12-v2` o `multilingual-e5-small` + cabeza multietiqueta; posible ajuste SetFit. No interpretar similitud como riesgo ni entailment. [MiniLM](https://huggingface.co/sentence-transformers/paraphrase-multilingual-MiniLM-L12-v2), [E5](https://huggingface.co/intfloat/multilingual-e5-small), [SetFit oficial](https://huggingface.co/docs/setfit/en/index).
2. `jhu-clsp/mmBERT-small` como alternativa moderna multilingüe MIT, 140M; requiere adaptación al dominio y exportación verificada, no es detector listo. [Ficha oficial](https://huggingface.co/jhu-clsp/mmBERT-small).

No añadir Qwen ni un servicio cloud ahora. API local cuesta cero por inferencia, pero anotación, batería, instalación y mantenimiento tienen coste. No ganador seleccionado por esta investigación.

## Propuesta de corpus español y anotación

Crear primero guía de anotación y piloto, luego ampliar según curvas de aprendizaje y errores retenidos. No existe aquí un tamaño mínimo que garantice precisión. Separar **evidencia textual**, **audibilidad** y **verdad de fraude**: una llamada guionada tiene intención conocida por diseño; una real sin verificación no puede recibir verdad de fraude solo por opinión del modelo.

Registro por llamada/prefijo/revisión:

- Identificadores de llamada, hablante, familia de guion, dominio, versión ASR y procedencia real/sintética.
- Acción solicitada y objeto: credencial, código/OTP, dinero, datos personales, enlace, aplicación/acceso remoto, otro/desconocido.
- Actor y destinatario: interlocutor actual, hablante, tercero citado, desconocido. Modalidad: directa, negada, consejo, cita histórica, hipotética o ambigua.
- Finalidad: autenticación, referencia legítima, pago pactado, solicitud no verificada, desconocida; no asumir fraude por mencionar banco/pago.
- Identidad alegada, presión/secreto, urgencia/amenaza; evidencia exacta con span textual y intervalo de fuente disponible.
- Soporte `observed/ambiguous/not_observed/unknown`, cobertura, negación audible/transcrita y grado de acuerdo humano. No forzar `not_observed` cuando hubo hueco.
- Nivel ordinal de **sospecha observable**, separado de etiqueta de fraude real verificada. Registrar cuándo aparece evidencia suficiente por primera vez y cuándo debería retirarse.

Dos anotadores independientes en una muestra piloto, adjudicación de discrepancias y guía versionada. Ajustar política de actor/cita/negación antes de entrenar. No usar un LLM como único juez ni convertir etiquetas sintéticas en verdad de fraude en el dominio.

## Splits y negativos difíciles

Separar train, desarrollo, calibración y test **por llamada, hablante y familia de guion**. Todos los prefijos, revisiones, audios TTS, perturbaciones y paráfrasis del mismo origen permanecen en el mismo split. Reservar también tipos de narrativa/dominio para comprobar generalización. El test adversarial queda congelado y no se usa para elegir una plantilla por caso.

Incluir consejo antiestafa, conversación bancaria legítima, factura esperada, presión benigna, referencias numéricas, OTP vs código de producto, narraciones/citas, preguntas hipotéticas, fragmentos partidos, desaparición de «no», número mal reconocido, transferencia sin palabra dinero, suplantación sin petición todavía y retractación por revisión ASR. Evaluar primero sobre texto limpio y luego con ASR real/perturbado para separar errores de lenguaje y reconocimiento.

Las pruebas sintéticas públicas no contienen grabaciones, nombres, números ni transcripciones privadas. Material real autorizado permanece en almacenamiento local restringido; no se copia a fixtures públicos, repositorio o API. Compartir únicamente ejemplos sintéticos inventados y métricas agregadas. No publicar segmentos reales sustituyendo algunos datos y asumir que quedaron anonimizados.

## Criterios de elección y despliegue posterior

Medir precision/recall de hechos y negaciones, falsos avisos por llamada/hora, alerta temprana a umbral de falsos positivos acordado, abstención, retractaciones y tiempo desde evidencia audible hasta aviso. Reportar por dominio, nivel ASR y fuente real/sintética, con incertidumbre; no solo accuracy global.

Calibrar el clasificador únicamente con datos representativos separados; evaluar Brier/ECE/reliability. No llamar probabilidad de fraude a cosine, logprob ASR o softmax NLI sin validación del objetivo. La [calibración post-hoc](https://arxiv.org/abs/1706.04599) no recupera sonido ausente ni garantiza fuera de distribución.

Para Android: CPU primero con artefacto exportado fijado y paridad F32/INT8. Un worker semántico, un thread inicial, solicitud pendiente **latest-only** por estado/revisión, resultados obsoletos descartados. Ejecutar cuando ASR esté ocioso; inferencia pesada nunca en receiver. Medir PSS pico, temperatura, batería y p50/p95 con Whisper/Silero y llamada activa. Si el clasificador retrasa ASR, reducir trabajo o posponer semántica, no ocultar cola. [Recomendaciones ORT mobile](https://onnxruntime.ai/docs/tutorials/mobile/).

**Puerta de despliegue:** mejora de calidad retenida sobre la línea base, coste móvil dentro del presupuesto acordado y ninguna degradación de captura/ASR demostrada. Hasta entonces SHADOW, sin bloqueo ni alegación de fraude confirmado.

## Key Learnings:

1. La decisión actual fortalece evidencia y revisiones; no convierte el NLI genérico que falló en un detector aprobado.
2. Entrenar hechos multietiqueta exige anotar actor, negación y finalidad, no solamente palabras o fraude sí/no.
3. Separar familias de guion/hablantes evita que prefijos y audio sintético derivados filtren información al test.
