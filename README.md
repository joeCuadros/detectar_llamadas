# Detección progresiva de llamadas sospechosas

Proyecto de tesis: captura de audio telefónico en ESP32, extracción de características acústicas y reconocimiento local en Android, con interpretación contextual progresiva como siguiente etapa.

**Estado documentado: 2026-10-04.** Existe un pipeline funcional de transporte y transcripción y un prototipo contextual instalado en modo **SHADOW**; **no existe todavía un detector de fraude validado**. Las pruebas de integridad y compilación no certifican precisión lingüística.

**Alcance de esta publicación:** documentación curada del workspace de desarrollo. Estos commits no aseguran que toda la implementación descrita, toolchains o fixtures estén publicados; no se verificó un clon limpio. Los comandos siguientes requieren el código correspondiente y su entorno local.

## Pipeline actual

```text
Interlocutor remoto → HFP/SCO → ESP32 clásico
  └─ PCM fuente → frontend Whisper → MEL1/RFCOMM → Android → Whisper → texto

Android: revisiones de texto → contexto revisable → detector de patrones de fraude → semáforo y alerta familiar
```

Whisper consume las características originales calculadas en ESP32. La ruta validada captura el audio remoto: no afirmar grabación completa de ambos participantes ni funcionamiento de un micrófono físico conectado al ESP32. Las rutas experimentales retiradas (VAD auxiliar, PCM/UDP, clasificador de reglas, extractor gramatical y motor semántico) se describen en `docs/archivo/` y en la etiqueta `pre-limpieza`.

## Avance por etapas

La publicación se organiza en hitos lógicos, sin reconstruir fechas de commits ni presentar experimentos descartados como funcionalidades actuales.

1. [Captura, concurrencia y transporte](docs/archivo/progreso/01_captura_audio.md)
2. [DSP y características externas](docs/archivo/progreso/02_dsp_feature_first.md)
3. [Whisper local en Android](docs/archivo/progreso/03_whisper_android.md)
4. [Investigación y evaluación de precisión](docs/archivo/progreso/04_calidad_asr_investigacion.md)
5. [Compatibilidad VAD, ADPCM y cierre de sesión](docs/archivo/progreso/05_vad_compatibilidad.md)
6. [Contexto y clasificación de bajo coste](docs/archivo/progreso/06_contexto_clasificacion.md)
7. [Corrección de cobertura de la cola ASR](docs/archivo/progreso/07_cobertura_tail_asr.md)
8. [Eventos aceptados y contexto revisable](docs/archivo/progreso/08_contexto_revisable.md)
9. [Reglas contextuales experimentales](docs/archivo/progreso/09_reglas_contextuales_shadow.md)
10. [Primera llamada contextual y ajuste de demora](docs/archivo/progreso/10_primera_llamada_contextual.md)

[Índice, criterios de evidencia y pendientes](docs/archivo/progreso/README.md).

## Componentes y entorno

- `firmware/`: ESP-IDF 5.4.1 para ESP32 clásico, Bluetooth Classic HFP + SPP, sin inicializar Wi-Fi en esta configuración.
- `aplicativo/`: Android/Kotlin, JNI y whisper.cpp fijado a 1.7.6; ASR local en español. Modelo desplegado de referencia: Whisper base multilingüe, beam 5.
- `tools/`: descarga del modelo Whisper (`download-whisper-model.ps1`).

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

La repetición telefónica de referencia entregó 3069 frames MEL con EOS y sin huecos observados. El ASR entonces procesó 3000 y omitió 690 ms. La etapa 07 corrige esa omisión con finales disjuntos; la llamada de la etapa 10 confirmó cobertura completa de 5712 frames. Persisten sustituciones y latencia: la primera revisión apareció unos 15,94 s después del primer MEL en aquella prueba de referencia. **Transporte completo no significa transcripción correcta.**

La primera llamada contextual confirmó cobertura de 5712 frames y un resultado final sin indicios, pero la final tardó 16,915 s después del EOS y el VAD auxiliar tuvo 24,193 % desconocido. Se retiraron inferencias provisionales redundantes; aún falta medir la repetición. Una puerta posterior alcanzó **101 pruebas JVM sin fallos**, APK actualizado conservando el modelo local. Las reglas sintéticas midieron 6,03 ms de mediana y 6,90 ms p95 en el móvil sin llamada; no es latencia total ni precisión de fraude.

La etapa 11 corrigió negaciones y atribución de demandas: 40/40 contratos de desarrollo. La etapa 12 midió 23 configuraciones ASR en el Samsung: Base todavía superó 5 s y Tiny perdió precisión. No se activaron perfiles rápidos sin pasar la puerta de calidad; los avisos en vivo dentro de cinco segundos siguen pendientes. La etapa 13 instaló un perfil explícito CPU8 sin cambiar los pesos ni beam 5: nueve textos de replay idénticos al control y reducción acumulada de inferencia del 10,73 % por JNI productivo. También retiró el sondeo de transcripción/contexto de 1,5 s. El máximo nativo de replay siguió en 6,288 s. La [etapa 14](docs/archivo/progreso/14_prueba_llamada_cpu8.md) midió la llamada concurrente: faltan 13,23 s de fuente entre dos épocas de recepción; cinco de seis inferencias superaron 5 s, con máximo de 13,283 s y resultado final 17,421 s después de EOS. El usuario confirmó lectura literal, sin cortes audibles ni cambios manuales. La causa de la reconexión no está establecida; no se atribuye automáticamente al perfil CPU8.

