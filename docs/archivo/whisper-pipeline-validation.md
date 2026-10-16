# Primer pipeline Whisper: implementacion y gates

Fecha: 2026-10-03. Usuario eligio Whisper primero y Vosk para la comparacion posterior de tesis.

## Ruta implementada

PCM HFP remoto8k -> ESP32 remuestreo2x determinista -> STFT400/Slaney80 -> log-mel q8 -> Rice adaptativo por bloque -> MEL1/SPP -> Android CRC/decoder -> matriz normalizada -> Whisper.cpp v1.7.6/tiny multilingue local -> texto en espanol.

El movil NO reconstruye waveform para ASR y NO repite FFT/filtro mel. Rice conserva exactamente la matriz ya cuantizada; q8 si introduce error numerico. No se implementaron Vosk, LLM, detector semantico de fraude ni microfono/altavoz fisicos. El uplink HFP sigue siendo silencio.

## Gates host aprobados

- Codec simple delta4 fue descartado como seleccion principal: ~7.6kB/s de voz no daba margen suficiente.
- Rice3 sobre q8,80bandas/100frames/s: voz referencia5176B/s; p95 ventana1s5243B/s; max5277B/s; max bloque5438B/s, incluyendo32B de cabecera. Mediciones locales, NO garantia universal.
- Normalizacion de matriz cuantizada: error maximo medido0.0078125 en fixtures, no una medicion de WER.
- Goldens frontend9casos y codec3 compartidos C/Python/Kotlin con cabecera y CRC. Referencias bajo firmware/build/whisper-feature-benchmark/.
- Android33pruebas JVM aprobadas (22previas,9protocolo,2lifecycle worker), APK app e instrumentacion compilados.
- Whisper.cpp fijado a v1.7.6; archivo source SHA256166140e9a6d8a36f787a2bd77f8f44dd64874f12dd8359ff7c1f4f9acb86202e. Licencia MIT incorporada al APK.
- Modelo tiny multilingue descargado fuera de Git en aplicativo/build/models/ggml-tiny.bin, SHA1oficialbd577a113a864445d4c299885e0cb97d4ba92b5f verificado. No usar tiny.en para espanol.

## Prueba sintetica local, no llamada real

Windows SAPI Sabina genero una frase conocida. Fixture fuente8k,74680muestras;933frames reales, matriz80x3000 padded, streamMEL1 de44531B con117bloques y EOS. Rutas firmware/build/whisper-smoke/{reference-es.wav,reference-es-8k.pcm,frames.q8,mel.f32,stream.mel1,manifest.json}.

La prueba instrumental preparada valida streamMEL1 -> CRC/Rice -> ensamblador -> matriz identica -> JNI -> transcripcion con palabra esperada. Ejecutada posteriormente en Samsung: ver resultados abajo. No confirma captura de llamada real.

Prueba ASR real en CPU host WSL: PASS. Whisper.cpp1.7.6 + mismo modelo tiny + mel.f32 externo produjeron exactamente la frase sintetica esperada mediante set_mel/full(nullptr,0). Carga0.520s e inferencia1.859s con4hilos; estos tiempos NO representan Android. Resultado y hashes en firmware/build/whisper-host-smoke/report.md y metrics.json.

## Limites de la primera entrega

- Ventanas ASR30s sin solapamiento desde la correccion de precision2026-10-04; primer resultado espera hasta30s mas inferencia. Fronteras pueden necesitar overlap/reconciliacion posterior.
- Colas acotadas y una ventana pendiente; si ASR no alcanza el ritmo, se marca incompleto. Nada de resultados viejos asignados a otra llamada.
- Gaps separan contexto, no se disfrazan de silencio natural. EOS no cancela la inferencia final; parada/nueva llamada si invalidan generaciones.
- Cola y receptor Bluetooth no ejecutan Whisper; inferencia e I/O de transcripciones pertenecen al worker.
- MEL1 no es grabacion waveform reproducible: nuevas transcripciones bajo files/transcripts; audios PCM antiguos siguen compatibles. ADPCM para grabacion/fallback sigue pendiente.

## Despliegue Samsung y politica de preservacion

El usuario confirmo usar Samsung Galaxy A71 SM-A715F R58N83Q72JA en lugar del POCO. Comprobado mCallState=0 y sin instalacion previa de nuestra app: se instalaron APK app y test, y modelo tiny en files/models con SHA1 oficial verificado en dispositivo. No se iniciaron llamadas/grabacion ni se borraron datos. Se conservan reglas de preservar audios/NVS, no desinstalar APK y comprobar llamada inactiva/archivos .part antes de actualizar.

