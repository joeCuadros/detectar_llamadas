# 23 — Separar tema de modalidad en el entrenamiento

Fecha: 2026-10-04. Hallazgo del código y experimento implementado, no causalidad demostrada.

El sampler multietiqueta de [SetFit](https://github.com/huggingface/setfit) 1.2.0 considera positiva una pareja cuando comparte **cualquier** etiqueta. Por tanto, una petición de credencial y un consejo de no compartirla pueden acercarse por compartir `SENSITIVE_MENTION`, aunque sus modalidades sean opuestas. Auditoría del entrenamiento sintético: 409 pares positivos únicos sin autopares; 177 cruzan petición/no petición y 132 de estos comparten mención sensible. Es un riesgo del objetivo; no prueba que explique por sí solo el fracaso inicial.

Se implementó un objetivo contrastivo escalar `modality-v1`: petición actual, consejo, negación, relato, acción irresuelta u otro, con prioridad explícita en ese orden. El encoder aprende ese contraste y después la cabeza vuelve a las doce etiquetas originales. Distintos objetos pueden compartir modalidad; actor y propósito todavía no se aprenden mediante cabezas propias. Se prueban el sampler real instalado y la restauración de estrategia incluso ante excepciones.

En desarrollo disminuyen los falsos positivos de los seis controles de 1 a 0, pero macro-F1 baja de 0,5389 a 0,5002 y sigue por debajo del control congelado 0,5420. No se presenta como mejora universal ni se activa para fraude. Consultar [métricas y límites del piloto](22_piloto_semantico_espanol.md).

Base metodológica: [paper SetFit](https://arxiv.org/abs/2209.11055) y [documentación multietiqueta oficial](https://huggingface.co/docs/setfit/en/how_to/multilabel). No garantizan resultados españoles telefónicos ni latencia en el Samsung.