La [etapa 15](docs/archivo/progreso/15_continuidad_cancelacion_asr.md) instala pausa/reanudación sin EOS ficticio, identidad de sesión conservada entre sockets, diario privado de ciclo de vida y cancelación cooperativa de provisionales obsoletos. Puerta actual: **114 pruebas JVM sin fallos**, tres pruebas JNI de cancelación/recuperación y nueve textos de replay por la nueva ruta iguales a sus controles emparejados. No demuestra aún continuidad en llamada ni máximo de cinco segundos.

La [etapa 16](docs/archivo/progreso/16_validacion_reanudacion_llamada.md) confirma en llamada la identidad ASR conservada entre sockets y cobertura de los 5975 frames únicos recibidos, además de una cancelación provisional. Persisten 13,6175 s de huecos fuente: Android cerró por watchdog tras dejar de recibir bytes, pero el origen de ese stall no está probado. El último resultado tardó 7,214 s desde EOS; todavía no se cumple el objetivo de cinco segundos.

La [etapa 17](docs/archivo/progreso/17_telemetria_bloqueos_spp.md) instala telemetría UART asíncrona y acotada para observar los bloqueos; el test de reposo no demuestra resuelto el stall durante llamada. La [etapa 18](docs/archivo/progreso/18_hechos_fraude_incremental.md) instala hechos contextuales explícitos separados de candidatos ASR, suficiencia, convergencia por intervalos conectados y retractabilidad. Puerta actual: **121 pruebas JVM y seis smokes Android correctos**, pesos/perfil ASR conservados. Son contratos de desarrollo, no precisión de fraude retenida.

El presupuesto aceptado ahora es aproximadamente **7–8 segundos de procesamiento ASR**, no un máximo garantizado desde que se habla. La [investigación del siguiente motor](docs/archivo/research-fraud-next-stage.md) propone un encoder multietiqueta adaptado a datos españoles; no activa el NLI genérico que falló ni un LLM por fragmento.

Prioridades: observar una llamada con el diario Android y UART simultáneos, correlacionar fallos/congestión sin liberar escrituras ante callbacks ambiguos; validar progresión/retractación contextual y preparar anotaciones separadas por llamada, hablante y familia de guion; medir falsos avisos, demora y coste concurrente. No bloquear llamadas ni mostrar probabilidades de fraude sin calibración.

## Privacidad y seguridad

Las grabaciones, transcripciones reales, matrices, logs de dispositivos, credenciales y pesos descargados quedan fuera de la publicación pública. Los experimentos con llamadas se ejecutaron localmente, sin enviar conversaciones a APIs. Antes de instalar/flashear: confirmar llamada inactiva, ausencia de archivos parciales y preservar datos/modelos/NVS; no desinstalar para actualizar.

La [etapa 19](docs/archivo/progreso/19_llamada_telemetria_fraude.md) observa una llamada completa sin huecos MEL ni reconexión, pero registra un final ASR de 16,160 s y una omisión contextual ante un verbo deformado. Se instaló un fallback de indicios inciertos sin reconstruir palabras ni elevar candidatos a peticiones confirmadas: 126 JVM y siete comprobaciones Android correctas; nueva validación telefónica pendiente.

La [etapa 20](docs/archivo/progreso/20_repeticion_limites_detector.md) repite el guion en dos llamadas con cobertura MEL completa. La última evaluación sigue sin detectar la petición deformada; el último resultado llega 10,025 s después de EOS por cola y espera de cancelación. No se añaden excepciones ciegas ni se atribuye precisión al prototipo: se requieren acción irresuelta explícita, diario contextual y medición nativa por fase.

Investigación del siguiente detector: [papers, repositorios y límites de transferencia](docs/archivo/research-context-purpose-20261004.md) y [selección del primer experimento semántico](docs/archivo/research-semantic-engine-choice-20261004.md). Recomendación: MiniLM multilingüe ajustado con SetFit y salidas multietiqueta, memoria revisable y alertas separadas de certeza; no hay nuevo checkpoint entrenado/instalado ni ganador validado. Robocall, spoofing y propósito fraudulento se evalúan por separado.

