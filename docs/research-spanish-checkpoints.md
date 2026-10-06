# Checkpoints españoles compatibles con el frontend de 80 mel

Verificación: 2026-10-04. Investigación de metadatos y fuentes primarias; **sin descargar pesos, instalar, inferir audio privado ni cambiar producción**. La prioridad es precisión antes de LLM o tiempo real.

## Decisión práctica

Probar primero **HiTZ/whisper-small-es** como control de adaptación lingüística frente a `openai/whisper-small` F16. Como segundo control independiente, **gonznm/whisper-small-es**, con evidencia documental más débil. Ambos conservan arquitectura small estándar, aproximadamente 244M parámetros y80 mel; no requieren interpolar80→128 ni añadir routers. **Ninguno demuestra especialización en llamadas LatAm de 8 kHz**, y no se promete mejora local antes del A/B.

## 1. HiTZ/whisper-small-es — candidato principal

Fine-tuning institucional HiTZ/Aholab sobre Common Voice 13 español leído, resampleado 16 kHz. La tarjeta publica WER 8.2668% propio; su tabla selecciona el resultado de 3000 pasos y el entrenamiento llega a 5000. El encabezado de resultados indica test, mientras la prosa dice evaluación: registrar esa ambigüedad, no equipararlo a nuestro corpus. La tarjeta reconoce limitaciones en ruido, acentos poco representados y conversación rápida. Licencia declarada **Apache-2.0**, permisiva pero distinta de MIT; conservar avisos y atribución. [Tarjeta primaria](https://huggingface.co/HiTZ/whisper-small-es).

Pin HF: `28c4020e5768dd86476ac6577cb98b570a194da1`. Disponible `pytorch_model.bin`, 967102729 B; SHA256 LFS publicado `afbe82ec426523297ff2324bf0d8f890c8d36baaed1f8b02c850948434f54dca`. **El hash, config y tokenizer son idénticos a zuazo/whisper-small-es**: dos repositorios, no dos experimentos independientes. Metadatos consultados por API; el peso no se descargó. [API HiTZ](https://huggingface.co/api/models/HiTZ/whisper-small-es?blobs=true), [API zuazo](https://huggingface.co/api/models/zuazo/whisper-small-es?blobs=true).

El artículo citado por el autor es *Whisper-LM*, de Zuazo, Navas, Saratxaga y Hernáez Rioja, preprint del 30-03-2025. Estudia fine-tuning y fusión de puntuaciones con LM externo. **No atribuir las ganancias del sistema con LM al checkpoint standalone**, ni incorporar ese LM para este control. Consensus search y fetch completados; la fuente primaria es el [artículo](https://arxiv.org/html/2503.23542v1).

## 2. gonznm/whisper-small-es — control exploratorio, no recomendación de despliegue

Fine-tuning de small sobre Common Voice 17 español. Licencia declarada **Apache-2.0**; publica WER 13.4804%, 4000 pasos, learning rate 1e-5 y AMP. Varias secciones de datos/limitaciones siguen incompletas; no documenta suficientemente split, mezcla geográfica ni normalización de evaluación. No comparar numéricamente 13.48 con 8.27 de CV13. [Tarjeta primaria](https://huggingface.co/gonznm/whisper-small-es).

Pin `e4c5d7475ea43cc554ad22c201c70e73863d2d82`. `model.safetensors`, 966995080 B; SHA256 LFS publicado `983c6ff71d2f7eabdd1d6c19e793650d418aeafe68712d3ae81f8fdaf5f6b243`. El vocabulario es semánticamente idéntico al oficial, aunque cambia el hash por serialización; `added_tokens.json` coincide byte a byte. [Metadatos](https://huggingface.co/api/models/gonznm/whisper-small-es?blobs=true).

## Contrato y conversión comprobables

En ambos configs: `WhisperForConditionalGeneration`, 80 mel, hidden 768, 12 capas encoder / 12 decoder, vocab 51865, source positions 1500 y target 448. Preprocesadores: 16 kHz, FFT 400, hop 160, 30 s. Esto verifica **dimensiones**, no equivalencia acústica del resampling lineal desde 8 kHz ni calidad telefónica. [Config HiTZ](https://huggingface.co/HiTZ/whisper-small-es/blob/28c4020e5768dd86476ac6577cb98b570a194da1/config.json), [preprocessor](https://huggingface.co/HiTZ/whisper-small-es/blob/28c4020e5768dd86476ac6577cb98b570a194da1/preprocessor_config.json), [config gonznm](https://huggingface.co/gonznm/whisper-small-es/blob/e4c5d7475ea43cc554ad22c201c70e73863d2d82/config.json).

No GGML ya convertido fue verificado en estos repositorios; sí existe una **ruta oficial de conversión HF** en whisper.cpp fijado a 1.7.6: `models/convert-h5-to-ggml.py`. Usa `WhisperForConditionalGeneration.from_pretrained`, config, vocab/added_tokens y filtros oficiales; renombra tensors al formato GGML y produce F16 por defecto. Safetensors es cargable mediante Transformers compatible; no requiere convertirlo primero a pickle. [Código oficial fijado](https://github.com/ggml-org/whisper.cpp/blob/v1.7.6/models/convert-h5-to-ggml.py).

Conversión futura, solo tras autorización: descargar revisión fijada y verificar SHA; entorno aislado, sin `trust_remote_code`, cargar pesos con mecanismos seguros actualizados; no cargar `training_args.bin`. Preservar tokens multilingües, `max_length=448` y 80 filtros. Verificar carga native, hashes y texto de fixture sintético antes del mismo A/B real. No cuantizar inicialmente: el proyecto ya observó omisiones con Q5_1, que no deben confundirse con adaptación lingüística.

## Descartes y evaluación requerida

`clu-ling/whisper-small-spanish` tiene config small 80 y Apache2, pero tokenizer histórico diferente del oficial (vocab 50257 frente 50258; añadidos 107 frente 1607) y documentación parcial. Se descarta como primer control para evitar confundir cambios de tokens/conversión con mejora acústica. [Repositorio](https://huggingface.co/clu-ling/whisper-small-spanish).

Para validar: misma matriz 80, ventana/contexto, beam 5 / temp 0 / es y dispositivo; medir latencia/RTF, memoria y errores sobre transcripción humana consentida, incluyendo negaciones, números, sustituciones y omisiones. La llamada actual no tiene guion exacto: **sin WER válido**. Corpus de control por hablante/acento/canal separado del ajuste. Si ambos fallan, siguiente hipótesis es adaptación al canal telefónico, no elegir otro checkpoint por su WER publicado. No usar probabilidad media de tokens como precisión calibrada.
