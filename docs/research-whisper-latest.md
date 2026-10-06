# Whisper reciente: precisión en español telefónico y feature-first

**Corte de investigación: 2026-10-04.** Se consultaron Consensus (search + fetch
antes de citar), SciSpace, artículos originales, repositorios de los autores y
model cards/configs. No se descargaron pesos, instalaron runtimes, enviaron
audios ni modificaron firmware/Android. Esta revisión no pretende que una
búsqueda indexada enumere exhaustivamente todos los trabajos publicados.

## Conclusión ejecutiva

**No hay evidencia revisada que justifique reemplazar inmediatamente el camino
actual por un Whisper “más nuevo” y prometer mejor español telefónico en A71.**
Las novedades relevantes existen, pero sus garantías pertenecen a otros
idiomas, dominios, frontends, arquitecturas o dispositivos. La prioridad sigue
siendo exactitud: corpus local consentido, referencias exactas y adaptación al
canal antes de optimizar publicación en tiempo real o conectar un LLM.

La recomendación es comparar **small multilingüe completo**, después **small
adaptado al canal español/8 kHz conservando arquitectura**, y solamente como
experimento separado **turbo multilingüe/LatAm con frontend 128**. Es un orden de
pruebas, no una promesa de que cualquiera mejore el resultado.

## 1. El contrato que no puede romperse

El proyecto produce MEL1/profile1: PCM mono 8 kHz → resampling lineal 2× a
16 kHz → FFT400/Hann periódico/hop160 → Slaney80 → log10 potencia con piso
1e-10 → q8 en pasos1/16 → normalización móvil por ventana. El runtime JNI
valida 80×3000 y modelo multilingüe con 80 bandas. **MFCC13/40, embeddings
genéricos o un tensor de otra proyección no sustituyen estas features.**

| Familia | Entrada verificada | Implicación |
|---|---|---|
| small y familia clásica usada aquí | 80 mel, 16 kHz, FFT400/hop160 | Comparación compatible con profile1; adaptar pesos no obliga a cambiar feature-first |
| large-v3-turbo | 128 mel, 16 kHz, FFT400/hop160 | Otro perfil completo, no un archivo de pesos intercambiable |
| distil-large-v3.5 | familia large-v3; modelo declarado inglés | No candidato de español aunque su runtime sea compatible con Whisper |

