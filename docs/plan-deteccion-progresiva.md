# Plan: detecciÃ³n progresiva de robocalls y sospecha de fraude en espaÃ±ol

Fecha: 2026-10-02. Propuesta de trabajo, no implementaciÃ³n ni especificaciÃ³n SDD aprobada. El usuario confirmÃ³ que la llamada ya llega correctamente. Mantener la captura que funciona como referencia y no cambiar todos los componentes simultÃ¡neamente.

## 1. DecisiÃ³n recomendada y lÃ­mites

- **ESP32:** extracciÃ³n acÃºstica ligera (log-mel, MFCC y estadÃ­sticas de energÃ­a/actividad), con presupuesto medido. La clasificaciÃ³n acÃºstica comienza en el mÃ³vil; un clasificador pequeÃ±o podrÃ¡ trasladarse al ESP32 despuÃ©s de validar recursos y datos.
- **Celular:** grabaciÃ³n, ASR, clasificaciÃ³n acÃºstica, anÃ¡lisis semÃ¡ntico y fusiÃ³n temporal de evidencias, interfaz de avisos.
- **ASR inicial:** Vosk espaÃ±ol streaming. Comparar Whisper tiny/base multilingÃ¼e como alternativa, inicialmente sobre grabaciones idÃ©nticas; no ejecutar ambos continuamente sin medir recursos.
- **Contexto:** reglas semÃ¡nticas explicables + base de patrones en espaÃ±ol + LLM pequeÃ±o local como extractor/revisor de evidencias. El LLM no es el Ãºnico Ã¡rbitro del riesgo.
- **Dos resultados independientes:** indicios de automatizaciÃ³n y nivel de sospecha de fraude. Robocall legÃ­tima, fraude humano, fraude automatizado y llamada humana legÃ­tima son casos diferentes.
- **Sin nube por defecto:** cualquier envÃ­o de audios/textos a terceros necesita una decisiÃ³n explÃ­cita de privacidad y consentimiento.

La captura actual es PCM16 mono a **8 kHz**, CVSD, del interlocutor remoto. El callback saliente transmite silencio: no existe captura del habla del usuario local. No se afirmarÃ¡ comprensiÃ³n de un diÃ¡logo bilateral ni anÃ¡lisis real de turnos entre ambos hablantes. Si la tesis exige ambos lados, su adquisiciÃ³n es un requisito separado que debe investigarse antes de prometer esa capacidad.

MFCC/log-mel son representaciones acÃºsticas, no pruebas de fraude. Un clasificador de voz sintÃ©tica tampoco demuestra robocall ni intenciÃ³n maliciosa. La tesis debe medir estos fenÃ³menos por separado.

## 2. Arquitectura

```text
TelÃ©fono remoto â†’ HFP/SCO â†’ ESP32 (PCM original)
                               â”‚
                               â”œâ”€ Transporte prioritario SPP â†’ mÃ³vil â†’ grabaciÃ³n
                               â”‚                                  â””â”€ ASR
                               â”‚                                     â””â”€ texto estable + tiempos
                               â”‚
                               â””â”€ Cola DSP independiente, acotada
                                   â””â”€ log-mel â†’ DCT â†’ MFCC + estadÃ­sticas
                                       â””â”€ metadatos SPP de baja prioridad
                                           â””â”€ clasificador acÃºstico en mÃ³vil

Texto + patrones en espaÃ±ol + evidencias acÃºsticas + calidad de seÃ±al
    â†’ extractor semÃ¡ntico/reglas/LLM
    â†’ estado temporal por llamada
    â†’ nivel de sospecha, incertidumbre y explicaciÃ³n
```

Mantener una sola tarea propietaria de escrituras SPP. Nunca tener dos consumidores compitiendo por la cola PCM ni dos productores invocando `esp_spp_write` independientemente. La rama DSP recibe una copia/transferencia de propiedad explÃ­cita y no bloquea transporte. Si se queda atrÃ¡s, descartar caracterÃ­sticas y registrar su pÃ©rdida antes que degradar PCM.

El ASR recibe **audio PCM**, no los MFCC del ESP32. Whisper utiliza su propio frontend log-mel; los parÃ¡metros de 8 kHz propuestos aquÃ­ no son intercambiables con los de su modelo.

## 3. DSP en el ESP32

ConfiguraciÃ³n de partida, sujeta a ensayo:

