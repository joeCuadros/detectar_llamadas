# Registro progresivo de avance

Este registro público resume el trabajo acumulado hasta el **2026-10-05**. Se publica por etapas lógicas en commits separados: esos commits documentan hitos, no simulan la cronología original del desarrollo.

El alcance es documentación curada, no una publicación automática de todo el código local. Las pruebas citadas fueron ejecutadas en el workspace de desarrollo; no se garantiza reproducibilidad desde el HEAD publicado o desde un clon limpio sin la implementación/dependencias correspondientes. Los procedimientos orientan una reproducción con ese entorno, no acreditan que el lector ya tenga todos los artefactos.

| Etapa | Resultado | Estado |
|---|---|---|
| [01 Captura](01_captura_audio.md) | Audio remoto HFP, transporte acotado y sesiones | Implementado; pruebas reales puntuales |
| [02 DSP](02_dsp_feature_first.md) | MFCC experimental y frontend externo Whisper | Implementado; contratos distintos |
| [03 Android](03_whisper_android.md) | ASR local, revisiones y navegación de texto | Implementado; precisión/cola pendientes |
| [04 Evaluación](04_calidad_asr_investigacion.md) | Comparaciones, controles y auditoría de scores | Investigación realizada; sin ganador universal |
| [05 VAD](05_vad_compatibilidad.md) | ADPCM lateral, Silero SHADOW y EOS | Implementado; cobertura desconocida residual |
| [06 Contexto](06_contexto_clasificacion.md) | Diseño incremental y evaluación de baseline NLI | Investigación previa; seguida por etapas 08/09 |
| [07 Cola ASR](07_cobertura_tail_asr.md) | Cobertura sin omitir cola corta; finales disjuntos | Implementado; llamada de repetición pendiente |
| [08 Ledger](08_contexto_revisable.md) | Eventos aceptados, revisiones y cobertura desconocida | Implementado; gate JVM y APK correctos |
| [09 Reglas](09_reglas_contextuales_shadow.md) | Prototipo local SHADOW con evidencias y retractación | Instalado; evaluación sintética, no validado para fraude |
| [10 Llamada legítima](10_primera_llamada_contextual.md) | Cobertura ASR completa y resultado final sin indicios; demora y regresión VAD medidas | Ajuste de cómputo instalado; repetición pendiente |
| [11 Precisión y latencia](11_protocolo_precision_latencia.md) | Reglas de negación/actor y protocolo de cinco segundos | 40/40 contratos de desarrollo y 90 pruebas; latencia telefónica pendiente |
| [12 Medición móvil](12_medicion_latencia_samsung.md) | 23 configuraciones, 69 inferencias medidas y puerta de calidad | Sin candidato ASR aprobado para cinco segundos |
| [13 Optimización ASR](13_optimizacion_asr_cpu_publicacion.md) | Perfil CPU8 y publicación observable; texto idéntico en replay | Instalado; mejora parcial, 101 pruebas, cinco segundos aún pendientes |

| [14 Llamada CPU8](14_prueba_llamada_cpu8.md) | Hueco de captura de 13,23 s; cinco de seis inferencias superan 5 s | Evaluación real; continuidad y cancelación pendientes |

| [15 Continuidad y cancelación](15_continuidad_cancelacion_asr.md) | Pausa/reanudación MEL y aborto cooperativo de provisionales | Instalado; 114 JVM y pruebas JNI correctas, llamada pendiente |

| [16 Reanudación en llamada](16_validacion_reanudacion_llamada.md) | Se conservan 5975 frames únicos; cancelación observada y freeze de transporte identificado | Captura incompleta y cinco segundos incumplidos; firmware por investigar |

| [17 Telemetría SPP](17_telemetria_bloqueos_spp.md) | UART asíncrona acotada para localizar bloqueos, sin cambiar transporte | Firmware instalado; host/build y reposo correctos; llamada pendiente |
| [18 Hechos incrementales](18_hechos_fraude_incremental.md) | Evidencias y candidatos separados; convergencia conectada y retractación | APK instalado; 121 JVM y seis smokes Android; fraude real no validado |

| [19 Llamada instrumentada](19_llamada_telemetria_fraude.md) | Cobertura completa; omisión contextual y variación ASR observadas | Fallback incierto instalado, 126 JVM y siete smokes; repetición pendiente |

| [20 Límites en repetición](20_repeticion_limites_detector.md) | Dos capturas completas; detector omite la petición y cancelación final tarda | Evaluación negativa; estado irresuelto y diario contextual pendientes |