Instrumentacion Samsung PASS:2tests/0fallos,122.124s total, log firmware/build/whisper-smoke/samsung-instrumentation.log. Prueba1 valida matriz externa->Whisper/es/palabra prueba y rechazo NaN/handle cerrado; prueba2 valida streamMEL1/CRC/Rice->matriz identica->Whisper/es. No se capturo llamada real. ~60s por prueba es demasiado lento para asumir ASR en tiempo real; se investiga backend CPU conservador frente a capacidades fphp/asimdhp/asimddp verificadas en /proc/cpuinfo, sin afirmar causa exclusiva ni mejora antes de medir.

Firmware instalado en ESP32 (solo app0x10000, hash CDA0B65B36D15898D8966CC6E25FB9BE5F79F3629DA6F72D52E36B01736076A6, NVS conservada). Selftest optimizado real PASS: FFTerr5.637517e-6/melerr9.536743e-7. Idle tras Bluetooth: heap114288B/largest106496B/stackfree5728B; sin panico ni errores. Log firmware/build/whisper-feature-selftest-boot.log. Todavia no prueba procesamiento bajo llamada.

Proximos gates: resolver/perfilar latencia Android y llamada real con SPP conectado antes de marcar, logs fuente/cola/CRC/gaps/EOS y transcripcion. Resultado de llamada requerido antes de aceptar continuidad y calidad ASR. Samsung ya tiene APK compatible MEL1 y modelo; no usar APK PCM1 antiguo en POCO para nuevas llamadas con este firmware.


### Comparacion Android tras optimizacion nativa

Compilacion Debug de Whisper/ggml carecia de optimizacion (default Clang -O0). Se agrego -O3 antes de FetchContent para dependencias y JNI, conservando ARMv8-a portable, assertions y sin fast-math. Comandos reales de compilacion verificados. No cambio modelo, ABI, firmware ni fixture.

Instalados app y test con adb install -r (Success), tras comprobar llamada inactiva y sin .part; modelo conservado y SHA1 oficial reverificado. APK optimizado SHA25681CDE129407027705130AFCB3BA0D743D4ABE431F6FFFD24E8BD2F5BBB640F73.

Misma clase instrumental, dispositivo, modelo, fixture933frames y palabra esperada prueba: PASS2tests/0fallos, **9.381s total**, frente a122.124s antes (13.02x en tiempo total de suite). Log firmware/build/whisper-smoke/samsung-optimized-instrumentation.log. La suite incluye carga, validaciones y dos inferencias: NO atribuir su total a una sola inferencia ni tomarlo como garantia de latencia sostenida bajo llamada/calor/carga. Sin crash nativo durante las pruebas. Las33pruebas JVM siguen aprobadas.

App abierta en MainActivity sin pulsar Iniciar, sin captura automatica. Siguiente paso: usuario empareja ESP32 en Samsung, concede Bluetooth y pulsa Iniciar; validar llamada consentida con interlocutor remoto hablando, SPP conectado antes de marcar, estadisticas de cola/gaps/CRC/EOS y transcripcion. MEL1 transmite caracteristicas, no nueva grabacion WAV; hardware uplink permanece silencioso.


### Primera llamada Samsung: transporte continuo, calidad ASR pendiente

Prueba usuario terminada, mCallState=0 confirmado. Fuente729960B PCM8k16 (45.6225s);4562frames MEL emitidos y4562recibidos Android (45.62s). Firmware dropped/offline/failed=0, dropped_frames/errors/sourceEOS_drops=0; Android rejected=0 y transcript final=true/incompleta=false. Esto valida entrega de frames y finalizacion en esta llamada, NO exactitud de reconocimiento.

SCO ultimo reporte rx5428/correct5398/err5/none25/lost0. Los28errors de SPP ya estaban presentes antes de la llamada y permanecieron sin incremento; no presentarlos como fallos nuevos. Reintentos de segundo canal SPP rechazados por ownership mientras principal permanece conectado; no relajar seguridad/ownership sin diagnostico.

Archivo local Android files/transcripts/Llamada_1460939522_1_e9758c88.txt, copia privada ignorada firmware/build/whisper-smoke/samsung-call-transcript.txt. Contiene texto pero palabras incorrectas y etiquetas musica. No hay referencia exacta de lo dicho: WER/CER no medidos. No declarar calidad aceptada ni clasificar fraude desde esta salida. Siguiente gate: frase conocida dicha por interlocutor remoto, comparar fidelidad y revisar segmentacion/VAD y modelo tiny antes de integrar LLM. Logs serial/logcat en firmware/build/whisper-smoke/samsung-call-{serial,logcat}.log.


