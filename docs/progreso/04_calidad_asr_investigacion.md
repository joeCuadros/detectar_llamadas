# 04 — Investigación y evaluación de precisión ASR

> Alcance de publicación: este hito documenta cambios y pruebas ejecutados en el workspace de desarrollo. La implementación y los fixtures privados pueden no estar publicados en estos commits; los comandos requieren el código y entorno correspondientes, no se certifica reproducción desde un clon limpio.


## Método

Se consultaron artículos mediante Consensus/SciSpace y documentación/repositorios primarios; no se afirma revisión sistemática exhaustiva. Se ejecutaron controles sintéticos y replays locales de llamadas, sin subir grabaciones ni usar referencia humana como prompt.

Corpus de desarrollo: **22 fixtures** españoles, dos velocidades TTS, dígitos, negación, ruido, pausas, tono inicial y negativos sin habla. Una voz sintética no representa diversidad telefónica. Una referencia humana disponible se usó para scoring descriptivo; su alineación acústica no está adjudicada independientemente.

## Modelos y compatibilidad

Se compararon Whisper base/small/medium/large-v3-turbo, HiTZ small-es y Canary 180M. Base/small/medium/HiTZ emplean 80 bandas; turbo necesita 128. Canary requiere frontend KNF propio y normalización distinta. **Entrada log-mel no significa intercambiabilidad de matrices.**

En cinco controles sintéticos, HiTZ/Canary mejoraron ciertas métricas estrictas. En la llamada real, HiTZ empeoró y alucinó en negativos; Canary produjo texto vacío en audio completo aunque terminara con EOS. Por ello no se eligió un ganador por TTS o por nombre “español”. Small es un candidato de control de integración menos invasiva, no precisión aprobada.

Diez instrumentaciones móviles completas con base/small: medianas de inferencia **4,795 s / 14,418 s**, RTF ponderado **0,686 / 2,088** en segmentos cortos. No equivalen a latencia de llamada, p95 ni rendimiento térmico prolongado. Tiempos host y móvil se reportan separadamente.

## Controles que evitaron cambios sin evidencia

- En un replay turbo, log-mel float y q8 y dos remuestreadores produjeron exactamente la misma hipótesis errónea. No se probó beneficio suficiente para cambiar frontend; tampoco inocuidad universal de q8.
- Recortar diez segundos de una llamada fue experimento offline, no regla de producción.
- Fragmentos/overlap sin reconciliación pueden duplicar texto y negaciones.
- Auditoría del pin whisper.cpp encontró `no_speech_prob` no válido en esta ruta multilingüe por lectura de una fila no disponible. La integración marca ese diagnóstico **no disponible**, sin modificar decodificación. Media de logprob sigue no calibrada.

## Reproducción y métricas

Probes en `tools/`: `asr_benchmark_suite.py`, `asr_run_whisper_bench.py`, `asr_run_samsung_bench.py`, `asr_canary_probe.py`, `asr_frontend_ab.py`, `asr_segmentation_probe.py`, `asr_silero_segmentation.py`. Inspeccionar `--help`, preparar dependencias/modelos fijados y fixtures propios; artefactos privados originales no se publican.

Pruebas de utilidad reproducibles, sin iniciar llamadas:

```powershell
python -m unittest discover -s tools -p "test_asr_*.py"
```

Se reportan WER estricto y equivalencia numérica separados, cobertura/truncación, texto falso sin habla, memoria y latencia. Ningún score de token equivale a confianza calibrada ni probabilidad de fraude. Última validación de esa ronda: **47 pruebas JVM**, instrumentación externa mel/base/beam5 y construcción correctas; son gates técnicos.

Pendiente: referencias humanas alineadas de varias llamadas/hablantes, negaciones/entidades, calibración y carga sostenida; comparar modelos/quantización sin alterar contratos silenciosamente.

Fuentes: [Whisper](https://arxiv.org/abs/2212.04356), [HiTZ small-es](https://huggingface.co/HiTZ/whisper-small-es), [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx), [Whisper-Streaming](https://arxiv.org/abs/2307.14743).