Actualización posterior: [etapa 21](docs/archivo/progreso/21_diario_contextual_incertidumbre.md) instala un diario privado de decisiones y estado de acción irresuelta (136 JVM y ocho pruebas Android). [Etapa 22](docs/archivo/progreso/22_piloto_semantico_espanol.md) desarrolla 90 ejemplos sintéticos y ejecuta tres entrenamientos locales; [etapa 23](docs/archivo/progreso/23_contraste_modalidad_setfit.md) contrasta modalidad en lugar de solamente tema. Los nuevos checkpoints **sí fueron entrenados**, pero su precisión sigue siendo insuficiente y **no se instalaron como detector**. El control congelado supera al ajuste en macro-F1 de desarrollo; hace falta corpus revisado y test independiente nuevo. No se acredita alerta progresiva real con el nuevo APK.

Continuación: [etapa 24](docs/archivo/progreso/24_expansion_semantica_desarrollo.md) añade 512 variantes sintéticas de 16 plantillas y otro entrenamiento, sin test fabricado. [Etapa 25](docs/archivo/progreso/25_ventanas_revisiones_semanticas.md) compara ventanas y contexto con evidencia revisable. Pasan 51 pruebas Python, pero aparecen falsas solicitudes al perder negación/relato en ventanas cortas. El macro-F1 de desarrollo templado no generaliza a otras redacciones. No se instala un nuevo detector ni se activa una política de alertas.

[Etapa 26](docs/archivo/progreso/26_contrato_contextual_amplio.md) implementa un contrato amplio de participantes, acciones, destinatario, propósito y alcance; el modelo anterior no puede inventar esos campos desde sus doce scores. [Etapa 27](docs/archivo/progreso/27_trayectoria_contextual_acotada.md) implementa la referencia offline sobre anotaciones estructuradas: episodio y participantes compatibles, revisión, retractación y progresión cuando llega presión posterior. 117 pruebas Python y 37 secuencias inventadas; extractor ASR/semántico e integración móvil pendientes. Sin cambios en APK, firmware o Whisper.

[Etapa 28](docs/archivo/progreso/28_referencias_extractor_modelo.md) prepara doce referencias inventadas todavía pendientes de revisión humana y una sonda GLiNER local, sin ganador validado. [Etapa 29](docs/archivo/progreso/29_extractor_shadow_samsung.md) instala un extractor gramatical aislado en Samsung: 181 JVM ejecutados correctos y cinco smokes Android. Reposo de una cláusula: p95 6,291 ms; no latencia telefónica. La evaluación semántica revisada y la nueva llamada concurrente siguen pendientes; no se activan alertas ni se modifica Whisper/firmware.

Actualización 2026-10-05: [etapa 30](docs/archivo/progreso/30_revision_humana_sonda_aprendida.md) registra la aprobación de los doce significados y prueba dos esquemas GLiNER: insuficientes para resolver roles/negaciones, sin ganador. [Etapa 31](docs/archivo/progreso/31_correccion_gramatica_portabilidad_coste.md) corrige omisiones de la gramática y una incompatibilidad regex Android, y retira la compilación repetida de patrones: **200 JVM y cinco Android correctos**, p95 caliente 2,789 ms por cláusula corta en reposo. Primera extracción del test con constructor: 890,038 ms. Nuevo APK instalado, Whisper/firmware preservados; llamada concurrente y evaluación independiente pendientes.

[Etapa 32](docs/archivo/progreso/32_llamada_contextual_replay_asr.md) mide la llamada concurrente: 8339 frames sin huecos, inferencia 4,637–7,493 s, pero 9,924 s desde EOS y resultado contextual insuficiente por deformaciones ASR/alcance entre ventanas. El replay del mismo tramo por JNI productivo reproduce las deformaciones sin cambiar el perfil; no demuestra resuelta la precisión ni garantiza 7–8 s totales.

[Etapa 33](docs/archivo/progreso/33_comparacion_asr_mismo_mel.md) compara once inferencias sobre el MEL guardado: Small recupera palabras relevantes, pero tarda 15–20 s; reducir beam de Base empeora la acción. Se conserva el perfil productivo. [Etapa 34](docs/archivo/progreso/34_continuidad_protectora_incertidumbre.md) instala continuidad explícita de consejo/relato entre finales y presentación inequívoca de insuficiencia: **219 JVM y nueve Android correctos**. El replay de la llamada real sigue insuficiente, sin excepción al guion ni alerta automática.

Cierre de la etapa 34: aislamiento corregido de atributos entre fragmentos, con **222 JVM y diez Android correctos** en la versión final instalada. Confirmar modalidad conjunta no autoriza copiar canal/finalidad del fragmento anterior.

[Etapa 35](docs/archivo/progreso/35_control_aprendido_conductas.md) rechaza otro control aprendido por falsas solicitudes fuera de sus plantillas. [Etapa 36](docs/archivo/progreso/36_conductas_visibles_resultados.md) instala un motor de conductas y banner revisable: ahora reconoce coacción en el replay del último tramo aunque el objeto sea desconocido. **248 JVM y 15 Android correctos**, p95 caliente 1,358 ms en una cláusula sintética en reposo. Desarrollo amplio: 17/40 preocupaciones propuestas detectadas y cero avisos en 40 negativos; faltan 23 casos, no es precisión real de fraude ni validación telefónica posterior.
