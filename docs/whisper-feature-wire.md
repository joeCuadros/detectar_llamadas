# MEL1: primer pipeline Whisper distribuido

Contrato de implementacion v1, 2026-10-03. No es un artefacto SDD.

## Alcance

ESP32 clasico calcula el frontend del interlocutor remoto. Android recibe caracteristicas, no reconstruye waveform para Whisper. Primer resultado funcional: transcripcion local en espanol; Vosk, LLM y microfono/altavoz fisicos quedan fuera de esta entrega. PCM1 antiguo y sus grabaciones siguen siendo compatibles. No convertir archivos MEL1 en falsos PCM reproducibles.

## Frontend profile=1

- Fuente PCM16LE mono 8000 Hz /32768. Remuestreo 2x con interpolacion lineal determinista, declarado y reproducido en la referencia host; no recupera banda superior a 4 kHz.
- STFT centrada de 400 muestras a 16000 Hz, avance160; Hann periodica, potencia sin dividir por FFT. Inicio con reflection; fin de segmento con ceros como waveform padded. Pruebas host verifican limites y numero de frames.
- Filtros Slaney80 oficiales de Whisper versionados, no HTK. Se transmite log10(max(energia,1e-10)) ANTES de clamp global y normalizacion.
- Cuantizacion uint8 q=clip(floor((log+10)*16+0.5),0,255); reconstruccion q/16-10. Sin dither ni AGC. Registrar clipping del cuantizador.
- Android aplica al bloque de inferencia: max(log, maxGlobal-8), luego (log+4)/4. La matriz para JNI es mel-major. Padding con log=-10 ANTES de normalizar, nunca ceros numericos despues. Duracion valida separada del padding.
- Modelo inicial: Whisper tiny multilingue, whisper.cpp v1.7.6, offline, idioma es. No tiny.en. Inferencia serial fuera del receptor SPP; contexto exclusivo, generaciones y trabajo pendiente acotado.

## Cabecera little endian, 32 bytes

| Offset | Campo |
|---|---|
|0|magic ASCII MEL1 (4B)|
|4|boot_id u32|
|8|session_id u32|
|12|source_sample_offset u32: centro primer frame en muestras fuente8k; EOS cantidad total de muestras fuente|
|16|source_rate u16 =8000|
|18|frame_count u16, datos1..8; control0|
|20|payload_bytes u16 <=920|
|22|codec u8:1 raw q8;2 delta4 con escapes;3 Rice predictivo|
|23|bands u8 =80|
|24|flags u16: DATA0; EOS1; HEARTBEAT2; SEGMENT_START4 solo datos. No combinar EOS/HEARTBEAT|
|26|profile u16 =1|
|28|CRC32 IEEE u32, sobre bytes0..27 seguidos de payload, excluyendo campo CRC|

Controles tienen payload0 y frame_count0, codec1. Frame offsets avanzan80 muestras fuente. Inicio/reset se marca SEGMENT_START; huecos no son silencio natural y reinician el ensamblado ASR. Rechazar dimensiones, perfil, flags, CRC y longitudes invalidos sin reservar memoria no acotada. CRC no proporciona autenticacion; conservar conexion bonded y validacion HFP/SPP del peer.

## Payload

Codec1: frame-major, exactamente frame_count*80 bytes.

Codec2: primer frame80 bytes absolutos. Los siguientes80 valores por frame se codifican relativos al mismo bin del frame anterior. Delta -7..7 usa nibble delta&15; nibble8 es escape seguido del valor absoluto uint8. Bitstream LSB-first (incluidos escapes de8 bits), sin alineacion intermedia. El primer nibble ocupa bits0..3. Padding final de bits cero; no bytes extras. Limite peor caso para8frames:80+7*120=920 bytes. Bloques independientes: un paquete perdido no modifica predictor de otro bloque. Usar codec1 si delta no ahorra.

Codec3 (seleccion principal): byte0=mode|(k<<2). Mode bits0..1:0=left,1=up,2=clip(left+up-upperleft,0,255),3=median(left,up,left+up-upperleft). k bits2..4=0..7; bits5..7 deben ser cero. Orden raster frame-major80bandas; left/up/upperleft ausentes son cero y todos los predictores se reinician por bloque. Residuo r=q-pred; zigzag r>=0 ?2*r:-2*r-1. Cociente=zigzag>>k. Si cociente<15: emitir cociente unos, un cero y k bits bajos del residuo. Si cociente>=15: exactamente15unos y q absoluto8bits, SIN cero terminador ni resto. Bits LSB-first, incluidos literales. Rechazar q reconstruido fuera0..255, truncacion, bytes finales extra o padding de bits alto no cero. Encoder escoge menor payload entre4modos y8k (empates primera opcion); si payload>=frame_count*80 usa codec1. Payload total Rice incluye byte metadata. Conserva TODAS las80bandas y100frames/s: compresion sin perdida de la matriz ya cuantizada, no interpolacion/omision temporal.

Gate de transporte preliminar: delta4 simple no alcanza presupuesto en voz (~7.6kB/s); Rice adaptativo sobre q8 dio ~5.2kB/s en grabaciones locales de referencia. Son mediciones de fixtures, no garantia de canal ni de WER; falta prueba hardware y corpus mas amplio.

## Scheduling y final de llamada

FFT/filtros en tarea DSP de menor prioridad que SPP; ningun FFT en callback Bluetooth o hilo receptor Android. Colas de muestras y caracteristicas acotadas. No transmitir PCM completo simultaneamente con MEL1. EOS usa control reservado, no depende de espacio libre en cola PCM; drenar/invalidar segun generacion y peer, sin filtrar datos a peer nuevo. No esperar indefinidamente ni cerrar socket SPP en cada llamada.

## Gates

1. DFT400/FFT y mel comparados con referencia independiente sobre seno, silencio, ruido y limites; resampler identico en referencia.
2. Codec C/Kotlin y CRC con vectores compartidos, fragmentacion, coalescing, perdida, corrupcion, reconexion, EOS y generaciones.
3. Medir tasa media y rafagas en audios locales; q8/delta no garantiza ahorro ni reconocimiento. No superar presupuesto SPP sostenido con headers.
4. JNI mel externo sin volver a extraer features; misma matriz y modelo referencia, transcripcion espanola de prueba, ventanas/padding/duracion y ausencia de inferencia concurrente.
5. Compilar ambos extremos, instalar sin borrar audios/NVS y validar llamada con serial activo. No declarar listo por compilacion.
