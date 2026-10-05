# 28 — Referencias y candidato de extracción

Fecha: 2026-10-04. Documentación curada del workspace local; no garantiza reproducción desde un clon público.

## Puerta humana pendiente

Se prepararon doce frases **inventadas**, en dos tandas, con acciones, modalidades, participantes, destinatario, canal, finalidad declarada y soporte textual. Son referencias de desarrollo propuestas, no un test independiente ni verdad de fraude. El usuario aceptó revisar el lote; todavía no aprobó sus interpretaciones. Todas permanecen `REVIEW_REQUIRED`.

Las aprobaciones futuras deben identificar versión/hash y alcance: campos semánticos, no alineación léxica al audio. La finalidad declarada no prueba legitimidad; un código postal no es un código de autenticación. Negar dinero no niega una petición distinta de credenciales. No se incorporaron llamadas reales al lote.

## Dos candidatos separados

1. Gramática Kotlin española local: extracción literal y roles conservadores. Es un **baseline de reglas**, no un modelo entrenado que comprenda cualquier conversación. Una acción requiere verbo; un objeto sensible aislado no fabrica una solicitud. Un objeto principal por cláusula es una limitación conocida.
2. Sonda aprendida PC: [GLiNER2](https://github.com/fastino-ai/GLiNER2), modelo [gliner2.5-multi-v1](https://huggingface.co/fastino/gliner2.5-multi-v1), revisión `2ca71aafb3446d9014e1c55c7ff51c9bc7209c47`, Apache-2.0. Entorno aislado GLiNER2 2.0.0/Transformers 4.57.6; no se alteró el entorno previo.

La sonda exige pesos locales, impide código remoto, valida spans literales y rechaza truncación/desbordamiento. Distingue hablante, actor y destinatario, pero **no resuelve automáticamente roles ni enlaza episodios**. Sus candidatos no son hechos confirmados. La única inferencia ejecutada fue una frase inventada de salud del paquete bajo el esquema anterior: produjo también un candidato incorrecto de score bajo. No demuestra calidad. No se ejecutó inferencia de calidad sobre el lote pendiente.

No se acreditó exportación ni compatibilidad Android del modelo aprendido; no fue instalado en el Samsung. El umbral de extracción no es probabilidad de fraude. La comparación con las referencias solo comenzará tras revisión efectiva y quedará etiquetada como desarrollo, no precisión general.

## Verificación y límites

La batería Python inicial pasó 132 pruebas. Tras añadir actor separado y protección contra sobrescritura, la sonda pasó ocho pruebas específicas. Son contratos de código, no validación semántica retenida.

Los informes, pesos, recibos y datos reales permanecen locales. El modo receipt-driven sigue `disabled/unmanaged`; la aprobación humana de anotaciones es una puerta de datos distinta, no una aprobación artificial de código.