| [21 Diario y abstención](21_diario_contextual_incertidumbre.md) | Decisiones privadas acotadas y acción irresuelta explícita | APK instalado; 136 JVM y ocho Android; llamada nueva pendiente |
| [22 Piloto semántico](22_piloto_semantico_espanol.md) | 90 ejemplos sintéticos, tres entrenamientos y controles | 21 pruebas Python; precisión insuficiente, modelo no desplegado |
| [23 Contraste de modalidad](23_contraste_modalidad_setfit.md) | Objetivo contrastivo separa petición/consejo/negación/relato | Implementado; no supera al control congelado |
| [24 Expansión española](24_expansion_semantica_desarrollo.md) | 512 variantes nuevas, train/dev explícitos y entrenamiento con controles | 51 pruebas Python; transferencia limitada, sin modelo nuevo móvil |
| [25 Ventanas revisables](25_ventanas_revisiones_semanticas.md) | Doce secuencias con corrección/retractación y contraste ventana/contexto | Reproducido offline; ventanas pierden alcance, no alertas aprobadas |
| [26 Contrato amplio](26_contrato_contextual_amplio.md) | Participantes, finalidad, modalidad, episodio y frontera del modelo | 37 secuencias anotadas; extractor automático pendiente |
| [27 Trayectoria acotada](27_trayectoria_contextual_acotada.md) | Evidencia relacionada, progresión posterior y retractación | 117 pruebas Python; referencia offline, no detector móvil desplegado |

## Cómo leer la evidencia

- **Implementado**: existe cambio funcional; no significa validado para fraude.
- **Host/unitario**: verifica un contrato o fixture, no la llamada concurrente.
- **Instrumentación móvil**: verifica la ejecución nativa; no generaliza a otros dispositivos.
- **Llamada observada**: resultado de una prueba concreta, no garantía estadística.
- **Propuesto/pendiente**: todavía no implementado o no demostrado.

Los recibos detallados, audios y salidas reales permanecen en el entorno privado de evaluación. Esta publicación contiene métricas agregadas y procedimientos, no material sensible. No se atribuye WER a una llamada sin referencia humana apropiada; el guion previsto no equivale a lo efectivamente pronunciado.

## Pendientes comunes

Continuación más reciente: [28 Referencias y candidato aprendido](28_referencias_extractor_modelo.md), con revisión humana pendiente, y [29 Extractor SHADOW en Samsung](29_extractor_shadow_samsung.md), con instalación y contratos móviles correctos pero sin nueva validación telefónica.

Actualización: [30 Revisión de significados y sonda aprendida](30_revision_humana_sonda_aprendida.md) completa la revisión de los doce significados, no de spans ni verdad de fraude. [31 Correcciones y coste móvil](31_correccion_gramatica_portabilidad_coste.md) instala gramática corregida y cache de regex: 200 JVM y cinco Android correctos, sin nueva prueba telefónica ni alertas automáticas.

[32 Llamada y replay productivo](32_llamada_contextual_replay_asr.md) ejecuta esa validación pendiente: cobertura completa, pero ASR y alcance contextual aún insuficientes. La repetición offline reproduce la degradación; no se declara validado el detector.

[33 Comparación ASR del mismo MEL](33_comparacion_asr_mismo_mel.md) mide once inferencias sin prompt: Small mejora palabras pero excede el presupuesto, y beam reducido empeora Base. [34 Continuidad protectora e incertidumbre](34_continuidad_protectora_incertidumbre.md) instala vínculo explícito entre finales y presentación conservadora: 219 JVM y nueve Android correctos. La llamada original aún no permite confirmar el propósito ni activar alertas; los controles sintéticos no ocultan ese límite.

Versión final de la etapa 34: **222 JVM y diez Android correctos**, tras corregir procedencia de canal/finalidad/tácticas entre fragmentos. Replay real repetido, todavía insuficiente.

[35 Control aprendido](35_control_aprendido_conductas.md) registra el rechazo por transferencia insuficiente; [36 Conductas visibles](36_conductas_visibles_resultados.md) instala avisos revisables y reconoce coacción del último tramo sin reparar el objeto ASR. 248 JVM/15 Android correctos. Lote de desarrollo iterado: 17 positivos detectados, 23 omitidos, cero avisos en 40 negativos; expectativas sintéticas no revisadas, no exactitud de fraude. Nueva llamada posterior a instalación pendiente.

1. Repetición telefónica de la corrección ASR del tail, sin asumir precisión por superar tests.
2. Precisión de negaciones, acciones y dígitos en llamadas variadas con referencias alineadas.
3. Validar el contexto revisable y las reglas SHADOW antes de alertas reales.
4. Latencia p50/p95, consumo y estabilidad prolongada durante HFP + ASR + VAD + contexto.
5. Comparación posterior con Vosk usando su frontend/contrato propio; no reusar MEL Whisper como si fuera universal.

Los cambios se desarrollaron mediante implementación directa; no se generaron artefactos SDD ni aprobaciones de revisión artificiales. El modo de revisión receipt-driven está `disabled/unmanaged`.

## Investigación posterior a la repetición

- [Literatura contextual y reproducibilidad](../research-context-purpose-20261004.md): cuatro papers, límites de idioma/datos/hardware y separación robocall/spoof/fraude.
- [Primer experimento semántico](../research-semantic-engine-choice-20261004.md): recomendación inicial, seguida por las etapas 22/23 con resultados negativos y límites; no equivale a modelo ganador.

## Etapa 37: contexto semántico independiente

[Interpretación contextual y comparación de modelos](37_interpretacion_semantica_contextual.md). Las cuatro llamadas posteriores revelaron dos detecciones omitidas. Se implementó infraestructura semántica independiente de la gramática, con revisión, evidencia y retirada inmediata de avisos obsoletos: 259 pruebas JVM correctas. Los modelos y su latencia se comparan localmente; todavía no hay un detector semántico móvil desplegado ni probabilidades calibradas de fraude.