### Guion conocido y navegacion de transcripcion (2026-10-04)

Segunda transcripcion Samsung final=true/incompleta=false guardada como Llamada_1460939522_2_e9758c88.txt. Reconoce parte de otra habitacion, reunion y numeros cuatro/siete/dos/nueve, pero cambia muchas palabras y genera etiqueta musica. Exactitud no aceptada. El monitor240s termino antes de esta llamada (archivo hasta23:22 del dia anterior); no atribuir estadisticas del primer ensayo ni ausencia de perdidas del segundo a ese monitor. Copia privada ignorada en firmware/build/whisper-smoke/samsung-script-transcript.txt. Falta diagnostico frontend/modelo/segmentacion con referencia alineada; no integrar clasificador sobre texto actual.

UI HomeScreen: eliminado maxLines8; visor desplazable vertical con dedo y slider inicio-fin enlazado al mismo ScrollState. Slider deshabilitado cuando no hay overflow; etiqueta accesible. No modifica DSP/ASR, texto persistido ni grabaciones.

Slider: assembleDebug y33tests JVM PASS. APK actualizado en Samsung con install -r Success, llamada inactiva y sin .part. MainActivity abierta sin iniciar captura. Archivos de transcripcion preservados; interaccion slider en pantalla aun no validada con texto largo tras reinstalacion.


### Actualizacion precision instalada (2026-10-04)

Ver docs/whisper-accuracy-investigation.md: modelo base multilingue preferido, beam5/temp0/fallbackoff/suppressNST, ventana30s y tails<1s marcados incompletos sin cancelacion indebida.35testsJVMPASS. Samsungfixtureguion29.17sPASS:16.792s inferencia, WERnumerico0/60, estandar8.33% solamente5numeros. Gate30 aprobado; precision de llamada real y rendimiento sostenido todavia pendientes. APKfinalD35C75AE76A5A77FE18BAE8ADB0E0C36183D413F489B2191E56815FC1A0F4FEF instalado con datos preservados. Firmware/frontend/wire/slider sin cambios en esta actualizacion.

### Actualización progresiva y diagnóstico alineado (2026-10-04)

La nueva versión reemplaza la espera de 30 s sin resultados por snapshots acumulativos a 10/20 s dentro del mismo contexto de 30 s. Los provisionales se revisan/reemplazan; el final se confirma a 30 s o EOS. No hay LocalAgreement ni solapamiento entre contextos de 30 s, ni clasificador de fraude. Primera actualización: 10 s de captura más cola/inferencia, no garantía de 3–5 s.

45 tests JVM pasaron tres ejecuciones consecutivas. APK SHA256 E1ADF5B02A67539DB25989CA1754643238026BC6873491E9602AEFC9A2BC2622 instalado `-r` en Samsung, sin llamada ni `.part`, preservando modelos y grabaciones. Smoke instrumental MEL1 corto: PASS, 21 palabras/0 errores, 5282 ms. Smoke final completo 2917 frames: PASS, 8530 ms, WER 5/60 (8.33%, formato numérico), equivalente numérico 0/60, frase crítica presente. Log privado ignorado: `firmware/build/whisper-accuracy/samsung-progressive-full-smoke.log`. Estos son fixtures locales, no precisión de llamada real ni latencia del primer provisional.

Firmware diagnóstico app-only instalado en clásico COM6, autoprueba frontend PASS. Tee PCM UART921600 y captura MEL1 móvil permiten comparación por boot/session/offset/CRC/EOS mediante `tools/compare_call_capture.py`; aún falta llamada real alineada bajo carga y posterior restauración normal. S3 no detectado en inventario USB posterior a confirmación del usuario, no flasheado.

Validación posterior paced Samsung: PASS, primer provisional15559ms, EOS29190ms, final38072ms,3jobs/1FINAL2917frames, WER5/60 numérico0/60, sin duplicación y frase crítica presente. Captura simulada, no HFP real; target3–5s no alcanzado. Log `firmware/build/whisper-accuracy/samsung-progressive-paced-replay.log`. Luego intercambio USB detectó S3 COM8; esptool verificó N16R8 (16MBflash/8MBPSRAM), sin escribir firmware. Clásico desconectado temporalmente por usuario.