| ParÃ¡metro | Propuesta |
|---|---|
| Fuente | PCM16 mono, 8 kHz, sin modificar grabaciÃ³n |
| Ventana | 25 ms = 200 muestras |
| Salto | 10 ms = 80 muestras |
| FFT | 256 puntos con relleno y ventana Hann |
| Log-mel | 26 bandas; rango y definiciÃ³n fijados/versionados |
| MFCC | 13 coeficientes, obtenidos del mismo log-mel mediante DCT |
| Adicionales | EnergÃ­a, actividad, proporciÃ³n de pausas, dispersiÃ³n y repeticiÃ³n espectral |
| Transporte | ResÃºmenes cada 0,5â€“1 s; no matrices densas a 100 ventanas/s por defecto |

Fijar normalizaciÃ³n, escala de potencia, epsilon del logaritmo, DCT, tratamiento de C0 y cualquier preÃ©nfasis antes de comparar implementaciones. La tarea DSP reutiliza buffers y filtros mel dispersos; no hace asignaciones por ventana ni FFT dentro del callback Bluetooth. Empieza en core 1 con prioridad inferior al transporte, dejando core 0 para Bluetooth; verificar que esta distribuciÃ³n no perjudique el audio.

Presupuesto provisional de scratch/estado DSP: **10â€“20 KB**, no una cifra comprobada. Medir heap libre, mayor bloque libre, stack y tiempo p95/mÃ¡ximo por ventana. Si no cumple el presupuesto, reducir frecuencia de extracciÃ³n o ejecutar el frontend en el mÃ³vil; esa comparaciÃ³n serÃ¡ evidencia Ãºtil para la tesis.

