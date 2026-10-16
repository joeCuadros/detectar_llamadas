# 10 — Primera llamada legítima con contexto SHADOW

> Registro público agregado del workspace, 2026-10-04. No incluye conversaciones,
> transcripciones privadas ni identificadores de dispositivos. Publicar este
> capítulo no publica la implementación local ni certifica un clon limpio.

## Resultado observado

La prueba empleó un guion legítimo con reunión, compras, referencia de entrega,
negaciones de peticiones y consejos de seguridad. Después del análisis inicial,
el usuario confirmó que el interlocutor leyó el guion literalmente. Esa referencia
permite un scoring descriptivo; no sustituye adjudicación acústica independiente.

- **MEL:** 720 paquetes con CRC válido; 5712 frames; fuente de 57,1275 segundos;
  cero huecos observados y EOS recibido/escrito. El manifiesto final no marca
  incompletitud, error ni pérdida del writer.
- **ASR:** finales aceptados de 2000 + 2000 + 1712 frames, con rangos disjuntos.
  Todos los frames llegaron al consumidor; quedan 60 muestras fuente, 7,5 ms,
  de borde del frontend centrado, no una cola de frames descartada.
- **Interfaz:** resultado final observado `Sin indicios observados`. Esto no
  significa llamada segura, ni demuestra comprensión correcta. No hay registro
  de todos los niveles intermedios: no afirmar ausencia de falsas alertas durante
  cada instante de la llamada.
- **Texto:** se conservaron conceptos de compras, pero persistieron errores en
  hora, referencia numérica, vocabulario de credenciales y negación subordinada.
  La cobertura técnica corregida no equivale a precisión lingüística resuelta.

## Scoring con referencia confirmada

Referencia de 75 tokens frente a 76 tokens reconocidos. Con minúsculas, eliminación
de tildes y separación alfanumérica: **21 ediciones / 75 = WER 28 %**. Una variante
que convierte únicamente palabras numéricas de cero a diez a dígitos da
**20 / 75 = 26,67 %**. No divide números agrupados para reconstruir dígitos faltantes.

Se incluye todo el texto capturado, por lo que palabras adicionales de preparación
se contabilizan como inserciones. Es una llamada de desarrollo con guion confirmado,
no una estimación de precisión general ni una evaluación independiente del audio.
WER tampoco mide confianza ni probabilidad de fraude.

## Demora y ajuste posterior

La primera inferencia aceptada terminó 14,536 s después del primer MEL recibido.
La última final terminó 16,915 s después de recibir EOS, 74,025 s desde el primer
MEL. Es reloj monotónico de recepción/inferencia, no tiempo desde una palabra
verificada ni desde el inicio telefónico.

Dos provisionales de 3000 frames terminaron descartados después de consumir
4,714 y 9,627 segundos de inferencia: **14,341 s de trabajo no publicado**.
Las finales esperaron aproximadamente 4,702 / 9,604 / 10,443 s en cola.
No sumar esos tiempos como una mejora garantizada de latencia total.

Se eliminó la programación automática del provisional de 3000 frames. Se mantienen
los avances de 1000/2000, los frames originales, límites de memoria y finales
disjuntos. EOS exactamente en 3000 sigue entregando el final completo; sin EOS ni
nuevos frames permanece la revisión de 20 segundos. El cambio pasó **87 pruebas
JVM sin fallos/errores**, compilación APK/AndroidTest y actualización `install -r`
verificada por hash, conservando modelo y datos. Falta medir otra llamada.

## Regresión VAD: límite localizado, causa no demostrada

La anotación auxiliar registró 118 `UNKNOWN_GAP`: 110568 muestras, **13,821 s /
24,193 %** de cobertura desconocida. Evaluadas y desconocidas suman exactamente
457020 muestras fuente. EOS real de 84 muestras lleva 172 de padding de decisión;
ese padding no cuenta como audio real ni modifica la entrada Whisper.

No aparecen marcadores de desbordamiento de cola Android, fallo de backend o cambio
de generación en el registro. La evidencia localiza saltos de offset entre paquetes
aceptados por el acumulador VAD; incluye fragmentos parciales descartados al reset.
No equivale exactamente a bytes perdidos ni permite distinguir firmware raw,
firmware wire o recepción/parser sin contadores/captura contemporáneos.

Los huecos tienen mediana 88 ms, p95 298 ms y máximo 344 ms. Hay más cobertura
desconocida desde los 20 s, pero faltan tiempos de recepción por anotación para
atribuir causalidad al cómputo Whisper. **No ajustar RF o colas a ciegas.** VAD
permanece `SHADOW_NO_GATING`; no elimina frames ASR ni decide fraude.

## Próxima validación y reversión

1. Repetir el caso legítimo con el APK nuevo y referencia hablada confirmada.
2. Capturar contadores contemporáneos de VAD y recepción para localizar pérdidas.
3. Comparar cobertura, demoras y niveles provisionales/finales antes de probar
   el caso sospechoso y el ambiguo. No entrenar ni calibrar con un único ejemplo.

El ajuste de latencia puede revertirse junto a su test de ensamblador, sin cambiar
firmware, modelos o grabaciones. Restablecerlo vuelve a programar trabajos de
3000 frames potencialmente descartados. No reinstalar borrando datos para revertir.
