# Contrato contextual de alcance amplio (piloto)

Este contrato separa **anotaciones humanas/autorizadas**, scores de modelos y decisiones de la trayectoria. No extrae hechos automáticamente de Whisper ni confirma fraude, identidad o legitimidad. Los 37 escenarios publicados son inventados, diagnósticos, no un conjunto independiente de evaluación.

## Unidad y atribución

- Un evento UPSERT reemplaza íntegramente un intervalo `(source,start,end)` de una sesión/generación. `revision` debe resolver el orden en el consumidor. RETRACT y RESET llevan texto/facts vacíos. FINAL significa estabilidad de transcripción, no verdad de la anotación.
- `start/end` son posiciones de fuente abstractas. En estas fixtures son inventadas: **no milisegundos medidos**, latencia ni alineación acústica.
- Cada hecho tiene `support.start/end`: índices de caracteres Unicode Python, inicio inclusivo/final exclusivo, dentro del texto literal del evento. Son apoyo textual a nivel de cláusula, **no tiempos de palabras en el audio**. Al integrar Kotlin se requiere conversión explícita de puntos Unicode a índices UTF-16.
- Una cláusula puede apoyar varios hechos, incluso negación y una acción propia en la misma frase. El validador comprueba estructura/límites, **no que la interpretación semántica sea correcta**.

## Participantes, acción y propósito

- `requester`: quien inicia la solicitud; `actor`: quien debe actuar; `recipient`: quien recibe la información, fondos o acceso. CALLER/ADDRESSEE dependen de la dirección declarada de esta conversación; no asumir que cada voz ASR es CALLER.
- THIRD_PARTY representa terceros sin atribuirles identidad verificada. SELF significa acción o destino propio del actor (por ejemplo, introducir un código en su propia aplicación), no siempre el hablante.
- `identity`, `channel` y `purpose` son valores **declarados**, nunca verificados. Que diga “oficial” no autentica un canal. No inferir destinatario, finalidad o actor no expresado: utilizar `UNKNOWN`.
- `scope_id` identifica el episodio semántico anotado, no una identidad global ni prueba inferida por un modelo. Usar `UNKNOWN` si la relación temática es incierta. Coincidir en actor no permite mezclar urgencia de una reunión con una solicitud sobre una cuenta: converger solamente con el mismo scope no desconocido y participantes compatibles. Reiniciar la pertenencia al cambiar el tema; las anotaciones existentes deben sustituirse si se corrige esa relación.
- `action/object` son vocabularios abiertos y acotados, no una lista cerrada de fraudes. El motor de alertas debe abstenerse ante combinaciones no implementadas; registrar acciones de ubicación, documentos, autorización, instalación, verificación y permanencia, además de dinero/credenciales.
- Modalidad CURRENT_REQUEST/ADVICE/NEGATED/REPORTED/HYPOTHETICAL/UNRESOLVED distingue intención actual del relato o prevención. Conservar el marco que gobierna la cláusula; no aislar “clave” de “nunca comparta”.
- STATEMENT representa una afirmación clara sin solicitud, por ejemplo la acción propia «Voy a cambiar mi contraseña». No convertirla en UNRESOLVED ni fabricar un requester. Su actor puede ser SELF y no aporta una solicitud de fraude por mencionar credenciales.
- Tácticas URGENCY/THREAT/REWARD/AUTHORITY/SECRECY/ISOLATION/TRUST/OBSTRUCTION son indicios descriptivos, no fraude. `[]` indica ningún indicio anotado, `["UNKNOWN"]` desconocido; no mezclarlos con tácticas conocidas.

## Apertura y cobertura

`phase` OPENING/DEVELOPMENT/ACTION indica fase narrativa anotada, no un orden obligatorio ni que una llamada vaya a ser peligrosa. Una solicitud puede aparecer en la primera intervención.

`coverage` COMPLETE solo afirma cobertura del intervalo de fuente. INCOMPLETE/UNKNOWN y `gap_before` permiten abstención contextual. Ninguno demuestra que el ASR reconoció correctamente las palabras. Separar estos metadatos de la certeza semántica y de la identidad del hablante.

## Límites y siguiente evaluación

Seis fixtures de trayectoria aíslan una solicitud explícita seguida de presión; un cambio de episodio; presión sobre otra persona; un hueco de cobertura; un código postal que no debe tratarse como OTP; y una revisión exacta que sustituye la solicitud por consejo. Son contrastes de política sobre anotaciones inventadas, no precisión aprendida. El esquema no incorpora estados esperados: el runner puede admitirlos como metadatos independientes de política, nunca como verdad de fraude.

Máximo 4096 caracteres y 32 hechos por evento; 100 eventos por fixture. Rechazar campos extra, nulos ambiguos, booleanos como enteros y spans vacíos/fuera de límites. Estos límites son guardas del prototipo, no capacidad de llamadas en producción. Hace falta revisión independiente de anotaciones, guías sobre correferencias y pruebas con ASR real antes de evaluar precisión. No hay `fraud_truth` adjudicado, probabilidad calibrada ni detector de robocall en estas fixtures.
