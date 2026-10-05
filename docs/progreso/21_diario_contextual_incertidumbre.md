# 21 — Diario contextual y acción irresuelta

Fecha: 2026-10-04. Implementación local e instalación Android; detector **SHADOW**, sin bloqueo automático.

## Cambio implementado

- Diario privado asíncrono por decisión: identidad de fuente/generación, intervalos, evento aplicado, hechos/candidatos, cobertura desconocida, cola, tiempo de clasificación y aceptación de publicación.
- No registra texto de la conversación, credenciales ni razones arbitrarias. Cola de 128 entradas, límite de 2 MiB por archivo y 64 archivos propios; al agotar cuota se desactiva, sin borrar archivos anteriores. Fallos de disco no detienen captura/clasificación; cierre no bloqueante.
- `ACTION_UNRESOLVED` distingue una acción no comprendida cuando convergen indicios conectados de autoridad, presión y objeto sensible intacto. Mantiene insuficiencia: no reconstruye el verbo ni confirma fraude. Excluye controles de consejo, negación, relato, autoservicio y terceros.
- La aceptación del diario acredita publicación en StateFlow, **no renderizado ni lectura de la alerta**. Revisiones, retractaciones y generaciones siguen siendo explícitas.

## Validación ejecutada

**136 pruebas JVM y ocho pruebas Android correctas.** Incluyen privacidad, cuotas, fallo de escritura, publicación rechazada, retractación y acción irresuelta. La instrumentación sintética de progresión midió mediana 1,57 ms y p95 1,76 ms sin llamada: no es latencia extremo a extremo ni precisión de fraude.

APK actualizado conservando datos y pesos/perfil Whisper base CPU8. No se flasheó firmware en esta etapa. **Todavía no hay llamada nueva con este APK**, por lo que no se acredita progresión real ni desaparición de bloqueos.

## Alcance de publicación

Documentación curada. Implementación, recibos y material de llamadas permanecen en el workspace privado; el HEAD público no permite reproducir por sí solo estas pruebas. Revisión `disabled/unmanaged`.
