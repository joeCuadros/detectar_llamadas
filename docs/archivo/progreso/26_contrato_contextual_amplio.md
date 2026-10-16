# 26 — Contrato contextual amplio y frontera del modelo

2026-10-04. Desarrollo offline de contrato, anotaciones y núcleo de referencia. **No es todavía extracción automática desde Whisper ni detector móvil nuevo.**

## Alcance implementado

Cada hecho anotado distingue identidad declarada, acción, objeto, solicitante, actor que debe actuar, destinatario, canal y propósito declarado; modalidad, fase y tácticas se anotan por separado. Acciones/objetos/finalidades permiten vocabulario abierto acotado y `UNKNOWN`, sin forzar una táctica nueva dentro de clases conocidas. Las tácticas actuales incluyen urgencia, amenaza, recompensa, autoridad, secreto, aislamiento, confianza y obstrucción; no todas reciben el mismo tratamiento precautorio.

Modalidades: solicitud actual, consejo, negación, relato, hipótesis, acción irresuelta y afirmación (`STATEMENT`). Una acción propia clara no se transforma en petición ni en incomprensión. Fases de apertura, desarrollo y acción permiten observar señales tempranas sin declarar fraude por identidad alegada o palabras sensibles.

`scope_id` vincula el episodio semántico anotado. Una urgencia de otro tema no aporta respaldo a una solicitud solo porque aparezca cerca o tenga el mismo hablante. Solicitante, actor y destinatario se distinguen; `SELF` es participante relativo al enunciado, no identidad verificada ni autorización.

Validación estricta antes de modificar estado: tipos, claves, límites, spans de caracteres literales y cobertura. Los offsets de las secuencias son inventados, no tiempos de audio; un span de texto no crea alineación acústica. Spans válidos y anotaciones completas **no certifican significado ni exactitud ASR**.

Corpus de desarrollo: **37 secuencias inventadas, 75 eventos y 76 hechos**, sin verdad de fraude ni revisión humana independiente. SHA256 `bb2c6fb15130c10633c589b44ea1e99a69a353e9cbe597b79aa8066e957ca88d`. Incluye solicitudes indirectas, pagos, documentos, enlaces, control remoto, desplazamiento, impedir verificación, apertura y acciones propias; las seis trayectorias adicionales contrastan presión posterior, otro tema/actor, gap, código postal y corrección a consejo. No se entrenó un modelo nuevo sobre estas anotaciones.

## Frontera de integración

El clasificador anterior produce doce scores por ventana. **No extrae participantes, destinatario, finalidad, modalidad por cláusula ni vínculos semánticos.** Se implementó una frontera que mantiene los scores como hipótesis y rechaza su conversión automática a hechos estructurados. Un score alto no rellena campos ausentes ni verifica una anotación.

Las anotaciones independientes deben pasar el contrato y corresponder a la misma sesión, fuente, generación, revisión, intervalo y estado. El adaptador conserva el texto solo como entrada privada del pipeline; no convierte fragmentos de caracteres en tiempos fuente.

## Próxima puerta necesaria

Revisión independiente de anotaciones, extractor local con atribución de spans/relaciones y evaluación de texto limpio frente a ASR. Después adaptación/exportación, paridad e impacto concurrente móvil. No se afirma que el checkpoint SetFit anterior haya aprendido este nuevo contrato. Robocall, síntesis de voz y propósito fraudulento siguen siendo objetivos separados.

Sin cambios en firmware, APK o Whisper en esta etapa. Documentación curada pública; fuentes experimentales, informes y material real permanecen locales. Revisión `disabled/unmanaged`.
