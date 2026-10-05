# 32 — Llamada contextual y replay ASR

Fecha: 2026-10-05. El usuario confirmó lectura literal de cuatro bloques inventados con pausas: conversación normal, consejo protector, relato pasado y petición sensible simulada. La referencia declarada no sustituye una alineación auditiva. No se publica transcripción, log ni identificadores de la llamada.

## Transporte y cobertura

- 8339 frames MEL únicos: ningún hueco, duplicado ni CRC inválido observado.
- Cuatro finales ASR cubren exactamente los 8339 frames recibidos.
- EOS presente; resto final de 20 muestras fuente (2,5 ms), no un frame entero perdido. El frontend registra 100 muestras de lookahead.
- Un único epoch de recepción durante la sesión; sin reconexión ni bytes descartados/rechazados observados.

No hubo captura UART simultánea: no se atribuye el resultado a congestión o a una causa ESP32. Esta sesión guardó MEL y texto, **no PCM/WAV**; no acredita calidad acústica ni escucha del audio original.

## Tiempo real medido

| Medida | Resultado | Alcance |
|---|---|---|
| Inferencia de ocho trabajos aceptados | 4,637–7,493 s; mediana 5,787 s | Después de ensamblar ventana |
| Primera respuesta | 15,498 s desde primer MEL registrado | Incluye 10,183 s de ensamblaje |
| Último trabajo | 2,349 s de cola + 7,493 s de inferencia | Espera retorno de cancelación anterior |
| EOS registrado → último resultado | 9,924 s | No se cumple máximo total de 7–8 s |
| Extractor, once publicaciones | p50 12,344 ms; p95/máximo 130,508 ms | Snapshots variables durante llamada |
| Enqueue → publicación del extractor | p50 13,483 ms; máximo 131,741 ms | No interfaz renderizada |

Ocho trabajos aceptados, uno cancelado, ninguno fallido. Once publicaciones aceptadas por propietario; errores y pérdidas observados del extractor cero. No se comparan directamente snapshots variables con el benchmark anterior de una sola cláusula.

Los clocks del receptor y de la inferencia tienen orígenes distintos; las demoras solo se calcularon con registros del mismo dominio temporal. El presupuesto de inferencia aceptado se cumple en esta sesión; la ventana y cancelación añaden espera.

## Interpretación: todavía insuficiente

El relato se mantuvo como pasado, no solicitud actual. El consejo protector quedó dividido entre ventanas y perdió su alcance combinado; no se convirtió en petición afirmativa de credenciales. La petición final conservó actores y destinatario, pero el ASR deformó objeto y canal: la gramática no los inventó y terminó **INSUFFICIENT**, sin precaución candidata ni alerta automática.

El baseline anterior publicó ausencia de indicios con suficiencia insuficiente. Esto **no prueba una llamada segura**. Se requieren presentación inequívoca de incertidumbre y evaluación de consejo/negación entre fragmentos. No se añadieron sustituciones específicas para hacer coincidir el guion.

## Control del mismo tramo fuera de la llamada

Se copió el mismo MEL registrado, verificando SHA, y se reprodujo el último intervalo (2339 frames) en Samsung por la ruta JNI productiva cancelable: mismo Base, CPU8, beam5, contexto completo, normalización productiva y sin prompt del guion. Una prueba instrumentada correcta; invocación nativa en reposo **6,359 s**, no latencia telefónica.

Las deformaciones clave y repetición del bloque persistieron en el replay. La segmentación y la puntuación textual no fueron idénticas, por lo que no se afirma igualdad exacta de hipótesis. Esto reproduce la degradación fuera del contexto en vivo; **no determina origen acústico/frontend ni descarta toda influencia de concurrencia**. La repetición es incompatible con el guion declarado de una sola lectura, pero no se atribuye una causa sin waveform.

Modelo/perfil productivos, APK y firmware no se cambiaron. Se preservaron fixture y resultados anteriores; el fixture se restauró byte a byte y los resultados nuevos se conservaron por append. El primer intento de restauración por stdin truncó la copia de prueba; se recuperó íntegramente del backup mediante transferencia de archivo y verificación binaria. La grabación MEL original permaneció intacta.

## Siguiente puerta

Comparar configuraciones/modelos sobre este mismo tramo, preservando negaciones, relatos y solicitudes sin insertar palabras del guion. Medir coste en Samsung antes de activar un perfil. Separadamente, reforzar alcance entre fragmentos y presentación de incertidumbre. Hace falta corpus independiente más amplio; no se atribuye tasa de precisión de fraude ni se da por completa la validación de los cinco pasos.