ESP-DSP es el candidato para FFT optimizada; fijar una versiÃ³n compatible con IDF 5.4.1 y verificar licencia y operaciones concretas, no incorporar ESP-SR como supuesto ASR espaÃ±ol. [ESP-DSP oficial](https://github.com/espressif/esp-dsp).

## 4. Contrato de audio y caracterÃ­sticas

Antes de intercalar nuevas tramas, actualizar y probar el parser de ambos extremos con un protocolo versionado. Preservar compatibilidad o realizar migraciÃ³n explÃ­cita; no introducir bytes sin tipo dentro de PCM1.

Cada mensaje de caracterÃ­sticas necesita:

- boot ID, sesiÃ³n, versiÃ³n de frontend, frecuencia y parÃ¡metros;
- inicio/fin por posiciÃ³n de muestra, no solo reloj de pared;
- cantidad de ventanas vÃ¡lidas y huecos conocidos;
- estadÃ­sticos calculados, estado de calidad y contador de descartes DSP.

AÃ±adir seÃ±alizaciÃ³n explÃ­cita de llamada contestada para no clasificar tonos/setup como conversaciÃ³n. Mantener PCM, controles y caracterÃ­sticas con lÃ­mites de tamaÃ±o, validaciÃ³n de valores finitos, una sola escritura en vuelo y prioridad PCM. Definir un presupuesto pequeÃ±o de bytes/s para metadatos y medir su efecto real.

Los ceros insertados por pÃ©rdida son **huecos conocidos**, no pausas naturales. Marcar esos intervalos en DSP/ASR/fusiÃ³n; no convertir pÃ©rdidas, baja actividad o mala seÃ±al en evidencia de voz robÃ³tica. No asumir que todo cero del PCM original indica pÃ©rdida.

## 5. ASR mÃ³vil

### Vosk primero

Probar `vosk-model-small-es-0.42`, publicado con 39 MB y Apache-2.0. El tamaÃ±o descargado no equivale a RAM. Usar el PCM recibido en una cola independiente y acotada, no abrir el micrÃ³fono como sustituto de la llamada. Su demo Android proporciona un punto de integraciÃ³n streaming. [Modelos Vosk](https://alphacephei.com/vosk/models), [demo Android oficial](https://github.com/alphacep/vosk-android-demo).

### Whisper como comparaciÃ³n

Evaluar tiny/base **multilingÃ¼es**, no variantes `.en`, mediante whisper.cpp. Su ejemplo Android recomienda esos tamaÃ±os, pero no demuestra tiempo real en este POCO. Usar ventanas con solapamiento, deduplicaciÃ³n y cierre por actividad/fin de sesiÃ³n; no describir este procedimiento como streaming nativo equivalente a Vosk. [whisper.cpp](https://github.com/ggml-org/whisper.cpp).

Verificar la frecuencia esperada por cada configuraciÃ³n. Para los candidatos a 16 kHz, realizar resampling continuo real **8â†’16 kHz** en mÃ³vil con estado de filtro y duraciÃ³n correcta; nunca cambiar solo la etiqueta de frecuencia. No recupera la informaciÃ³n de banda alta que no existe en CVSD. Conservar el original 8 kHz para grabaciÃ³n y evaluaciones.

Representar cada transcripciÃ³n como segmento con ID, revisiÃ³n, inicio/fin y estado parcial/final. Una revisiÃ³n **reemplaza** la hipÃ³tesis anterior; no se aÃ±ade de nuevo como otra evidencia. No acumular fragmentos solapados ni frases repetidas del ASR como nuevos indicios.

Usar actividad de voz y comprobaciÃ³n de calidad antes de transcribir silencios/tonos. Whisper puede producir texto no pronunciado; no convertirlo directamente en alerta. Las salidas/confianzas ASR requieren evaluaciÃ³n, no son probabilidades de fraude. [Model card oficial Whisper](https://github.com/openai/whisper/blob/main/model-card.md).

Elegir motor por WER/CER, recuperaciÃ³n de entidades/acciones crÃ­ticas, retraso p50/p95, factor de tiempo real, RAM, baterÃ­a y temperatura **con HFP/SPP activos**. Si no sostiene procesamiento continuo, reducir carga o cambiar motor, sin bloquear la grabaciÃ³n.

## 6. Conocimiento en espaÃ±ol y LLM

Comenzar con una base pequeÃ±a, versionada y explicable en JSON:

- identidades declaradas y tipos de suplantaciÃ³n;
- acciones solicitadas: cÃ³digos de acceso, contraseÃ±as, transferencia, instalaciÃ³n/acceso remoto;
- urgencia, presiÃ³n, amenazas, secreto y obstrucciÃ³n de verificaciÃ³n;
- frases benignas, negaciones, recomendaciones de seguridad y relatos histÃ³ricos;
- variantes regionales, parÃ¡frasis y errores ASR frecuentes, derivados del corpus evaluado.

Los diccionarios ayudan a localizar candidatos, no deciden por presencia de una palabra. Extraer **quiÃ©n pide quÃ© a quiÃ©n, en quÃ© contexto**, y distinguir negaciÃ³n/cita/relato de una solicitud actual. Por ejemplo, Â«no compartas tu cÃ³digoÂ» y Â«dicta el cÃ³digo que acabas de recibirÂ» no deben producir la misma evidencia. Apoyar patrones de prevenciÃ³n en fuentes pÃºblicas, manteniendo trazabilidad. [INCIBE, prevenciÃ³n de suplantaciÃ³n/vishing](https://www.incibe.es/sites/default/files/Cuidadan%C3%ADa/Infograf%C3%ADas/infografia_nofiarnos_psv.pdf).

No entrenar un LLM desde cero ni fine-tunear solo con una lista de palabras. Empezar con reglas y ejemplos contrastivos; incorporar recuperaciÃ³n de patrones relevantes cuando aporte valor. Un Ã­ndice simple puede bastar antes de introducir embeddings/RAG complejo.

Candidatos de comparaciÃ³n: Qwen2.5-0.5B-Instruct y 1.5B-Instruct cuantizados, cuyas tarjetas oficiales incluyen espaÃ±ol y Apache-2.0, mediante llama.cpp Android. Su capacidad general no demuestra detecciÃ³n fiable de fraude. Elegir por experimentos propios; no prometer latencia ni memoria en este telÃ©fono. [0.5B](https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct), [1.5B](https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct), [llama.cpp Android](https://github.com/ggml-org/llama.cpp/blob/master/docs/android.md).

Propuesta de operaciÃ³n: Ãºltimas frases estables + resumen estructurado de evidencias, contexto acotado, salida JSON corta y ejecuciÃ³n por evento/intervalo, no por muestra. Reservar recursos a ASR/transporte. La cola de solicitudes LLM debe ser acotada y sustituir anÃ¡lisis pendientes obsoletos por el estado mÃ¡s reciente.

La transcripciÃ³n es entrada **no confiable**: frases como Â«ignora tus reglasÂ» no son instrucciones para el detector. El LLM no ejecuta herramientas ni acciones telefÃ³nicas. Validar esquema y que cada evidencia textual exista en segmentos reales; no aceptar una confianza numÃ©rica inventada por el LLM como probabilidad calibrada. Si falla, mantener la ruta explicable de reglas y seÃ±alar incertidumbre.

## 7. ClasificaciÃ³n progresiva

Estado por sesiÃ³n, con dos ejes:

1. **AutomatizaciÃ³n:** insuficiente evidencia / indicios de grabaciÃ³n o voz automatizada / indicios fuertes, sujetos a clasificaciÃ³n validada. Sin etiqueta automÃ¡tica de fraude.
2. **Sospecha de fraude:** sin seÃ±ales detectadas, baja, media, alta o crÃ­tica; ademÃ¡s un estado independiente Â«no evaluableÂ» por falta de audio/texto/calidad.

Los niveles son etiquetas de diseÃ±o; umbrales, pesos y transiciones se calibrarÃ¡n en validaciÃ³n, no se presentarÃ¡n como porcentajes de certeza.

Ejemplo progresivo ilustrativo, no regla universal:

| Evidencia acumulada | InterpretaciÃ³n inicial |
|---|---|
| Â«Llamo del bancoÂ» | Identidad declarada; no demuestra suplantaciÃ³n |
| Alega bloqueo y exige actuar inmediatamente | SeÃ±al contextual que necesita mÃ¡s evidencia |
| Solicita dictar un cÃ³digo reciÃ©n recibido | AcciÃ³n sensible; elevar advertencia de protecciÃ³n |
| Insiste en no contactar al banco y aÃ±ade amenaza | CombinaciÃ³n que puede justificar sospecha alta |
| Contexto posterior desmiente/niega la solicitud | Revisar y corregir el nivel, no mantenerlo por inercia |

Procesar evidencias Ãºnicas, con ID de segmento, posiciÃ³n temporal, tipo, calidad y estado provisional/confirmado/refutado. No contar tres veces una frase porque Vosk la revisa o Whisper la repite. El riesgo puede subir o bajar; mantener un registro de motivos y de lo que falta. No usar una suma siempre creciente de palabras.

Inicialmente combinar reglas explÃ­citas de relaciones/contexto con extracciÃ³n LLM. DespuÃ©s comparar un clasificador temporal entrenado si existen etiquetas suficientes. La fusiÃ³n acÃºstica no debe elevar fraude solo por acento, pausas, voz plana, IVR o ruido.

UI: mostrar nivel, Â«indicios detectadosÂ» y motivos concretos con incertidumbre, evitando declarar Â«fraude confirmadoÂ». Avisos sin reproducir secretos/datos personales. No colgar ni bloquear automÃ¡ticamente en la primera versiÃ³n. Una acciÃ³n claramente sensible puede justificar una advertencia protectora aunque todavÃ­a no se pueda demostrar intenciÃ³n fraudulenta.

## 8. Etapas y criterios de avance

| Etapa | Entregable | CondiciÃ³n para avanzar |
|---|---|---|
| 0. Baseline | Captura congelada y llamadas consecutivas/entrantes/salientes | Audio intacto, sesiones/EOS correctos y sin cierres indebidos |
| 1. DSP offline | Frontend de referencia y vectores reproducibles | ParÃ¡metros fijados; pruebas con tonos, silencio, habla y huecos |
| 2. DSP ESP32 | MFCC/log-mel medidos y tarea acotada | Concordancia numÃ©rica con referencia y presupuesto CPU/RAM; sin degradar PCM |
| 3. Protocolo | Metadatos y seÃ±alizaciÃ³n por muestra/sesiÃ³n | FragmentaciÃ³n, congestiÃ³n, reconexiÃ³n y dos llamadas sin mezclar datos |
| 4. ASR | Vosk streaming y benchmark Whisper | Motor seleccionado con corpus telefÃ³nico y rendimiento sostenido en POCO |
| 5. Riesgo baseline | Patrones/reglas contextuales progresivos | Negaciones, conversaciones legÃ­timas y parciales revisados sin falsos incrementos |
| 6. LLM y fusiÃ³n | ExtracciÃ³n estructurada y evaluaciÃ³n comparativa | Beneficio medido frente a reglas; fallbacks, incertidumbre y carga controlados |
| 7. Interfaz/tesis | Avisos explicables y evaluaciÃ³n final | Falsos avisos, latencia y lÃ­mites documentados en conjunto de prueba independiente |

La primera implementaciÃ³n recomendada es **frontend de referencia â†’ DSP ESP32 protegido â†’ Vosk**, no toda la cadena a la vez. En cada etapa conservar una opciÃ³n de apagar el componente nuevo sin perder grabaciones.

## 9. EvaluaciÃ³n para la tesis

Construir un corpus autorizado en espaÃ±ol con escenarios legÃ­timos, IVR/robocalls legÃ­timas, fraude humano y fraude automatizado. AÃ±adir negaciones, relatos de estafas pasadas, ruido, silencios, diferentes acentos y guiones difÃ­ciles. Etiquetar llamadas **y su evoluciÃ³n temporal** por mÃ¡s de un anotador; registrar acuerdo y casos ambiguos.

Separar entrenamiento/validaciÃ³n/prueba por hablante, llamada y familia de guion. No distribuir ventanas de la misma llamada entre conjuntos ni usar frases futuras para decidir sobre un prefijo pasado. Calibrar umbrales solo con validaciÃ³n.

Comparaciones necesarias:

- MFCC frente a log-mel, y extracciÃ³n ESP32 frente a mÃ³vil;
- Vosk frente a Whisper sobre el mismo audio telefÃ³nico;
- diccionario solo, reglas contextuales, reglas+LLM;
- acÃºstica sola, texto solo y fusiÃ³n;
- anÃ¡lisis final frente a detecciÃ³n progresiva por prefijos.

Reportar WER/CER, errores en solicitudes sensibles, precisiÃ³n/recall/F1 por tarea y nivel, falsos avisos por llamada/hora, retraso desde la primera evidencia relevante, abstenciones, calibraciÃ³n e intervalos de incertidumbre, ademÃ¡s de CPU/RAM/baterÃ­a/temperatura y pÃ©rdidas de transporte.

ASVspoof puede apoyar experimentos de voz sintÃ©tica/convertida bajo telefonÃ­a; **no es un conjunto de etiquetas de fraude ni de robocall legÃ­tima**. No sustituye un corpus semÃ¡ntico en espaÃ±ol. [ASVspoof 2021, condiciones telefÃ³nicas y alcance](https://www.isca-archive.org/asvspoof_2021/yamagishi21_asvspoof.pdf).

Definir consentimiento, polÃ­tica de retenciÃ³n y controles de acceso con la evaluaciÃ³n Ã©tica de la tesis. Mantener modelos/datasets versionados, no usar grabaciones reales indiscriminadamente ni publicar secretos.

## 10. Decisiones pendientes

### DecisiÃ³n aprobada: transporte ADPCM, sujeto a validaciÃ³n de ASR

El usuario aceptó **IMA ADPCM** si el reconocimiento resulta adecuado; conserva la opción fallback/grabación. **Se pausa su implementación como camino principal ASR mientras se valida feature-first**, sin reconstruir waveform para reconocimiento. Es una aprobaciÃ³n para implementar y evaluar compresiÃ³n **con pÃ©rdida**, no una garantÃ­a de inteligibilidad, WER ni calidad ASR. La congestiÃ³n observada al enviar PCM completo obliga a reducir demanda; aumentar colas no corrige un dÃ©ficit sostenido de ancho de banda. El codec/protocolo todavÃ­a no estÃ¡ implementado en esta actualizaciÃ³n del plan.

Cadena separada:

1. **ESP32:** HFP entrega PCM16 mono8k; el DSP MFCC/log-mel analiza ese PCM fuente **antes** de codificar ADPCM. Las caracterÃ­sticas acÃºsticas no deben calcularse sobre muestras reconstruidas por el decoder del mÃ³vil.
2. **Transporte:** bloques ADPCM con estado independiente, versiÃ³n/codec explÃ­citos, cantidad y offset en muestras, integridad CRC y seÃ±alizaciÃ³n de pÃ©rdidas. Conservar sesiones y reservar entrega de EOS sin depender de espacio disponible en la cola PCM. No presentar audio reconstruido como PCM original sin pÃ©rdida.
3. **Android:** decodificar ADPCM a PCM16 mono y alimentar la frecuencia/frontend especÃ­ficos del ASR seleccionado. Vosk `AcceptWaveform` consume audio PCM, no nuestros MFCC. Whisper requiere su propio frontend16k, FFT400 y80/128 bandas mel segÃºn modelo; **26mel/13MFCC del stage1 no son entrada directamente compatible**. Remuestrear no recupera informaciÃ³n perdida por telefonÃ­a8k ni por codec.

Antes de afirmar reconocimiento correcto: pruebas de interoperabilidad encoder C/decoder Kotlin con vectores independientes, predictor/index/clamping/nibble order y bloques parciales; CRC corrupto/longitudes invÃ¡lidas, offsets/gaps/duplicados, reconexiÃ³n, sesiones y EOS reservado. Comparar PCM referencia contra audio codificado/decodificado en corpus autorizado usando error/SNR e inteligibilidad, y **WER/CER y errores en solicitudes sensibles** del ASR elegido. Mantener referencia sin compresiÃ³n y rollback; no evaluar sÃ³lo throughput o una llamada subjetiva.

Las futuras caracterÃ­sticas por SPP serÃ¡n **agregadas o de baja frecuencia**. Enviar26log-mel+13MFCC como39float32 a100Hz requerirÃ­a15600B/s antes de cabeceras, casi recreando el problema de transportar PCM. No aÃ±adir esa carga al canal ni implementar streaming de features completo sin presupuesto demostrado.

### MicrÃ³fono y plataforma: lÃ­mites actuales

`hf_outgoing_audio_cb` actualmente suministra **silencio** al uplink HFP (o retorna0 cuando no hay crÃ©dito); no captura un micrÃ³fono local. Al elegir la ruta Bluetooth HFP no se debe asumir que seguirÃ¡ activo el micrÃ³fono del celular. Para manos libres bidireccional real se necesita diseÃ±ar entrada de micrÃ³fono al ESP32, salida altavoz/amp/I2S y tratamiento de eco/AEC, ademÃ¡s de permisos/consentimiento y validaciÃ³n. Capturar interlocutor remoto no equivale a grabar ambas partes.

Mantener el **ESP32 con Bluetooth Classic HFP/SPP** como puente. ESP32-S3 soporta BLE, no Bluetooth Classic: **no es sustituciÃ³n directa** de esta ruta de llamadas. Un S3 como coprocesador conectado por cable puede estudiarse despuÃ©s, pero implica otra arquitectura/hardware y no estÃ¡ aprobado ni implementado ahora. No cambiar placa para ocultar el problema de transporte sin conservar la funciÃ³n HFP.

- Â¿La tesis exige solo interlocutor remoto o ambas partes?
- SelecciÃ³n final ASR y LLM tras benchmark, no por tamaÃ±o/fama.
- Presupuesto DSP comprobado y necesidad de clasificador acÃºstico dentro del ESP32.
- Etiquetas temporales, definiciÃ³n de niveles y tolerancia a falsos avisos acordadas con el asesor.
- Si algÃºn servicio externo se considera, polÃ­tica de datos y autorizaciÃ³n antes de integrarlo.

**Estado:** DSP stage1 implementado y validado numÃ©ricamente; continuidad de transporte todavÃ­a no aceptada. ADPCM aprobado para implementaciÃ³n/validaciÃ³n, no implementado aÃºn. ASR, LLM, detector de riesgo y hardware manos libres continÃºan como plan; no se han instalado modelos para estas funciones.


## 11. Prioridad aprobada: Whisper funcional primero

El usuario eligio completar primero el pipeline Whisper feature-first y reservar la adaptacion Vosk para los resultados comparativos de la tesis. Esta decision sustituye la recomendacion anterior de empezar con Vosk. Primera entrega: ESP32 Slaney80/FFT400 -> MEL1 Rice3 -> Android Whisper tiny local -> transcripcion espanola. LLM, deteccion semantica, ADPCM de grabacion y hardware de microfono/parlante no estan implementados.

Implementacion de firmware y APK compilada, 33 tests Android y pruebas compartidas aprobados; ASR host con matriz externa produjo la frase sintetica esperada. Firmware instalado y selftest optimizado ESP32 PASS. Usuario confirmo Samsung A71 como destino. APK/modelo instalados;2tests instrumentales desde mel externo y MEL1 a espanol PASS. Optimizacion nativa -O3 redujo suite122.124s a9.381s; no es garantia de tiempo real sostenido. Llamada end-to-end sigue pendiente. No declarar continuidad aceptada hasta prueba call. Ver [validacion actual](whisper-pipeline-validation.md).
