# 29 — Extractor aislado en Samsung

Fecha: 2026-10-04. Implementación en el workspace local y APK actualizado; publicación pública limitada a documentación.

## Integración

El `ContextWorker` existente conserva ledger y clasificador. Después de evaluar el baseline ofrece un snapshot a un consumidor independiente: cola de ocho snapshots, hilo propio, StateFlow y tarjeta UI separados. No se creó otro `ContextWorker`, que habría desplazado al propietario del detector anterior.

El extractor gramatical identifica solicitudes, consejo, relato, negación, hipótesis y acciones propias con soporte UTF-16. Reevalúa snapshots, no acumula permanentemente hechos de cada hipótesis ASR. El ledger permite reemplazar provisionales; los finales comprometidos siguen inmutables. Solo referencias explícitas y cobertura conectada permiten vincular episodios; actor/tema compartido no bastan.

Pérdidas, errores, capacidad agotada y cierre producen insuficiencia. La propiedad y secuencia más reciente rechazan resultados tardíos. La tarjeta se etiqueta **gramatical / SHADOW / no confirma fraude**. No bloquea llamadas ni emite probabilidades calibradas. La regla de precaución es conservadora: aún no prueba detectar el guion telefónico ni comprender solicitudes implícitas amplias.

Diario asíncrono separado: categorías y offsets, sin transcripción, finalidad literal, identidad declarada, claves ni identificadores de teléfono/sesión. Cola 128, archivo 2 MiB, máximo 64 archivos propios, sin borrar registros previos. Los offsets de texto no se presentan como timestamps léxicos del audio.

## Puertas ejecutadas

- Gradle: 182 tests encontrados, **181 ejecutados sin fallos**, un replay opt-in omitido. APK principal e instrumentación compilados.
- Se corrigió una carrera de aserción en un test preexistente: observar `resultsComplete` no sincroniza la publicación posterior de su evaluación. Ahora espera acotadamente la evaluación esperada; se mantienen las aserciones originales. No se alteró el runtime para esconder el fallo.
- Samsung A71: **cinco pruebas Android correctas**, incluyendo flujo real `ContextWorker → extractor`, progresión/retractación y contratos del baseline.
- Una cláusula sintética corta, en reposo: extracción p50 **2,547 ms**, p95 **6,291 ms**, 30 muestras después de cinco calentamientos. No mide HFP, Whisper concurrente, interfaz renderizada ni latencia desde el habla.
- Antes de instalar: teléfono sin llamada y sin archivos `.part`. Actualización `install -r`, sin desinstalar. SHA-256 APK `6ff26ef6e7bf2b6616c4d02c56d4828e06a34307797e3b96a0ef5bfa0d91fafe`.
- Modelo Whisper verificado antes/después sin cambios; firmware sin flash. Grabaciones y configuración preservadas.

## Estado de los cinco pasos

1. Referencias preparadas; aprobación semántica humana pendiente.
2. Extractor de reglas implementado; sonda aprendida preparada, sin ganador de calidad validado.
3. Memoria incremental integrada en SHADOW con pruebas de aislamiento.
4. Contratos de secuencia probados; evaluación semántica sobre referencias revisadas y test independiente pendientes.
5. APK instalado y smoke móvil correcto; llamada concurrente nueva, coste sostenido y precisión contextual pendientes.

No se declara la entrega completa ni funcionalidad antifraude validada. Los 7–8 s aceptados corresponden al presupuesto ASR previo, no a una garantía total demostrada por estos tests. Robocall/spoofing requieren evidencia adicional; la gramática sola no los determina.
