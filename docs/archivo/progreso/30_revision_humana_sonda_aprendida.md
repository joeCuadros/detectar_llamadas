# 30 — Revisión humana y sonda aprendida

Fecha: 2026-10-05. El usuario aprobó los significados mostrados de las doce frases inventadas en dos tandas. La aprobación no cubre spans individuales, etiquetas no mostradas ni verdad de fraude. Recibos privados enlazan las respuestas reales a hashes del corpus/ítems; no se inventaron identificadores de mensajes.

Se ejecutó extracción real sin alimentar anotaciones esperadas al modelo. El conjunto es **desarrollo reutilizado**, no test retenido. Los ajustes posteriores observan esos mismos casos, por lo que no se atribuye precisión general.

## GLiNER2.5 multilingüe: resultados locales

Modelo y revisión fijados en la etapa 28; CPU PC, un hilo, pesos locales. Dos esquemas registrados con orden completo y hash:

| Esquema | Resultado | Tiempo forward de doce frases |
|---|---|---|
| Hablante como primer campo | Las doce devolvieron respuesta vacía | 10,947 s |
| Acción como primer campo | Seis devolvieron candidatos parciales; seis quedaron desconocidas | 10,572 s |

Acción primero: mediana forward 0,872 s por frase, máximo 0,992 s. Excluye carga, hashing y preparación; **no es coste móvil ni latencia de llamada**.

Fallos cualitativos: perdió negación/condición del consejo protector, convirtió una prohibición de divulgar en una táctica y ancló una petición negada de dinero omitiendo la siguiente solicitud de código. Participantes y modalidad siguen sin resolución fiable. Candidatos de confianza baja no pasan a hechos confirmados. No hay ganador validado ni activación de alertas.

La primera ejecución abortó porque el wrapper rechazaba `{}`. Se verificó en el runtime oficial que puede omitir la clave de registros cuando no hay instancias decodificadas. El wrapper ahora acepta **solo ese vacío exacto** como todos los campos desconocidos; sigue rechazando formas inesperadas. Diez pruebas de contrato correctas. Vacío no significa llamada segura ni “no fraude”. Se conservaron el fallo original y los diagnósticos por ítem.

El primer campo como ancla y la obligatoriedad de campos pueden influir en la ausencia de registros, según el runtime local. Es una hipótesis, no una causa demostrada ni un defecto general del modelo. Estas dos configuraciones concretas no sirven todavía como detector; no se extrapola el resultado a cualquier esquema o adaptación de GLiNER.

La integración móvil conserva el extractor gramatical como baseline SHADOW. La sonda aprendida permanece en PC, sin exportación Android acreditada. Pesos, recibos e informes individuales son privados; esta documentación no publica llamadas reales.
