# Guía de anotación y expansión semántica v2

## Alcance y origen

`public_synthetic_corpus_v2.jsonl` contiene **512 ejemplos nuevos inventados**, 64 familias de contraste y 16 plantillas de situación. No se leyó ni importó ninguna grabación, transcripción privada, guion de prueba anterior ni el test consumido del piloto inicial. Las 90 filas originales permanecen congeladas y no se incluyen en v2.

Es un conjunto **de desarrollo**, no un benchmark independiente: 384 filas / 48 familias para entrenamiento y 128 filas / 16 familias para desarrollo. No existe partición test. Las cuatro familias de objetos de una misma plantilla —y todas sus variantes— permanecen en la misma partición. Las pruebas verifican esta agrupación más amplia además del contrato de familia del validador.

Autoría: asistente del proyecto; **sin revisión humana independiente**. Todos los registros indican `real_call=false` y `fraud_truth=null`. Un aumento de métricas aquí no prueba detección en llamadas reales, nuevos acentos, ruido o robocalls.

## Qué se anota

Se conserva el esquema v1 y sus doce etiquetas. Los spans son índices Unicode Python `[start,end)` exactos sobre el texto, no offsets de bytes ni tiempos de audio.

- `REQUEST_CREDENTIAL`, `REQUEST_CODE`, `REQUEST_MONEY`, `REQUEST_REMOTE_ACCESS`: instrucción actual explícita dirigida al interlocutor. **Solicitud no equivale a fraude**. También se incluyen propósitos plausiblemente legítimos.
- `SENSITIVE_MENTION`: menciones de credenciales o códigos de autenticación, incluso dentro de consejos, relatos o negaciones. Un código postal/de entrega/referencia no recibe esta etiqueta solamente por llamarse código.
- `ADVICE`: recomendación de seguridad, no una petición de compartir o autorizar.
- `NEGATED_REQUEST`: negación explícita de la solicitud. La negación se refiere al span anotado; no borra otras solicitudes que pudieran aparecer en otro segmento.
- `REPORTED_REQUEST`: relato atribuido a otra persona, no orden actual del hablante al interlocutor.
- `ACTION_UNRESOLVED`: prefijo incompleto o verbo sintético ininteligible; no reconstruir una acción faltante como hecho confirmado.
- `AUTHORITY`: identidad institucional declarada, no autenticada.
- `PRESSURE`, `SECRECY`: plazo/consecuencia y petición de ocultamiento expresadas, no prueba suficiente de fraude por sí solas.

`actor` es el ejecutor o participante que sustenta el hecho, **no un campo de identificación biométrica**: ADDRESSEE para la instrucción actual, THIRD_PARTY para relatos, SPEAKER para menciones de gestión propia, UNKNOWN cuando no puede resolverse. Los spans de identidad usan SPEAKER.

`purpose` describe el propósito textual disponible: authentication, reference, postal, agreed_payment o support; no certifica legitimidad. El texto de situación/autoridad no transforma automáticamente un dato en una credencial.

**Actor y propósito todavía son metadatos de anotación**: el entrenamiento actual aprende las doce etiquetas, no cabezas dedicadas de actor/destinatario/propósito ni relaciones de evidencia.

## Contrastes y revisiones

Cada familia contiene ocho variantes: instrucción directa, consejo, negación, relato, gestión propia, prefijo incompleto, verbo ininteligible y petición con presión/ocultamiento. Las dos instrucciones directas son positivas para la misma acción; las otras seis no contienen etiquetas REQUEST.

Los prefijos y perturbaciones tienen `revision_of` apuntando a la variante completa de su familia, siguiendo el contrato del piloto. Es una relación de derivación editorial, **no una marca de tiempo ni una llamada progresiva real**. El corpus no tiene eventos de retractación y no valida por sí solo un ledger temporal.

La perturbación `[verbo ininteligible]` es un marcador inventado para la incertidumbre. **No simula una distribución de errores de Whisper**. No se debe interpretar una mejora sobre ese marcador como robustez ante errores acústicos reales.

## Reproducción y controles

Desde la raíz del repositorio, con Python del entorno local:

```text
python tools/semantic_fraud/validate_corpus.py tools/semantic_fraud/public_synthetic_corpus_v2.jsonl --development-only
python -m unittest discover -s tools/semantic_fraud -p test_expanded_corpus.py -v
```

`build_expanded_corpus.py --out <archivo-nuevo.jsonl>` crea un archivo nuevo de forma exclusiva; no sobrescribe el corpus congelado. La validación estándar sigue exigiendo train/dev/test; la opción development-only es explícita y no inventa un test.

SHA256 v2: `49af804d51fa483a4b0e33ef153949f57027ddbebaeaa18eadbe6ef02a365191`.

Soportes positivos de cada acción: 24 train / 8 dev. Autoridad, presión y secreto no están balanceados como clases binarias; la expansión no garantiza calibración ni distribución representativa.

## Revisión y evaluación que siguen pendientes

1. Dos anotadores deben revisar modalidades, alcance de negación, destinatario y evidencia; adjudicar desacuerdos y registrar acuerdo entre anotadores.
2. Ampliar redacción conversacional no templada, consejos positivos sin negación, solicitudes indirectas, auto-servicio, citas mixtas y cambios de propósito; evitar que signos/marcadores revelen la etiqueta.
3. Crear **un test nuevo y congelado**, con familias y autores independientes, después de seleccionar la configuración sobre desarrollo. No reciclar el test inicial ya consultado.
4. Mantener llamadas reales consentidas y sus transcripciones solamente locales. Anotar hechos contra lo realmente audible, no contra el guion previsto.
5. Medir por evento/prefijo: recuperación de solicitudes, falsos positivos en consejos/relatos/negaciones, abstenciones correctas, conservación y retractación de evidencia y demora end-to-end.
6. Robocall, voz sintetizada y fraude son objetivos distintos. Este corpus textual no valida detección acústica de automatización.

### Calidad lingüística pendiente

La generación combinatoria puede producir formulaciones poco naturales o discordancias de artículo/operación (por ejemplo, el tipo de error «el cuota» o «autorizar el control» no debe considerarse una redacción revisada). La regla actual usa «la» para cuota/conexión y «el» para pago/importe/abono/acceso/control/permiso, pero eso no certifica concordancia ni naturalidad del conjunto. No se corrigieron los datos después de iniciar el entrenamiento. Los ocho tests aseguran contratos estructurales, agrupación y balance, **no calidad semántica ni gramatical**. Hay 512 variantes de solo 16 plantillas de situación: no son 512 observaciones independientes. Una revisión posterior debe crear una versión nueva con hash nuevo, no editar silenciosamente v2.
