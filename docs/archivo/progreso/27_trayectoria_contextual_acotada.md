# 27 — Trayectoria de hechos con alcance explícito

2026-10-04. Núcleo offline evaluado sobre **hechos estructurados anotados**, no sobre extracción automática de llamadas.

## Comportamiento implementado

- Estado por sesión, generación, fuente e intervalo: revisión reemplaza, retractación retira, reset conserva las lápidas necesarias y callbacks antiguos no reviven evidencia.
- Validación atómica antes de mutar: un evento inválido o solapamiento no borra el estado previo. Capacidad acotada; al perder cobertura por límite, la insuficiencia persiste hasta recuperación explícita, sin olvidar silenciosamente lo descartado.
- Aperturas e identidad no verificada son observaciones. Finalidad/canal/destinatario desconocidos no borran una solicitud observada, pero impiden elevar precaución; actor/acción no comprendidos o cobertura incompleta mantienen insuficiencia.
- Consejo, negación, relato, hipótesis y afirmación no son solicitudes actuales. Cláusulas independientes conservan su propio alcance; no se juntan etiquetas de ventanas por OR ni por score máximo histórico.
- Precaución diagnóstica requiere una combinación sensible acotada, final y completa: mismo episodio no desconocido, solicitante y actor compatibles, destinatario/canal/finalidad declarados y táctica vinculada. Cada par acción/táctica abarca como máximo tres segmentos conectados, sin gaps ni puente entre fuentes.
- Presión que llega después puede modificar el **estado actual**, sin anticipar un evento ni retrofechar el comienzo de detección. Revisar o retirar cualquiera de los soportes retira su contribución.

Estados: `OBSERVATION_ONLY`, `REQUEST_OBSERVED_PURPOSE_UNVERIFIED`, `PRECAUTION_CANDIDATE`, `INSUFFICIENT`. **Ninguno significa fraude verificado, legitimidad comprobada o probabilidad calibrada.** Código genérico no equivale a OTP. Las categorías de precaución todavía son un subconjunto conservador; vocabulario abierto de observaciones no significa cobertura universal de amenazas.

## Hallazgo de integración corregido

El primer replay dejó todas las conversaciones en insuficiencia porque un saludo de apertura sin propósito resuelto contaminaba el estado global. Se corrigió: incertidumbre de contexto/identidad queda explícita como observación; acción irresuelta y audio incompleto sí mantienen abstención. Se añadieron regresiones sobre las secuencias completas, no solamente hechos unitarios aislados.

## Validación ejecutada

**117 pruebas Python correctas** en la suite semántica: 51 anteriores y 66 nuevas de contrato, frontera de scores, trayectoria e integración. Replay final de las 37 secuencias sobre anotaciones inventadas. No es 117 llamadas ni 37 detecciones de fraude correctas.

En la trayectoria de solicitud sensible completa seguida de presión vinculada: `REQUEST_OBSERVED_PURPOSE_UNVERIFIED → PRECAUTION_CANDIDATE`. Otro episodio, otro actor, gap y código postal mantienen la solicitud observada sin esa elevación. Revisión a consejo: `REQUEST_OBSERVED_PURPOSE_UNVERIFIED → OBSERVATION_ONLY`. Son expectativas de política escritas para desarrollo y verificadas con anotaciones estructuradas, **no precisión de un extractor**.

## Privacidad y límites

Informes exclusivamente locales. Se omite el campo de transcripción, **pero los valores semánticos libres pueden contener fragmentos privados**; no se presentan como informes publicables o totalmente libres de texto. La anotación `scope_id` tampoco fue resuelta por un modelo: es entrada del experimento.

Esta referencia recomputa el estado con hechos vigentes. No demuestra optimización Android, latencia en llamada, calidad del extractor ni precisión de fraude. Faltan referencias independientes, falsas alertas por llamada, retractaciones y tiempo desde evidencia suficiente; no procede instalarla como detector automático.