Fuentes: [config frontend small](https://huggingface.co/openai/whisper-small/raw/main/preprocessor_config.json),
[frontend turbo](https://huggingface.co/openai/whisper-large-v3-turbo/raw/main/preprocessor_config.json),
[config turbo](https://huggingface.co/openai/whisper-large-v3-turbo/raw/main/config.json),
[model card Distil-v3.5](https://huggingface.co/distil-whisper/distil-large-v3.5).

La API upstream **sí** permite external mel de 128 cuando coincide con las
bandas del modelo: `whisper_set_mel_with_state` verifica
`n_mel == model.filters.n_mel`. El comentario “must be80” del header no debe
confundirse con una limitación real de toda la biblioteca; la restricción80
actual está además explícita en nuestra integración. [Implementación pin1.7.6](https://raw.githubusercontent.com/ggml-org/whisper.cpp/v1.7.6/src/whisper.cpp).

**Migrar a128 exige** nuevo banco de filtros/goldens ESP32, identidad de perfil,
codec/bounds/assembler dimensionados, normalización y JNI específicos, control
de incompatibilidad y presupuesto SPP medido. Proyectar a80 pierde información:
no se recuperan128 bandas mediante padding o interpolación de80. Datos q8 sin
comprimir pasarían de8000 a12800B/s (100fps); la tasa Rice real debe medirse,
no asumirse proporcional. No implementar esta migración en la revisión.

Resampling8→16 cumple formato, **no restaura banda acústica perdida**. Evaluar
también dominio: habla leída/Common Voice no equivale a SCO/CVSD, conversaciones
latinoamericanas, doble compresión o ruido real. Conservar un baseline con el
frontend exacto producido por el ESP32, no entrenar/evaluar silenciosamente con
otro resampler. Estas son condiciones experimentales propuestas, no resultados
publicados de nuestra aplicación.

## 2. Trabajos recientes: qué prueban realmente

| Trabajo y fecha comprobada | Aporte | Límite para este proyecto |
|---|---|---|
| **NPUsper**, 2026-07-01, preprint | Evita cómputo redundante/padding; detecta patrones de atención y usa unrolling de decoder para NPU | Galaxy S25/Snapdragon X Plus, principalmente Whisper base y TED-LIUM/Meanwhile. OpenCL y ONNX/QNN son otra integración; no prueba español8k/A71CPU. Licencia reutilizable del repo no verificada |
| **ASKD-Whisper**, v1 2026-01-08; v2 2026-06-01, preprint | Distilación adaptativa, encoder congelado y decoder ligero personalizado | Datos esencialmente ingleses; latencia en A10080GB, greedy/batch1. No es un GGML pequeño directamente intercambiable; español, licencia de pesos y compatibilidad pendientes |
| **WhisperRT**, v1 2025-08-17; v2 2026-04-05, preprint | Encoder causal, alineación y fine-tuning para streaming | Requiere entrenamiento y decoder/cache propios. En MLS español large-v2 reporta WER10.55 frente9.98 de Ufal-Whisper: más nuevo no gana automáticamente precisión. No telefonía8k |
| **BaldWhisper**, 2025-10, preprint | Pruning/merge de capas y compresión de embeddings en escenario escaso | Bambara32h y MacBookAirM1; no extrapolar velocidad/calidad a español ni asumir soporte whisper.cpp de arquitectura modificada |
| **WhisTLE**, 2025-09, preprint | Adaptación textual con representaciones latentes/TTS; restaura encoder original al inferir | Puede inspirar adaptación de vocabulario, pero no corrige por sí sola el canal telefónico; no adoptar sin checkpoint/licencia/evaluación adecuados |
| **Calm-Whisper**, 2025-05-19, preprint | Fine-tuning selectivo de heads para reducir alucinaciones no-speech | large-v3/UrbanSound y LibriSpeech; no demuestra restaurar palabras españolas o negaciones en conversaciones8k |

Fuentes primarias:
[NPUsper paper](https://arxiv.org/html/2607.01108v1), [repo autores](https://github.com/npusper/NPUsper);
[ASKD v2](https://arxiv.org/html/2601.19919v2);
[WhisperRT v2](https://arxiv.org/html/2508.12301v2);
[BaldWhisper](https://arxiv.org/abs/2510.08599);
[WhisTLE](https://arxiv.org/html/2509.10452v1);
[Calm-Whisper](https://arxiv.org/html/2505.12969v1).

**Precisión sobre cifras:** los máximos speedup del abstract no son benchmark
de nuestro teléfono. NPUsper tiene también un suplemento CPU, pero en equipos
S25/XPlus, no A71. ASKD cambió de título respecto de su primera versión
FastWhisper; citar v2 evita mezclar resultados/versiones. Ninguno se instala en
esta tarea. Las licencias de artículos no conceden automáticamente licencia de
código/pesos.

## 3. Distilación, turbo y streaming: descartes razonados

- **Turbo oficial** tiene809M parámetros, encoder32 capas y decoder reducido
  a4, licenciaMIT y capacidad multilingüe. “Más rápido que large-v3” no significa
  más liviano/rápido que small244M en A71. La reducción del decoder no elimina
  el coste del encoder. [Card oficial](https://huggingface.co/openai/whisper-large-v3-turbo).
- **Distil-large-v3.5** declara familia inglesa y756M parámetros. Descartado
  como reemplazo español; no interpretar sus WER en inglés como evidencia
  multilingüe. [Card oficial](https://huggingface.co/distil-whisper/distil-large-v3.5).
- **NAVER Multilingual DistilWhisper** (ICASSP2024) añade expertos/router a
  small; sus ocho idiomas experimentales son ca/cs/gl/hu/pl/th/ta/uk, no es.
  No es el mismo producto que distil-whisper ni una arquitectura vanilla
  garantizada por nuestro converter. [Paper](https://arxiv.org/html/2311.01070v2),
  [repo autores](https://github.com/naver/multilingual-distilwhisper).
- **SimulStreaming** actual ofrece AlignAtt y está bajoMIT; versiones antiguas
  fueron no-comerciales, por lo que hay que fijar revisión/licencia, no copiar
  un release histórico asumiendoMIT. Se apoya en torch y se orienta aGPU;
  sirve como referencia de política, no como módulo Android/C++ ya listo.
  [Repo](https://github.com/ufal/SimulStreaming),
  [licencia actual](https://raw.githubusercontent.com/ufal/SimulStreaming/main/LICENCE.txt).
- **WhisperRT** distingue derivacionesMIT y código originalCC-BY-NC4.0:
  investigación posible, no asumir reutilización comercial permisiva.
  [Licencia de autores](https://raw.githubusercontent.com/tomer9080/WhisperRT-Streaming/main/LICENSE).
- **Cuantización** no tiene beneficio universal. Una ejecución local q5_1
  más lenta y con omisiones no demuestra que toda cuantización falle, pero sí
  impide elegir ese checkpoint por tamaño o mean_logprob. Necesita gate propio.
- **Reducción de audio_ctx** no equivale a streaming entrenado. En pin1.7.6
  encoder consume 2×ctx frames mel y no_timestamps puede avanzar30s; jamás cubrir
 27.98s con ctx1000/20s. Mantener cobertura total antes de comparar velocidad.

## 4. Tres candidatos prácticos, con gates

### A. Small multilingüe completo: candidato inmediato de control

Arquitectura80mel, licenciaMIT, disponible localmente. Comparar greedy1/beam3/
beam5, **contexto completo**, misma matriz/hash y temperatura0 sin fallback,
idiomaes, sin prompt que copie el guion. Medir negaciones/números/omisiones y
latencia por etapas. Puede no ser suficiente: no declarar ganador por una llamada.
Referencia de arquitectura/licencia: [OpenAI Whisper](https://github.com/openai/whisper).

### B. Small adaptado a español telefónico: candidato prioritario de tesis

Fine-tuning o LoRA fusionada **sin cambiar arquitectura**; entrenar fuera del
teléfono con features80 generadas por el contrato real, pares de texto
corregidos, variación regional/canal y ejemplos negativos/no-speech. La
adaptación de dominio es plausible, no garantía. Dividir por hablante/llamada
antes de augmentar; mezclar habla general para evitar olvido; no entrenar
solo con pseudoetiquetas confiadas o el guion de prueba. Converter pin/roundtrip
GGML e inferencia externalmel deben verificarse tras fusionar adaptadores.

BaseMIT; derechos/consentimiento/licencia de datos y adaptadores se verifican
independientemente. WhisTLE y distilación informan diseño, no obligan a adoptar
sus arquitecturas. Para este teléfono, preservar small tiene menos incertidumbre
de integración que NPU/encoder causal. **Esto es recomendación de ingeniería.**

### C. Turbo oficial y turbo-LatAm: candidato exploratorio, otro perfil

Usar primero como control de exactitud offline, no sustituir producción.
La card del autor `marianbasti/whisper-large-v3-turbo-latam` declaraMIT y
fine-tuning CV17 español filtrando acentos deEspaña; reporta15.44→7.80%WER en
3952 muestras de ese conjunto. Resultado autodeclarado, **no** telefonía
latinoamericana8k ni validación independiente; pin/hash/split deben auditarse.
[Card de autor](https://huggingface.co/marianbasti/whisper-large-v3-turbo-latam).

128mel y coste809M exigen evaluación de RAM/carga/temperatura/encoder y nueva
cadenaESP32→SPP→Android con perfil explícito. Solo si mejora el corpus de canal y
el hardware sostiene el presupuesto se propone migración; no cambiar80→128
solo porque el nombre diceTurbo. No pesos descargados aquí.

## 5. Confianza: API disponible no implica calibración

`token.plog`, promedio de logprob y no_speech sirven como **diagnósticos**,
no P(texto correcto), P(estafa), ni certeza de omisiones. Un transcript truncado
puede tener logprob alta. Mantener `calibrated=false` hasta estudiar calibración
en el dominio y modelo/decoder concretos.

Dos trabajos2025 distinguen el problema:

1. **Aggarwal et al., ICASSP2025**, propone una función entrenada de confianza
   audio+hipótesis, no reinterpretar el score bruto deWhisper.
   DOI10.1109/ICASSP49660.2025.10888254;
   [paper](https://arxiv.org/abs/2502.13446).
2. **Huo/Zhang/Tang, ASRU2025**, analiza errores sobreconfiados con ruido y
   calibración posthoc. Sus mejorasECE en R-SPIN no validan un umbral español
   telefónico ni una probabilidad de fraude.
   [paper](https://arxiv.org/abs/2509.07195).

Propuesta de evaluación: corrección token/palabra alineada, reliability plots,
ECE/Brier/NCE o riesgo-cobertura de abstención, separados por canal/SNR/hablante.
Calibrar en dev, congelar umbrales y medir test no visto. No_speech mide otra
variable; la media de tokens emitidos no mide palabras omitidas. Nunca usar
scores ASR como único soporte de acusaciones o clasificación futura.

## 6. Próximo experimento, antes de LLM

1. Referencias **verbatim** locales, separando lectura exacta y conversación
   libre; WER/CER solo donde existe verdad alineada. Reportar números bajo
   normalización textual y equivalencias numéricas explícitas; aparte evaluar
   contenido crítico sin ocultar negaciones.
2. Corpus test consentido y separado por hablante/llamada: silencios iniciales,
   ruido, conversaciones8k, habla espontánea, acentosLatAm, nombres y montos.
3. Baseline smallfull/contexto completo y tres estrategias de búsqueda;
   repetir con orden contrabalanceado y métricas de carga/encoder/decoder,
   RAM y estado térmico. No elegir por score bruto ni RTF de otro dispositivo.
4. Si el gap de dominio persiste, experimentoB. Turbo128 es experimentoC separado
   con gate frontend/transport antes de hardware. Streaming se evalúa después
   con latencia por palabra y estabilidad/deduplicación, no TTFT aislado.
5. LLM únicamente tras verificar ASR; preservar incertidumbre/segmentos perdidos
   y no “corregir” palabras inventando contexto de fraude.

## Trazabilidad de búsqueda

Consensus fetch completado para NPUsper, ASKD, WhisperRT, WhisperFlow,
BaldWhisper y los dos trabajos de confianza antes de utilizarlos. Algunas
búsquedas adicionales devolvieron rate-limit; SciSpace complementó, y se
descartaron coincidencias sobre *voz susurrada* o *confianza del hablante* que
no tratan exactitud del modelo Whisper. Abstracts/speedups no sustituyen lectura
de setup experimental. JSON de soporte local: `firmware/build/research-whisper.json`.
