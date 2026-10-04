# Detección progresiva de llamadas sospechosas

Proyecto de tesis: captura de audio telefónico en ESP32, extracción de características acústicas y reconocimiento local en Android, con interpretación contextual progresiva como siguiente etapa.

**Estado documentado: 2026-10-04.** Existe un pipeline funcional de transporte y transcripción; **no existe todavía un detector de fraude validado ni un clasificador instalado**. Las pruebas de integridad y compilación no certifican precisión lingüística.

**Alcance de esta publicación:** documentación curada del workspace de desarrollo. Estos commits no aseguran que toda la implementación descrita, toolchains o fixtures estén publicados; no se verificó un clon limpio. Los comandos siguientes requieren el código correspondiente y su entorno local.

## Pipeline actual

```text
Interlocutor remoto → HFP/SCO → ESP32 clásico
  ├─ PCM fuente → frontend Whisper → MEL1/RFCOMM → Android → Whisper → texto
  └─ PCM fuente → IMA ADPCM → VAD1/RFCOMM → Android → Silero SHADOW

Próximo: revisiones de texto → evidencias/contexto → clasificación progresiva
```

Whisper consume las características originales calculadas en ESP32; Silero consume una copia de waveform decodificada del flujo auxiliar. Silero **no filtra ni recorta** la entrada ASR. La ruta validada captura el audio remoto: no afirmar grabación completa de ambos participantes ni funcionamiento de un micrófono físico conectado al ESP32.

## Avance por etapas

La publicación se organiza en hitos lógicos, sin reconstruir fechas de commits ni presentar experimentos descartados como funcionalidades actuales.

1. [Captura, concurrencia y transporte](docs/progreso/01_captura_audio.md)
2. [DSP y características externas](docs/progreso/02_dsp_feature_first.md)
3. [Whisper local en Android](docs/progreso/03_whisper_android.md)
4. [Investigación y evaluación de precisión](docs/progreso/04_calidad_asr_investigacion.md)
5. [Compatibilidad VAD, ADPCM y cierre de sesión](docs/progreso/05_vad_compatibilidad.md)
6. [Contexto y clasificación de bajo coste](docs/progreso/06_contexto_clasificacion.md)

[Índice, criterios de evidencia y pendientes](docs/progreso/README.md).

## Componentes y entorno

- `firmware/`: ESP-IDF 5.4.1 para ESP32 clásico, Bluetooth Classic HFP + SPP, sin inicializar Wi-Fi en esta configuración.
- `aplicativo/`: Android/Kotlin, JNI y whisper.cpp fijado a 1.7.6; ASR local en español. Modelo desplegado de referencia: Whisper base multilingüe, beam 5.
- `tools/`: probes y pruebas host de características, codecs, ASR y evaluación contextual.
- Silero VAD 6.2.3 y ONNX Runtime Android 1.27.0: observación auxiliar local, no clasificación de fraude.

El ESP32-S3 N16R8 **no sustituye directamente** al ESP32 clásico: carece de Bluetooth Classic/HFP. Un uso futuro como DSP necesita otra ruta de adquisición/conexión. No hay migración S3 validada.

Con ESP-IDF exportado y JDK/SDK Android configurados:

```powershell
cd firmware
idf.py build
cd ../aplicativo
./gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest
```

Los modelos, toolchains y datasets se obtienen aparte; compilar no reproduce automáticamente los experimentos privados ni instala dispositivos. Consultar configuración del proyecto y cada etapa antes de desplegar.

## Límites y siguiente trabajo

La repetición más reciente entregó 3069 frames MEL con EOS y sin huecos observados. El ASR procesó 3000: su regla de cola corta omitió 690 ms. Persisten sustituciones de palabras y latencia; la primera revisión apareció unos 15,94 s después del primer MEL en esa prueba. **Transporte completo no significa transcripción completa ni correcta.**

Prioridades: resolver cola corta con contexto/revisiones, medir precisión de negaciones y cifras, implementar ledger contextual en modo de evaluación y medir coste concurrente en el móvil. No bloquear llamadas ni mostrar probabilidades de fraude sin calibración.

## Privacidad y seguridad

Las grabaciones, transcripciones reales, matrices, logs de dispositivos, credenciales y pesos descargados quedan fuera de la publicación pública. Los experimentos con llamadas se ejecutaron localmente, sin enviar conversaciones a APIs. Antes de instalar/flashear: confirmar llamada inactiva, ausencia de archivos parciales y preservar datos/modelos/NVS; no desinstalar para actualizar.
