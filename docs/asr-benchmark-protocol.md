# Protocolo local de comparación ASR

Suite experimental, no pipeline productivo ni evaluación de fraude. No descarga
modelos, instala voces, inicia llamadas, usa ADB ni sube audios. La voz Sabina
de Windows SAPI debe estar instalada. No poner las referencias en prompts,
contextos, vocabularios ni diccionarios del reconocedor.

## Construcción

Desde `D:\proyectos\proyecto\detectar_llamadas`:

```powershell
python tools/asr_benchmark_suite.py build --out firmware/build/asr-benchmark-20261004
python -m unittest discover -s tools -p test_asr_benchmark_suite.py -v
```

Se requieren `fixtures`, `tts` y `manifest.json` inexistentes; otros actores
pueden conservar `host/models/reports` en la misma raíz. No se sobrescriben.
El manifiesto registra hashes y recetas de ocho
frases por dos velocidades SAPI, más ruido gaussiano determinista seed20261004
SNR15dB, pausa inicial2s y tono sintético440/480Hz con silencio1s. Las frases
incluyen negaciones legítimas, solicitud de OTP/dinero, números, nombres y uso
académico de la palabra fraude. Son pruebas acústicas, **no etiquetas de fraude**.
Cinco fixtures están marcados `samsung_selected`; todos son aptos para host.
Silencio5s y ruido blanco5s seed20261005 son controles negativos sólo host,
con referencia vacía válida. Reportan palabras falsas; WER/CER son indefinidos
(null), no cero ni división por cero. No usar tests Samsung que exigen texto
no vacío para estos controles.

Los WAV fuente mono16k son controles para otros frontends/ONNX. La ruta declarada
reduce por polyphase a8k, usa el helper profile1 linear2x→STFT400/Hann/hop160→
Slaney80→rawlog/q8. Produce FLOAT y q8 mel-major80×3000, paddingraw−10 antes de
clamp por ventana. No se reconstruyen rawlogs desde matrices normalizadas.
El fixture antiguo conserva exactamente su PCM8k; su control16k es linear2x.

Si el asset oficial local SHA-pinned tiene `mel_128`, se calculan matrices
**experimental128_Whisper** desde el mismo PCM8k/STFT y filtrosSlaney128; no se
interpolan80bandas ni se presume compatibilidad con MEL1/profile1/live. Requieren
un modelo/frontend128 separado y compatible. No modifican firmware o Android.

La llamada real está registrada **UNLABELED**. Las matrices y offsets existentes
se conservan. Que se haya leído casi el guion no autoriza WER: hace falta una
transcripción humana literal, alineada al intervalo evaluado. El manifiesto
original final del colector tiene advertencias de arranque/STOP; ver reporte de
reconciliación antes de considerar la validez del intervalo hastaEOS.

## Contrato de resultados externos

Un JSON array, una fila por fixture/configuración:

```json
[{"fixture_id":"legitimate_negation_rate0","hypothesis":"texto reconocido",
  "model":"base","model_sha256":"hash real","decode":{"strategy":"beam","size":5},
  "frontend":"profile1_q8_80","device":"Samsung A71",
  "complete":true,"truncated":false,"failed":false,"real_frames":1234,
  "inference_seconds":4.2,"raw_scores":null,
  "latency_metrics":{"first_provisional_seconds":null}}]
```

`real_frames` debe coincidir con el manifiesto. Esos valores son un ejemplo,
no resultados. Ejecutores deben registrar versión/hash del modelo, runtime,
decoder, idioma, parámetros, threads y máquina; mantener estos controles iguales
cuando se compara una sola variable. No sustituir silenciosamente un modelo por
otro ni comparar conjuntos de fixtures distintos como si fueran equivalentes.

```powershell
python tools/asr_benchmark_suite.py evaluate --manifest firmware/build/asr-benchmark-20261004/manifest.json --runs runs.json --out firmware/build/asr-benchmark-20261004/reports/comparison.json
```

Una captura/inferencia truncada, fallida o con frames distintos **no obtiene una
etiqueta de precisión exitosa**. El reporte distingue fila inválida de errorWER.
Para fixtures reales sin referencia no calculaWER/CER.

## Métricas y límites

- WER estándar: distancia Levenshtein entre tokens; CER sobre texto tokenizado
  unido con espacios. Normalización explícita: minúsculas, sin acentos, elimina
  puntuación. Reportar esta política con las métricas, no ocultarla.
- WER alternativo de números: lexicón acotado cero..diez/quinientos, expansión a
  dígitos (`4729` equivale a cuatro siete dos nueve). `un/una` siguen artículos.
  No es parser general de numerales; no reemplaza el WER estándar.
- Cobertura de negación: presencia lexical de no/ni/nunca/sin; no prueba significado,
  alineación ni robustez ante estafas. No produce decisión o probabilidad de fraude.
- RTF=inferencia/duración del fixture. **No equivale a latencia extremo a extremo**.
  Medir aparte espera de ventana, cola, primer provisional, final y UI/LLM.
- Agrupar microWER/CER por modelo/hash/decoder/frontend/dispositivo. Los scores
  nativos/logprob sin calibración no son probabilidades de exactitud o fraude.
- Una voz sintética y una llamada no establecen generalización. Elegir la mejor
  configuración usando múltiples pruebas y después confirmar en llamadas reales
  nuevas, sin ajustar una implementación a offsets de una única grabación.
