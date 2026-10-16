# Whisper CPU: selección segura en ejecución

## Alcance y contrato

Se mantiene whisper.cpp **v1.7.6**, archivo oficial autenticado por SHA256
`166140e9a6d8a36f787a2bd77f8f44dd64874f12dd8359ff7c1f4f9acb86202e`.
No cambian modelo, MEL1, frontend, idioma español, beam 5, temperatura 0, cuatro
hilos como máximo ni ventanas/contexto. No se incorporan GPU, OpenMP, KleidiAI,
cuantización de pesos ni dependencias nuevas.

Tres archivos implementan el cambio:

1. `aplicativo/app/src/main/cpp/CMakeLists.txt`: shared libraries,
   `GGML_BACKEND_DL=ON`, `GGML_CPU_ALL_VARIANTS=ON`, `GGML_NATIVE=OFF` y
   `GGML_CPU_ARM_ARCH=""`. Se conserva O3 sin fast-math. Los flags de ISA
   corresponden a cada módulo upstream, **no** globalmente al APK.
2. `aplicativo/app/build.gradle.kts`: `jniLibs.useLegacyPackaging=true` permite
   cargar módulos desde el directorio extraído de bibliotecas de Android.
3. `aplicativo/app/src/main/cpp/whisper_jni.cpp`: carga única por proceso antes
   de abrir cualquier modelo, usando el directorio absoluto obtenido con
   `dladdr` sobre la propia biblioteca JNI. Se rechazan rutas dentro del ZIP,
   ausencia del módulo baseline y overrides `GGML_BACKEND_PATH`.

## Selección y fallback

El APK debe contener `libcall_whisper.so`, `libwhisper.so`, `libggml.so`,
`libggml-base.so`, `libc++_shared.so` y estos cuatro módulos ARM64:

| Módulo | ISA/kernels |
|---|---|
| `libggml-cpu-android_armv8.0_1.so` | ARMv8-a portable |
| `libggml-cpu-android_armv8.2_1.so` | dot-product |
| `libggml-cpu-android_armv8.2_2.so` | dot-product + FP16 vectorial |
| `libggml-cpu-android_armv8.6_1.so` | anteriores + i8mm |

Antes de invocar el selector upstream se exigen **los tres** bits HWCAP:
`FPHP`, `ASIMDHP` y `ASIMDDP`. Sin cualquiera de ellos se carga únicamente
el módulo baseline mediante su ruta absoluta. Esto compensa que el scorer
FP16 upstream comprueba FPHP escalar, no ASIMDHP vectorial. El scorer oficial
selecciona i8mm solo si HWCAP2 lo permite; sus detectores se compilan sin los
flags avanzados del kernel. Si la selección no registra un dispositivo CPU,
se intenta baseline explícito; si también falla, Java recibe una excepción
antes de inicializar el modelo, no un abort intencional.

No se descargan/cargan módulos desde el directorio del modelo, CWD ni rutas
aportadas por llamadas. No se descargan backends ya registrados: motores vivos
pueden conservar referencias a ellos. `WHISPER_CPU` registra capacidades y
features compiladas del backend, nunca nombres de archivos de audio, modelos
ni transcripciones. Las verificaciones estáticas incluyen cada combinación
con un bit requerido ausente.

## Validación y límites

Gate de entrega: tests JVM y APK debug/instrumentation; inspección del ZIP
para todos los módulos; SONAME/NEEDED y símbolo `ggml_backend_score`; revisión
de `compile_commands.json` para baseline ARMv8-a y flags especializados solo
en sus variantes. Los detalles medidos del build se agregan abajo.

El A/B de hardware pertenece al coordinador: misma fixture MEL1 sintética,
modelo y hash, parámetros, duración y condiciones térmicas; procesos nuevos
para cada APK. Comparar carga, encoder/decoder y tiempo total, además de texto
y negaciones críticas. FP16 cambia el redondeo, así que velocidad no reemplaza
el gate de exactitud. No se afirma una mejora de latencia sin medirla.

Esta optimización reduce tiempo de cómputo, **no elimina** por sí sola la espera
de acumular una ventana de 30 s. Streaming parcial, solapamiento/deduplicación
y política de publicación son decisiones separadas.

## Resultado de build, 2026-10-04

`testDebugUnitTest`, `assembleDebug` y `assembleDebugAndroidTest`: **PASS**
(3 min 21 s; 41 tests JVM, cero fallos/errores). No se ejecutaron tests de
instrumentación ni inferencia en un dispositivo en esta tarea.

- APK SHA256: `bea990c851cffce9c1231d1ca2c2468c31390be1cb07a471a668723cde15bd89`.
- ZIP: los nueve componentes requeridos están presentes; módulos comprimidos.
  Manifest generado: `android:extractNativeLibs="true"`.
- `llvm-nm`: los cuatro módulos exportan `ggml_backend_score`.
- `llvm-readelf`: dependencias requeridas presentes en APK o bibliotecas Android
  de sistema; los módulos CMake MODULE no llevan SONAME, esperado.
- Comandos reales incluyen `--target=aarch64-none-linux-android24` y, por
  variante, `-march=armv8-a`, `armv8.2-a+dotprod`,
  `armv8.2-a+dotprod+fp16`, `armv8.6-a+dotprod+fp16+i8mm`.
  Scorers, código común y JNI no llevan march avanzado; JNI usa O3.
- Artefacto reproducible de inspección:
  `firmware/build/whisper-cpu-runtime/validation.json`; log de build:
  `firmware/build/whisper-cpu-runtime-build.log`.

El probe de configuración upstream emite `Failed to get ARM features` porque
invoca clang sin el target cross en ese subprocess; no es evidencia de un
APK x86: los comandos y binarios Android anteriores fueron inspeccionados.
La selección efectiva, estabilidad y mejora de tiempo en A71 siguen pendientes
del A/B en hardware coordinado por root.

## Fuentes primarias

- [Variantes y requisitos de shared/backend DL, v1.7.6](https://raw.githubusercontent.com/ggml-org/whisper.cpp/v1.7.6/ggml/src/CMakeLists.txt).
- [Flags por variante y detector separado, v1.7.6](https://raw.githubusercontent.com/ggml-org/whisper.cpp/v1.7.6/ggml/src/ggml-cpu/CMakeLists.txt).
- [Scoring ARM y HWCAP, v1.7.6](https://raw.githubusercontent.com/ggml-org/whisper.cpp/v1.7.6/ggml/src/ggml-cpu/arch/arm/cpu-feats.cpp).
- [Carga dinámica, rutas y override, v1.7.6](https://raw.githubusercontent.com/ggml-org/whisper.cpp/v1.7.6/ggml/src/ggml-backend-reg.cpp).
- [Android NDK: detección de capacidades CPU](https://developer.android.com/ndk/guides/cpu-features).
- [AGP: empaquetado JNI y useLegacyPackaging](https://developer.android.com/reference/tools/gradle-api/8.12/com/android/build/api/dsl/JniLibsPackaging).
