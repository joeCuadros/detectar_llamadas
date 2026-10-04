# 06 — Contexto incompleto y clasificación progresiva de bajo coste

> Alcance de publicación: este hito documenta cambios y pruebas ejecutados en el workspace de desarrollo. La implementación y los fixtures privados pueden no estar publicados en estos commits; los comandos requieren el código y entorno correspondientes, no se certifica reproducción desde un clon limpio.


## Objetivo y estado

Interpretar fragmentos durante la llamada, acumular evidencia revisable y actualizar nivel de sospecha con poca demora/coste. **Investigación y probes realizados; clasificador todavía no implementado ni instalado.** Puede desarrollarse con ASR imperfecto, pero interpretación aproximada no prueba qué se dijo ni que haya fraude.

El análisis lingüístico corresponde al móvil. Robocall/automatización y fraude son ejes independientes; una llamada automatizada puede ser legítima. MFCC o VAD no clasifican intención por sí solos.

## Arquitectura recomendada

```text
Resultado ASR aceptado + identidad + rango + revisión + cobertura
 → cola contextual acotada
 → ledger de evidencias apoyadas / contradichas / desconocidas
 → reglas contextuales + encoder pequeño ajustado al dominio
 → nivel ordinal explicado y revisable
      └─ LLM opcional ante ambigüedad material
```

No ejecutar un LLM con cada fragmento. Procesamiento local evita tarifa API por llamada, **no** coste de batería, memoria, entrenamiento o ingeniería. No se ha demostrado todavía un ganador de coste/calidad concurrente en el teléfono.

## Evidencia, negación y revisiones

Conservar acción/objeto, solicitante cuando esté disponible, identidad alegada no verificada, urgencia/secreto, cita/negación, soporte literal, intervalo y revisión. Separar hipótesis inferida de palabra reconocida; no reconstruir contraseñas, códigos o negaciones por intuición.

Ejemplos sintéticos: «no solicito contraseñas» no es petición; «no necesito dinero, sólo el código» sí mantiene petición de código. Un número de referencia no es automáticamente OTP. Revisiones de la misma ventana reemplazan/retractan evidencia: no sumarlas como observaciones independientes.

Estados iniciales: información insuficiente, sin indicios relevantes observados, indicios, sospecha elevada. “Sin indicios observados” **no significa segura**. No porcentajes de fraude sin calibración ni bloqueo automático. El texto telefónico es entrada no confiable; nunca puede cambiar instrucciones o ejecutar acciones.

## Experimento de baseline, resultado adverso

Se probó localmente en PC un NLI multilingüe L6 de aproximadamente 107 M parámetros, con **28 pares manuales** y dos formulaciones uniformes. Coincidencias con expectativa manual: **15/28 y 14/28**. Medianas por par: 19,39 ms y 16,66 ms, excluyendo carga inicial.

Falló solicitudes directas de credenciales, dinero y códigos, aunque resolviera negaciones simples. Siete tests de utilidad/contrato y tres controles básicos de inferencia pasaron; eso no convierte el modelo en detector útil. **No se seleccionó NLI genérico como único clasificador.** Las cifras no son precisión de fraude real ni latencia móvil.

Probes: `tools/context_nli_probe.py` y `tools/test_context_nli_probe.py`.

```powershell
python -m unittest discover -s tools -p "test_context_nli_probe.py"
```

## Siguiente incremento recomendado

1. Resolver tail ASR de 690 ms y definir commit/reemplazo seguro para overlap; no anexar texto ingenuamente ni superar 3000 frames.
2. Emitir resultados aceptados y discontinuidades hacia un worker contextual; no leer UI/archivos por polling ni bloquear receptor/ASR.
3. Implementar ledger y reglas en modo evaluación SHADOW con incertidumbre/retractaciones.
4. Comparar encoder ajustado y LLM ocasional sobre llamadas/hablantes/guiones separados, negativos difíciles y prefijos.
5. Medir recall a falsos avisos fijados, abstención, tiempo desde evidencia audible a alerta, p50/p95, batería/RSS y backlog concurrente.

La primera revisión ASR reciente tardó ~15,94 s desde primer MEL: un clasificador barato no elimina esa espera upstream. Actualizar Whisper o añadir LocalAgreement son candidatos controlados, no mejoras ya desplegadas.

Fuentes: [LocalAgreement / Whisper-Streaming](https://arxiv.org/abs/2307.14743), [SimulStreaming](https://github.com/ufal/SimulStreaming), [corrección contextual ASR](https://aclanthology.org/2025.coling-industry.32/), [señales semánticas y detección](https://aclanthology.org/2026.findings-acl.1025/). Sus resultados no se extrapolan automáticamente al español telefónico o al móvil de este proyecto.
