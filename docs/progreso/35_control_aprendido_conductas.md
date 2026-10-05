# 35 — Control aprendido: no desplegar por un score de plantilla

Fecha: 2026-10-05. Se implementó y ejecutó un control local TF-IDF de palabras/bigramas y caracteres, regresión logística balanceada y cabezas de etiquetas observables/modalidad. No procesa audios ni accede al celular; no es un LLM ni un clasificador de fraude validado.

## Medidas reproducidas

- Corpus español sintético existente: 384 train / 128 desarrollo; vocabulario ajustado solo en train, 3889 features.
- Entrenamiento CPU: 0,343 s; exportación numérica JSON de 2.375.100 bytes. No se instaló en Android.
- Macro-F1 de etiquetas en desarrollo templado: 0,976. Modalidad: 1,000.
- Desarrollo cruzado ya expuesto de otra fuente sintética: macro-F1 de etiquetas 0,326; modalidad 0,200. Cuatro falsos pedidos entre seis controles negativos difíciles.
- Nuevo lote congelado antes de la implementación: 80 frases inventadas, 20 familias, 40 preocupaciones conductuales propuestas y 40 negativas/abstenciones. Proxy predeclarado de solicitud actual: TP16 / FP12 / FN24 / TN28.

**Decisión: rechazado para avisos y despliegue móvil.** La rapidez no compensa la confusión entre consejo, relato, autoservicio y petición actual. La puntuación alta en plantillas es incompatible con afirmar buena transferencia contextual.

Las etiquetas del lote son expectativas normativas sintéticas **no revisadas por humano**, no verdad de fraude; el proxy solo usa modalidad actual y cuatro etiquetas de petición. Por tanto, sus omisiones también incluyen conductas fuera de esa taxonomía. No son métricas de precisión real, WER, validación retenida ni comparación universal con otros modelos. El desarrollo cruzado ya había sido examinado anteriormente: no se presenta como test nuevo independiente.

## Contratos comprobados

Cinco pruebas Python correctas: texto sin reparar/truncar, particiones válidas, categorías modales necesarias, vocabulario sin texto de desarrollo y paridad de scores del JSON exportado. Comando desde `tools/semantic_fraud`: `python -m unittest test_tfidf_behavior_probe -v`, con el entorno local de evaluación. La primera exportación falló por enteros NumPy no serializables; se corrigió antes de evaluar el lote congelado, preservando el log fallido. No se modificaron etiquetas tras ver predicciones.

Las medidas de feature/predicción por batch (128: 21,45 ms; 18: 4,57 ms) son del PC, no latencia móvil ni telefónica. Los scores son hipótesis no calibradas; no se traducen a participantes, finalidad verificada o probabilidades de fraude.

## Siguiente implementación elegida

Separar reconocimiento del objeto y reconocimiento de coacción: una orden literal, un plazo y una consecuencia adversa explícitos pueden justificar precaución aun si el dato pedido es desconocido. Mantener fuente, modalidad, retractación y límites de cobertura; no corregir palabras para forzar el guion.

La separación entre señales interpretables y combinación decisoria está motivada por [Wu et al., ACL 2026](https://aclanthology.org/2026.findings-acl.1025/). La implementación local será un control determinista: no reproduce su modelo entrenado, corpus ni resultados y no hereda su precisión. Fuente/corpus/pruebas permanecen en el workspace local; Git público contiene documentación curada, no pesos o conversaciones.
