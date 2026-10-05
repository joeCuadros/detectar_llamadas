# 20 · Repetición: límites del detector y cancelación

Fecha: 2026-10-04. Dos llamadas de prueba locales con el mismo guion ficticio; el usuario confirmó lectura igual en ambas. Sin cambios de código, modelo, perfil, APK o firmware durante esta evaluación. Review: disabled/unmanaged. Datos y texto reales privados.

## Resultado contextual

La UI recuperada después de la segunda llamada continuó mostrando **sin indicios observados** con evidencia parcial. Es un fallo de detección en el escenario controlado, no evidencia de legitimidad. No se observó el snapshot final de la primera llamada ni una cronología contextual persistente: no atribuir retrospectivamente niveles o tiempos de alerta.

La primera transcripción deformó el imperativo por una eliminación de carácter; la segunda lo sustituyó por una frase distante. El fallback de la etapa 19 solo permite una sustitución de carácter bajo restricciones de posición, forma enclítica, posesivo y objeto intacto. Ambas construcciones quedan fuera de ese contrato; no es un fallo de instalación ni motivo suficiente para convertir frases ambiguas en peticiones confirmadas.

No se añadieron nuevas excepciones para perseguir el guion. Banco, urgencia y palabras sensibles también pueden aparecer en consejos legítimos, negaciones o relatos. Un futuro diagnóstico debe distinguir **mención sensible con acción no entendida** de petición comprobada y mostrar abstención explícita, no rellenar las palabras esperadas.

## Cobertura

La primera llamada entregó 3709 frames MEL únicos y la segunda 2026, con CRC válidos, sin huecos ni duplicados. Los finales ASR cubren todos los frames recibidos. Ambas tienen EOS y cierre completos, sin drops del escritor. El desfase de 40 muestras fuente por EOS es menor que un hop de 80 y no representa un hueco de transporte. No hubo logger UART simultáneo en esta repetición: no extrapolar los contadores de la etapa 19.

## Latencia

En la primera llamada, las cuatro inferencias aceptadas duraron entre 5,076 y 6,680 s; el resultado final llegó aproximadamente 5,425 s después de EOS.

En la segunda, el provisional obsoleto devolvió el control unos 3,414 s después de presentarse su sucesor final. La cola final fue 3,415 s y su inferencia 6,537 s: el resultado llegó aproximadamente **10,025 s después de EOS**. La cancelación cooperativa no garantiza devolución inmediata; faltan timestamps de la petición y de la observación efectiva del callback y timings por fase para explicar esta espera.

Las métricas son por trabajo o desde EOS, no una garantía de respuesta desde que se habla. El presupuesto de 7–8 s todavía no se cumple de manera consistente. No se atribuye automáticamente la demora a radio, ruido, temperatura o una fase nativa sin mediciones de esa ejecución.

## Próximo cambio, todavía pendiente

1. Diario privado acotado de revisiones, decisiones, motivos y tiempos para medir progresión y retractación observadas en vivo.
2. Estado explicable de acción irresuelta, sin marcarla como solicitud ni llamada legítima; corpus contrastivo congelado antes de modificar el detector.
3. Instrumentar petición/observación de cancelación y replay de los mismos spans para separar demora nativa, cola y concurrencia.
4. Evaluar un encoder semántico multietiqueta con actor, modalidad, negación/cita y finalidad. No hay detector entrenado seleccionado ni precisión retenida demostrada.

No activar bloqueo automático, reconstrucciones del guion ni probabilidades de fraude sin calibración. Esta repetición expone el límite del prototipo; no valida la eficacia del fallback para variaciones arbitrarias.
