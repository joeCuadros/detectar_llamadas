# Precision Whisper: investigacion y cambios controlados

Fecha: 2026-10-04. Objetivo: corregir la transcripcion telefonica sin reconstruir waveform en el movil ni ocultar errores mediante diccionarios o el guion de prueba.

## Evidencia del proyecto

- El primer ensayo recibio 4562 frames de 4562 emitidos. Esto verifica entrega, no fidelidad acustica ni WER.
- El guion conocido del segundo ensayo genero palabras incorrectas y etiquetas de musica. El monitor ya habia expirado: no extrapolar estadisticas de transporte del primer ensayo al segundo.
- La voz sintetica de prueba corta fue reconocida; no demuestra precision con voz humana, telefonia CVSD, pausas y cortes.
- La llamada monitorizada negocio CVSD PCM16 8k, no mSBC 16k. Por tanto no hay evidencia de frecuencia mal etiquetada en ese ensayo.

## Fuentes primarias contrastadas

1. [OpenAI audio.py](https://github.com/openai/whisper/blob/main/whisper/audio.py): waveform float a16k, STFT400/hop160/Hann, potencia, filtros Slaney y log10; clamp max-8 y normalizacion (log+4)/4. Nuestras pruebas numericas coinciden con este contrato; falta referencia alineada de llamada real.
2. [whisper.cpp v1.7.6](https://github.com/ggml-org/whisper.cpp/blob/v1.7.6/src/whisper.cpp) y [API fijada](https://github.com/ggml-org/whisper.cpp/blob/v1.7.6/include/whisper.h): set_mel permite matriz externa; soporta beam search, supresion de tokens no verbales y parametros de temperatura. El umbral no_speech ya existe por defecto: no confundirlo con VAD completo.
3. [Paper Whisper](https://cdn.openai.com/papers/whisper.pdf): entrenamiento con ventanas30s, limitaciones de errores y alucinaciones, importancia de segmentacion y decoding. No prueba la arquitectura ESP32 ni garantiza calidad telefonica.
4. [OpenAI modelos](https://github.com/openai/whisper): tiny39M/base74M; calidad y velocidad varian por idioma y hardware. Las velocidades de GPU publicadas no son presupuesto Android.
5. [Whisper-Streaming, paper](https://aclanthology.org/2023.ijcnlp-demo.3/) y [repositorio autores](https://github.com/ufal/whisper_streaming): LocalAgreement confirma prefijos estables con contexto reutilizado. Es referencia para una fase posterior; no equivaldria a concatenar arbitrariamente ventanas independientes ni a deduplicar palabras repetidas a ciegas.

No se adopta otro framework ni se cambia licencia: mantenemos whisper.cpp MIT fijado. No se envian grabaciones/transcripciones privadas a internet.

## Hallazgos y decisiones

- No se encontro mismatch demostrable en bandas80, layout mel-major, potencia, Hann, Slaney, normalizacion/padding o duracion JNI. No afirmar que esto descarta defectos en captura real.
- Ventanas10s sin overlap y no_context=true pueden cortar palabras y perder contexto. Evaluar20s contra10s con el mismo fixture antes de cambiar latencia; no agregar el guion como prompt.
- Tail menor1s se descarta sin indicar incompleto: corregir señalizacion y cubrir con test.
- El gate quiet exige silencio casi exacto; ruido/tonos aun llegan al ASR. No inventar un VAD usando un umbral no calibrado que suprima voz suave. suppress_nst reduce etiquetas no verbales, no garantiza eliminar alucinaciones de palabras.
- Preparar beam5 con temperatura0 y sin fallback estocastico; medir coste y WER. Mayor busqueda tampoco garantiza mejor precision universal.
- Evaluar base multilingue, no base.en, con tiny como fallback explicito y conservado. Modelo base147951465B, SHA1 oficial465707469ff3a37a2b9b8d8f89f2f99de7299dac, verificado localmente. No afirmar despliegue sin ADB/install.

## Gates de entrega

1. Tests de seleccion de modelo, cola/EOS, tail incompleto y regresiones existentes; build app/test.
2. Comparacion host de guion sintetico: frontend oficial vs nuestro frontend cuantizado, misma señal8k y ventanas; tiny/base y decoding. Error normalizado reproducible, no extrapolar a llamadas.
3. Prueba instrumental Samsung desde matriz externa; tiempo real de inferencia y modelo seleccionado, no tiempo total confundido con inferencia.
4. Nueva llamada consentida con referencia hablada conocida y monitor disponible durante toda la llamada. Validar WER/CER, continuidad, ausencia de saturacion y palabras criticas.

Estado inicial: investigacion y cambios en curso. No declarar precision corregida hasta obtener mediciones; detector de fraude/LLM permanece pendiente.


## Resultados medidos y revision de ventana

Host:16runs sobre un solo guion SAPI Sabina29.18s/60palabras, mismo PCM8k. Tiny greedy: q8/float/PCM oficial producen exactamente el mismo texto en10s; misma igualdad q8/PCM20s. Esto no implica identidad universal ni descarta problemas de captura CVSD real. WER estandar15%; equivalencias numericas explicitamente4/cuatro,7/siete,2/dos,9/nueve,10/diez reducen baseline a6.67%. Tiny beam mejora formato numerico pero NO error semantico en este fixture (tambien6.67% numerico).

Base beam10s y20s:3.33% numerico, pero ambos cortan el guion al segundo20 justo entre dinero y ni contraseñas. Base beam con contexto completo29.17s:0/60 errores numericos, conserva la frase critica. WER estandar8.33% corresponde solamente a cinco numeros expresados como digitos; no ocultar normalizacion. Resultado evidencia interaccion contexto/decoder, no una promesa de calidad en llamadas.

En Samsung, base beam sobre fixture corto933frames:2testsPASS, WER0/21, inferencias11.309s y11.335s (RTF1.212/1.215). Diez segundos de ventana no sostienen ese presupuesto. Fixture20s:PASS14.120s, RTF0.706, sin WER parcial por referencia no alineada. Pruebas no capturan llamadas.

Decision revisada tras hallazgo de corte critico: ventana30s=3000frames (buffer acotado), misma matriz80x3000 y protocolo. Priorizar contexto/calidad en esta entrega; primer resultado espera hasta30s mas inferencia. No afirmar streaming de baja latencia. Falta overlap/LocalAgreement y segmentation/VAD real para fase posterior. El fin de llamada sigue despachando fragmento final valido; menores1s marcados incompletos sin cancelar resultados anteriores.

Cambios: base preferido/tinyfallback identificado; beam5, temperatura0/fallbackoff, supresionNST; sin prompt del guion ni diccionario de fraude. Modelo tiny conservado y grabaciones/transcripciones previas intactas. Fuente de call samples no ha cambiado. No resolver errores semanticos agregando lo que se espera oir.

Artefactos locales ignorados: firmware/build/whisper-accuracy/report.md, results.json, q8-whole.f32, reference.txt y logs instrumentales Samsung. Build35tests JVMPASS antes de ampliar ventana30; finalgate30 pendiente de registrar abajo.


## Gate final Samsung: aprobado para nueva prueba de llamada

APK final SHA256D35C75AE76A5A77FE18BAE8ADB0E0C36183D413F489B2191E56815FC1A0F4FEF;35pruebas JVM y builds app/test PASS. Actualizado Samsung con install-r Success, idle confirmado y sin.part. Modelo base SHA1 verificado en dispositivo, tiny y las dos transcripciones anteriores conservados.

Fixture sintetico completo2917frames/29.17s, directo mel externo80x3000: instrumentacionPASS1test, inferencia16.792s, RTF0.57566. WER estandar5/60=8.333% (cinco numeros en digitos); WER equivalencia numerica0/60. Assert frase critica no estoy solicitando dinero ni contraseñas PASS; la referencia se usa SOLO para evaluar, nunca como prompt del ASR. Log firmware/build/whisper-accuracy/samsung-base-beam-30s.log. No hubo captura telefonica en estas pruebas.

Ventana final30s significa primer parcial hasta30s+inferencia; al colgar, el tail>=1s se transcribe sin esperar30s. Esto NO valida ritmo sostenido con SCO/SPP/calor/carga ni accuracy de voz humana telefonica. Proximo gate: repetir guion consentido en llamada, monitor activo durante toda la prueba y comparar texto contra referencia. No pasar a LLM/clasificador con la precision real aun desconocida.


## Llamada real posterior: precision NO aceptada

Sesion4 Samsung, fecha2026-10-04: texto guardado base/es beam5 temp0 incompleta=false final=true. Monitor activo antes/durante/tras llamada (samsung-base-call-20261004-004748). Delta firmware frames15451-11927=3524; Android7035-3511=3524. Fuente delta563880B=35.2425s PCM8k16; features35.24s. Sin incremento dropped/offline/failed/featureerrors/sourceEOS_drops. SCO rx4345 correct4341 err2 none2 lost0. Androidrejected3 frentebaseline2: un rechazo adicional, no deducir perdida de frames puesto que conteos completos coinciden; causa por determinar. SPPerrors28 preexistentes no incrementaron.

Transcripcion aun cambia leche y manzanas, solicitando, contraseñas y final de frase. Contexto/modelo mejorados en fixture sintetico NO resolvieron llamada real. No aceptar detector semantico. Metricas alineaciontoken local en samsung-session4-metrics.json; WER presupone guion leido literalmente, sin referencia sonora independiente. Nueva investigacion requiere conservar mel real para reproducir/modelar fuera de llamada y referencia PCM limitada consentida para distinguir captura/frontend de limitaciones de ASR. No seguir cambiando modelos a ciegas.

Comparacion con guion: 17/60 ediciones=28.33% WER provisional. No es corpus de tesis ni WER verificado contra escucha de grabacion fuente.

## Primera referencia real PCM/MEL alineada (2026-10-04)

Sesión boot2494956343/session1, 37.98 s, 303840 muestras PCM8k16 y 3798 frames recibidos. REF1 y MEL1 completos con EOS, sin huecos ni drops/caps/CRC inválidos. Matrices cuantizadas coinciden en 303839/303840 bins; única diferencia de un nivel en frame3281/banda77 queda por debajo del clamp, por lo que los buffers normalizados son EXACTAMENTE iguales a la referencia PC del frontend declarado. Esto descarta corrupción observable del transporte/extracción frente a ese contrato en ESTA llamada, no calidad original de HFP ni validez del remuestreo frente a otro frontend.

PCM RMS−27.73dBFS, pico−5.87dBFS, sin clipping; 40.09% muestras cero, mayor tramo2.386s. No confundir ceros con pérdidas demostradas: pueden ser pausas/silencio/PLC anterior a nuestro tee. SCO rx4611/correct4551/err1/none59/lost0; frontend/SPP sin drops. Usuario confirma guion casi igual con fragmentos libres: NO WER verdadero contra el guion.

Parcial1000frames terminó14.158s desdeprimerpaquete (inferencia4.135s), parcial2000 a26.036s (6.069s), final3000 a38.308s (8.354s), final798 a43.235s (4.926s + cola0.322s), unos5.282s trasúltimopaquete. La ejecución es progresiva pero aún no cumple target3–5s.

Replay A/B Samsung, mismo modelo base/beam5/temp0: q8recibido frentefloat del MISMO frontend declarado. Primera ventana30s produce texto idéntico y conserva errores fuertes; tail7.98s sólo omite una palabra inicial enfloat. Cuantización no explica los errores principales de la primera ventana. No comparar como si fuera audio oficial FFmpeg ni repetir corpusWER. Datos/hipótesis privados ignorados bajo `firmware/build/reference-call-20261004-013646/`; métricas comparador, numeric-feature-analysis.json y asr-ab/*.log. Referencia fuente disponible localmente para escucha. Pendiente contraste de remuestreo anti-alias y escucha del PCM antes de alterar modelos/frontend.

Contraste adicional Samsung: frontend float con scipy.resample_poly(2,1), FIR Kaiser beta5 anti-alias, Slaney80/Hann400/hop160 y continuidad global. NO equivalencia exacta FFmpeg. Ambas ventanas transcribieron (2tests PASS); mejora algunos términos (`solicitando dinero`) pero aún cambia alimentos, reunión y `contraseñas` por `contraste`. No resuelve la precisión ni justifica flashear otro remuestreador como corrección demostrada. Hipótesis privadas `asr-ab/scipy-polyphase-window{0,1}.txt`, perfiles/scripts locales en analysis-pcm/.

Caveat del colector vivo: manifest final de600s reporta bad_records6, a diferencia del snapshot parseado offline bad0; startup UART contenía basura sinLF antes de datos válidos y el parser vivo cuenta desbordes genéricos. No borrar ni modificar ese manifest ni llamar a toda la sesión diagnóstica "sin errores". Verificación estricta del segmento de audio/CRC/offset/EOS quedó completa mediante parser offline; reconciliación de los seis avisos pendiente de reporte. STOP porcap120s posterior a EOS no equivale por sí solo a pérdida de audio. Fuente y matrices/hipótesis conservadas.

Después del ensayo y ASR final, root comprobó mCallState0 y sin.part; restauró firmware normal USB_REFERENCE=OFF app-only0x10000, sin borrar NVS. Bin734672B SHA256256F381F355C7656C55DE66D5CBF7DC196C322885637D114438D5DA19A89D2AA, esptool hashverified/exit0. Log restore-normal-flash.log. Reposo115200 con colas/drops0, heap113560 largest106496; capturaUSB temporal desactivada. APK/modelos/grabaciones preservados.

Reconciliación completada: full-log-integrity-reconciliation.json valida los5066REF1 (5064PCM+EOS+STOP), todosCRC/header/seq correctos, fuentecontigua0..303840, sin PCM trasEOS/drops. PrimerLF a48934B,48158bytes0xDA sinREF1 antes del primerREF1byte77754; no hay contraparte REF1 inválida para bad6 (readchunks no conservados: asignación exacta de los6 no demostrable). Offline full log bad0 pero stopped=true porSTOP posteriorEOS. **Comparador estricto debe rechazar el manifest final de600s**; comparación publicada corresponde sólo al snapshot acotado antesSTOP y al segmento completo hasta primerEOS, no PASS incondicional de toda la captura. Originals/metadata conservados sin reescritura.

## Escucha del usuario y prueba de contexto (2026-10-04)

Usuario al escuchar el WAV de referencia: «hay cierto ruido en partes especificas, pero nada mas de eso». Es validación subjetiva del segmento actual, no prueba de captura perfecta ni transcripción humana alineada. La observación histórica del2oct de sólo ruido ya no describe esta muestra. No usar reducción agresiva de ruido ni alterar transporte sin demostrar beneficio ASR.

Tres pruebas instrumentales Samsung sobre el MISMO q8 real, sin modelos/prompts nuevos: recorte offline desde fuente10.00/10.24/10.48s hastaEOS37.98s, 2798/2774/2750frames, normalización reconstruida desdeq8raw ypadding-10. TresPASS (inferencia/no vacío/lifecycle); salidas privadas asr-segmentation/source_*txt/log ymanifest conoffsets/hashes. Juntar el discurso en un contexto mejora `solicitando dinero` y aproxima `contraseñas`, pero sigue confundiendo alimentos/reunión y conectores/negación. NO demuestra solución de precisión, ni VAD fiable, ni latencia en streaming. No implantar10.48s fijo ni llevar resultados al clasificador.

Siguiente gate recomendado: comparar base y un modelo multilingüe de mayor capacidad con la misma fuente local, medir exactitud mediante transcripción humana y tiempos/carga en teléfono antes de adoptar. Mantener español explícito, sin introducir guion ni vocabulario fraudulento como prompt para forzar coincidencias. VAD/segmentación útil para tiempo/contexto debe validarse aparte con habla temprana, pausas y negaciones; no sustituye el gate acústico.

Comparación realizada y documentada en `docs/asr-quality-gate.md`: small completo mejora parcialmente, pero19.998s portrim27.98s; small-q5_1 más lento24.841s y en primera ventana omite casi todo. Mejor media plog no implica precisión (q5−.2571/13tokens frentebase−.5651/61tokens). Métricas detalladas implementadas e instaladas, no calibradas. Greedy/beam3/beam5 medidos con mismo contexto: smallbeam3 conserva frases críticas en esta muestra pero18.178s y errores restantes, no promovido a producción. APK final730612CF193FD3525C4B92CD0E6AC3F0CBC88BE13C9C47B54EEA99C4C28949C2;47JVM tests PASS y testsinstrumentalesPASS de contrato. Precisión real todavía no aceptada; no LLM/clasificador construido.
