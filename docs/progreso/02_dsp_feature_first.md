# 02 — DSP en ESP32 y entrada externa de características

> Alcance de publicación: este hito documenta cambios y pruebas ejecutados en el workspace de desarrollo. La implementación y los fixtures privados pueden no estar publicados en estos commits; los comandos requieren el código y entorno correspondientes, no se certifica reproducción desde un clon limpio.


## Primer contrato acústico

El incremento `stage1-v1` exploró log-mel y MFCC sobre PCM16 mono 8 kHz: ventana Hann simétrica de 200 muestras, salto 80, FFT 256, 26 bandas HTK, log natural y DCT-II ortonormal de 13 coeficientes. RMS se calcula sobre muestras sin ventana. ESP-DSP se fijó a **1.7.0**; tareas y colas separadas evitan que el extractor bloquee el callback o consuma la cola de otro módulo.

Este contrato sirve para investigación acústica. **No es la matriz que espera Whisper** ni un detector de fraude entrenado. MFCC/log-mel no expresan por sí solos intención, negación o suplantación.

## Contrato feature-first Whisper

Se implementó un frontend independiente, compatible con el modelo multilingüe de 80 bandas:

| Elemento | Contrato |
|---|---|
| Fuente | PCM16 mono 8 kHz, normalización /32768 |
| Remuestreo | Interpolación lineal determinista 2× hacia 16 kHz |
| STFT | FFT 400, Hann periódica, salto 160, ventanas centradas |
| Mel | Slaney 80 bandas; filtros oficiales Whisper |
| Transmitido | `log10(max(energía, 1e-10))`, antes de clamp global |
| Cuantización | q8, reconstrucción `q/16 - 10` |
| Android | Clamp a máximo global −8; `(log + 4)/4`; matriz mel-major |

Remuestrear no recupera información por encima de 4 kHz. El padding se aplica en dominio log antes de normalizar, con duración válida separada. No interpolar 80 a 128 bandas para modelos incompatibles.

## MEL1 y compresión

MEL1 usa cabecera little-endian de 32 bytes con boot/sesión, offset fuente, tasa, perfil, bandas, codec, flags y CRC32. Los offsets avanzan en muestras fuente reales; gaps reinician continuidad y no se presentan como silencio genuino.

Rice predictivo adaptativo se eligió frente a delta4 por mejor tasa en fixtures: aproximadamente 5,2 kB/s frente a 7,6 kB/s. **Rice es sin pérdida de la matriz ya cuantizada; q8 sí introduce error numérico.** Cada bloque reinicia predictores para limitar propagación de pérdidas.

Componentes: `firmware/main/whisper_frontend.c`, `whisper_transport.c`, codecs MEL y `MelStreamFramer.kt`/ensamblado Android. Golden vectors C/Python/Kotlin verifican frontend, CRC, fragmentación y reconstrucción.

## Evidencia y límites

Primeros gates: nueve casos frontend y goldens de codec, error máximo de normalización 0,0078125 en fixtures. Selftest real optimizado: error FFT aproximadamente 5,64e−6 y mel 9,54e−7. Son tolerancias numéricas, no WER.

La demanda reducida hace viable probar HFP concurrente, pero no garantiza margen RF universal. No transmitir PCM completo simultáneamente con MEL como si fuera gratuito. Reproducir con fixtures sintéticos, mismos filtros/remuestreo y límites de inicio/EOS; comparar matriz antes de interpretar errores ASR.

Fuentes: [ESP-DSP 1.7.0](https://github.com/espressif/esp-dsp/tree/v1.7.0), [frontend oficial Whisper](https://github.com/openai/whisper/blob/main/whisper/audio.py). La licencia y procedencia de dependencias deben conservarse.
