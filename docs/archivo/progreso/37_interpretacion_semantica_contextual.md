# 37. Interpretación semántica contextual: desarrollo y límites

Fecha: 2026-10-05. Estado: **en desarrollo; todavía no desplegado en el teléfono**.

## Por qué cambiamos de enfoque

Las cuatro llamadas de prueba no validaron el detector anterior: no produjo avisos en los dos casos benignos, pero tampoco en la solicitud de un código ni en la coacción. En la última llamada sobrevivieron la solicitud, el plazo y la consecuencia adversa; el intérprete no relacionó las frases. La captura registrada no mostró pérdidas de paquetes en esos dos casos positivos. Eso no prueba calidad acústica ni exactitud de Whisper.

Ampliar diccionarios no resuelve esa dependencia. El nuevo backend interpreta contexto original sin necesitar previamente un verbo u objeto reconocido por la gramática. La gramática queda como baseline, no como filtro de entrada del modelo.

## Arquitectura implementada, todavía sin modelo móvil conectado

- Entrada desde las revisiones vigentes de `ContextLedger`, no desde texto visual acumulado.
- Componentes contiguos de fuente; no juntar frases a través de huecos desconocidos.
- Contexto acotado de segmentos completos, con omisión explícita cuando se supera el límite.
- Identificación de sesión, generación y revisión mediante huella del contenido original.
- Un trabajo en ejecución y únicamente la última entrada pendiente: reemplazar trabajo obsoleto no significa perder audio.
- Correcciones invalidan inmediatamente resultados anteriores. Una respuesta tardía no puede convertirse en aviso de otra revisión o llamada.
- La invalidación publica un estado `PENDING` sin hallazgos: no basta con limpiar una variable si la interfaz sigue mostrando el aviso anterior.
- Resultados tipados: intención, modalidad, roles, finalidad, evidencias y nivel ordinal revisable. Identidad textual no equivale a identidad verificada.
- Modelo no disponible, error o resultado inválido producen incertidumbre explícita, no una declaración de llamada segura.

Una cita exacta valida procedencia, **no demuestra que el modelo haya interpretado correctamente esa cita**. La validación semántica requiere referencias independientes. El módulo no está conectado a avisos de producción ni contiene un modelo ganador simulado.

Verificación del módulo: 11 pruebas específicas, incluyendo inferencia bloqueada y reemplazos concurrentes; suite JVM completa de 259 pruebas, sin fallos ni omisiones, y construcción del APK de desarrollo correcta. No se instaló ese APK: esto valida infraestructura, no un detector semántico móvil.

## Comparación local en curso

Se comparan inferencia multilingüe de implicación textual y modelos generativos pequeños con salida estructurada. Las transcripciones reales permanecen locales; no se envían a una API externa. Modelos, registros, respuestas y detalles privados no se publican en Git.

Hay 24 casos sintéticos contrastivos nuevos, congelados antes de observar sus resultados, junto con el lote previo de 80. Cubren solicitudes indirectas, anáforas, consejos, relatos, negación selectiva, solicitudes benignas, errores de escritura e instrucciones maliciosas dentro del contenido. Sus expectativas son de desarrollo y **no están revisadas por personas**: no son etiquetas de fraude real ni una validación clínica, legal o poblacional.

Huella SHA256 del lote nuevo: `b56a9d37a1f4d5d18790d4e628af66fce288e0441e4647ed28c7141c3ad916b7`.

Las primeras pruebas con una salida extensa de múltiples campos mostraron errores de atribución y abstenciones en modelos pequeños. Se conserva ese resultado adverso; no se presenta un modelo como ganador por ser más reciente o por responder JSON válido. Una comparación posterior con una tarea compacta es un experimento nuevo, no validación independiente después de ajustar el prompt.

### Primeros resultados completos: modelos no seleccionados

Cada celda muestra aciertos positivos / positivos omitidos / avisos indebidos / negativos sin aviso. Un negativo sin aviso puede ser abstención: **no es una llamada declarada segura**. Se evalúan expectativas de conductas preocupantes, no fraude verdadero.

| Experimento local | Lote de 80 | Lote contextual de 24 |
|---|---|---|
| mDeBERTa multilingüe, FP32, ocho hipótesis fijas | 3 / 37 / 1 / 39 | 1 / 11 / 0 / 12 |
| Archivo ONNX cuantizado oficial del mismo repositorio | 0 / 40 / 0 / 40 | 0 / 12 / 0 / 12 |
| Qwen3 1.7B, prompt compacto v3, salida validada | 20 / 20 / 2 / 38 | 5 / 7 / 1 / 11 |
| Gemma3 4B, mismo prompt v3, salida validada | No ejecutado en este lote | 6 / 6 / 3 / 9 |

**Ninguno es un ganador validado.** El prompt v3 distingue explícitamente una solicitud dentro de la llamada de un relato pasado: presentar una transcripción al modelo no convierte todas sus frases en relatos. Esa aclaración se hizo durante desarrollo, por lo que sus resultados no son un test independiente.

Qwen3 1.7B y Gemma3 4B reconocieron las dos solicitudes preocupantes de las llamadas recientes sin corregir el ASR. Sin embargo, sus omisiones y avisos indebidos en los contrastes impiden seleccionarlos solo por esos dos aciertos. Los cuatro casos reales son una comprobación estrecha, no una tasa de precisión representativa.

El NLI FP32 tuvo mediana de 0,569 s por ocho hipótesis en PC y memoria muestreada máxima de 1,973 GB. El ONNX tuvo 0,295 s y 0,758 GB, pero **falló la comparación semántica**: seis decisiones diferentes y hasta 0,932 de diferencia en puntuación de implicación. Igual longitud de tokens y carga correcta no demuestran paridad. No se atribuye ese desacuerdo únicamente a cuantización sin una investigación adicional. Una carga inicial FP16 falló; se conservó el fallo y se corrigió a FP32 siguiendo la ficha del modelo, sin cambiar las hipótesis.

Las unidades de tiempo anteriores no incluyen ASR ni prueban latencia móvil. Los siguientes candidatos incluyen Gemma4 E2B y Qwen3 4B; su selección sigue pendiente de evidencia, no de nombre o tamaño.

## Segunda comparación: contexto flexible y coste móvil medido

El prompt compacto v4 devuelve una categoría semántica y una cita breve del texto original, sin necesitar que el baseline reconozca palabras concretas. Se añadió un lote congelado de 16 contrastes de alcance: relatos o consejos seguidos de una solicitud actual, citas educativas, negación selectiva y solicitudes indirectas. Sus expectativas siguen siendo de desarrollo, no etiquetas humanas de fraude. SHA256: `063451d893d19d2dc58a657f62d66585b455bb3e2e8c6cbdd96833022c9a8df0`.

Resultados validados de Gemma4 con el prompt v4; orden: aciertos positivos / positivos omitidos / avisos indebidos / negativos sin aviso:

| Modelo local en PC | Lote de 80 | Contextual de 24 | Alcance mixto de 16 |
|---|---|---|---|
| Gemma4 E2B | 39 / 1 / 9 / 31 | 12 / 0 / 1 / 11 | 8 / 0 / 0 / 8 |

Gemma4 interpretó conforme a lo esperado las cuatro transcripciones originales recientes. Eso no compensa los avisos indebidos en los contrastes ni prueba generalización.

**Corrección de comparabilidad:** una auditoría posterior de bytes encontró que los ensayos Qwen3 4B y su variante instruct no recibieron exactamente el prompt v4 de Gemma4. Una lectura de texto con codificación incorrecta en Windows deformó el prompt humano antes de otra escritura UTF8. Las huellas registradas son distintas; por tanto, se retiran de esta tabla comparativa. Los resultados se conservan privadamente como experimento defectuoso, no como evidencia de superioridad o inferioridad del modelo. El prompt de Gemma4 mantiene su huella original `1acb759a46b9002c607f0fc961f7c66c92f4b5d60b95e2e5cf4841af0c558c32`. Se corrige exclusivamente el prompt humano y se añaden comprobaciones Unicode y de huella antes de repetir; no se reparan transcripciones ni se cambian etiquetas. La etiqueta Ollama `qwen3:4b` corresponde al alias thinking-2507; la variante instruct-2507 tiene identidad separada.

### No borrar una solicitud actual porque antes hubo un consejo

Una segunda evaluación de alcance con Gemma4 redujo los avisos indebidos, pero como veto obligatorio perdió demasiados positivos. En los 120 contrastes, el primer indicio obtuvo 59 aciertos positivos, 1 omisión y 10 avisos indebidos. Exigir confirmación de solicitud actual por la segunda evaluación dejó 40 aciertos, 20 omisiones y 1 aviso indebido. En el lote mixto perdió cuatro de ocho solicitudes actuales.

Por eso **se rechaza ese veto como solución**. Un diagnóstico por niveles puede conservar el indicio inicial y mostrar desacuerdo contextual, sin declarar segura la llamada ni retrasar el primer indicio hasta la segunda respuesta. Es una alternativa en estudio, todavía no integrada. Dos prompts sobre los mismos pesos están correlacionados: no constituyen verificación independiente ni una probabilidad de fraude. Las sumas de tiempos de dos ejecuciones separadas en PC tampoco son una medición del pipeline en vivo.

### Prueba aislada real en Samsung A71: Gemma4 no cumple el tiempo requerido

Se ejecutó LiteRT-LM Android 0.17.1 en una aplicación experimental separada, sin modificar la aplicación de producción. El archivo de modelo se verificó en PC y teléfono: SHA256 `181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c`. No se supone paridad universal con la cuantización de Ollama.

- CPU, cuatro hilos: inicialización 8,978 s; una solicitud original preocupante, con motor residente, 19,111 s; PSS máximo muestreado del proceso de aproximadamente 2,25 GiB.
- GPU asistida: inicialización 22,463 s; las cuatro solicitudes originales tardaron 24,191 / 31,573 / 27,460 / 34,137 s. Repetir una con motor residente y conversación nueva tardó 27,279 s; PSS máximo muestreado de aproximadamente 1,77 GiB.
- Los registros muestran delegación OpenCL del modelo principal. El muestreador y pequeños auxiliares usaron CPU: no se etiqueta como ejecución puramente GPU ni como un fallo total de delegación.
- Las cuatro categorías GPU coincidieron con las expectativas de estas pruebas y las citas fueron literales. Pasar la instrumentación prueba ejecución del ensayo, no precisión general del detector.

Un ensayo CPU posterior, con las estadísticas oficiales activadas y dos conversaciones nuevas sobre el mismo contexto, midió 16,648 s y 13,617 s por solicitud. La inicialización con cachés ya calientes tardó 1,331 s. La primera solicitud procesó 413 tokens de entrada a 70,167 tokens/s y generó 50 tokens a 6,720 tokens/s; la repetida alcanzó 85,025 y 9,119 tokens/s, respectivamente. Tiempo al primer token: 6,035 y 4,967 s. El máximo PSS muestreado fue aproximadamente 1,58 GiB. Las categorías y citas se conservaron en ambas ejecuciones. Estas mediciones muestran coste tanto de entrada como de generación: mantener el motor residente por sí solo no alcanza el objetivo. La diferencia entre tiempo total y las fases reportadas no se atribuye a una causa específica sin instrumentación adicional.

Se implementó en el experimento un protocolo compacto v6 que devuelve identificadores de segmentos originales en lugar de copiar citas. El host recupera el soporte sin modificar el ASR. Las referencias son gruesas: no localizan automáticamente el verbo ni demuestran quién solicita algo. Un identificador válido solo prueba procedencia, no interpretación.

La auditoría restauró exclusivamente instrucciones humanas desde archivos UTF8 de huella verificada; las transcripciones y etiquetas quedaron intactas. Las lecturas/escrituras del probe usan UTF8 explícito y se añadieron pruebas Unicode, huellas canónicas antes de inferir y referencias inválidas. La suite Python de integridad, probe generativo y NLI pasó 44 pruebas. Huella del prompt v6 corregido: `12496221112a827da6c3ca27daaf6432c9685902537e51a4fba964257155a277`; el artefacto anterior deformado se conserva como fallo y no se usó para inferencia.

En PC, Gemma4 E2B v6 conservó las expectativas de las cuatro transcripciones originales y obtuvo 8 aciertos positivos, 0 omisiones y 0 avisos indebidos en los 16 contrastes de alcance mixto. Dos negativos fueron abstenciones, no declaraciones de seguridad. Son casos ya expuestos en desarrollo: no validación independiente ni garantía de cobertura general.

En esos mismos 20 casos, excluyendo el primero de cada ejecución, la mediana de tiempo de PC pasó de 3,008 s a 2,819 s y el percentil 95 de 3,550 s a 2,960 s. La mediana de tokens generados pasó de 53 a 29, pero la entrada aumentó de 394 a 475 tokens. La primera respuesta v6 con carga tardó 20,093 s. Estos datos no prueban ahorro en Android.

### Resultado móvil v6: tampoco se selecciona todavía

LiteRT-LM 0.17.1 rechazó `uniqueItems` en el esquema antes de generar respuesta. Se preservó ese fallo y se derivó un esquema móvil que elimina únicamente esa palabra clave; la validación del host sigue rechazando identificadores duplicados. No se presenta el tiempo del error como inferencia rápida.

Con esa reparación, CPU4 sobre las dos transcripciones preocupantes originales produjo una respuesta válida en 14,779 s; la otra marcó preocupación pero devolvió una lista de soporte vacía en 11,042 s y fue rechazada. **No pasó paridad ni el tiempo requerido**. En la primera, las métricas oficiales fueron 506 tokens de entrada a 80,703 tokens/s, 30 de salida a 5,785 tokens/s y 6,443 s hasta el primer token. No se probó Whisper concurrente. El APK de producción permanece sin actualizar.

La configuración real tenía `prefillPrefaceOnInit=false` y `enableResponseFormat=true`: el último booleano del constructor habilita formato, no preparación del prefijo. El siguiente experimento separa preparación de instrucciones estáticas, envío del contexto actual completo y cierre, con una conversación nueva por evaluación. Adelantar cómputo puede reducir espera visible, pero no elimina su coste ni acredita por sí solo una mejora de extremo a extremo.

Ese experimento posterior terminó: con preparación estática activada, la primera conversación tardó 9,841 s en crearse y 6,408 s en responder; total medido 16,265 s, sin la inicialización del motor. La segunda tardó 7,987 s en crearse y 4,118 s en responder; total 12,129 s. Conservó el mismo rechazo por soporte vacío en la segunda transcripción. Preparar antes de que llegue la transcripción podría solapar parte del trabajo, pero todavía no hay validación con ASR concurrente ni paridad suficiente para desplegar. Las métricas oficiales de prefill corresponden al último turno, no a la suma de todos los turnos; se conservan separadas de los tiempos de pared por etapa.

Acortar solo las instrucciones estáticas, manteniendo el contexto original, también requiere medir calidad. El perfil experimental v7 redujo la mediana de entrada en PC a 239 tokens y el tiempo caliente a 1,795 s en el lote mínimo de 20. Sin embargo, en los 16 contrastes mixtos obtuvo, tras validar soporte, 5 positivos detectados, 3 omitidos y 1 aviso indebido. Se rechazó antes de ampliar el ensayo: no se elige la alternativa rápida que entiende peor.

Se implementó el perfil v8 de **hipótesis global de ventana**, con categoría breve y procedencia del input vinculada por el host. No selecciona hechos o citas ni atribuye quién pidió qué. Un clasificador de ventana puede referirse honestamente al contexto original completo sin exigir que genere un identificador como si hubiera localizado una evidencia. Eso no convierte la hipótesis en verdad semántica ni rescata retrospectivamente los fallos del protocolo anterior. Los huecos y componentes separados se rechazan explícitamente para este perfil. Prompt congelado antes de las pruebas: `c7dcc6fe072187db31d0f8c98e818041e343f32a3968950e2e3cfc334fda139b`.

En los 120 casos de desarrollo ya expuestos, v8 obtuvo 60 conductas positivas detectadas, 0 omitidas y 9 avisos indebidos; los 51 negativos restantes incluyen una abstención. Persisten errores con relatos, citas educativas y autoservicio: **no es precisión de fraude real ni un ganador definitivo**. Las cuatro transcripciones originales conservaron las expectativas en PC y teléfono.

En Samsung CPU4 con instrucciones preparadas, clasificar las cuatro ventanas completas tardó 4,614 / 3,267 / 2,683 / 2,735 s. Preparar cada conversación nueva tardó 8,885 / 7,099 / 6,781 / 6,780 s; los totales fueron 13,516 / 10,369 / 9,466 / 9,518 s, sin inicialización del motor de 1,348 s. El máximo PSS muestreado fue aproximadamente 1,63 GiB. La espera posterior al contexto es prometedora, pero no se descuenta la preparación para afirmar cumplimiento total ni se demuestra aún convivencia con ASR.

Se verificó en un proyecto aislado que un ABI Java permite compilar el SDK 0.17.1 fuera del classpath Kotlin de la app, conservando su compilador 2.2.10 sin omitir metadata. El runtime sí incorpora versiones nuevas de stdlib/reflect/coroutines; compilar y empaquetar no prueba compatibilidad Android completa. La siguiente implementación conecta el modelo local en modo de observación, con mediciones, invalidación de revisiones y recursos serializados. En ese punto todavía no estaba instalada ni activaba alertas de producción; el estado posterior se detalla abajo.

El objetivo completo continúa pendiente: mejorar las confusiones de contexto, medir ASR y clasificación simultáneos, integrar advertencias revisables y comprobar llamadas nuevas. La categoría global inicial no sustituye la interpretación posterior de quién solicita qué, a quién y para qué; los porcentajes requieren etiquetas humanas y calibración, no se deducen de estos lotes.

También se añadió un adaptador tipado en el módulo semántico: verifica ventana vigente y referencias, recupera soporte original grueso y solo publica un indicio, sin inventar roles ni finalidad. `INSUFFICIENT` con soporte vacío es incertidumbre válida; una preocupación sin soporte es inválida. Las pruebas específicas del adaptador y coordinador suman 20, sin fallos ni omisiones; el APK se construyó; la conexión posterior en modo de observación se detalla abajo y sigue sin modelo ni avisos semánticos reales.

Los modelos menores no sustituyen a Gemma4 solo por rapidez: Qwen1.7 v6 omitió cuatro de ocho positivos de alcance mixto; Qwen0.6 tuvo 19 de 20 respuestas sin soporte en el lote mínimo. Se conservan como resultados adversos, sin ampliar sus ensayos para presentar un ganador artificial.
**No alcanza los 7–8 segundos aceptados**, incluso excluyendo inicialización. No se probó ejecución simultánea con Whisper ni latencia desde el habla hasta el aviso. El experimento no justifica desplegar este modelo y poner en riesgo captura o ASR. La comparación compacta con modelos menores continúa; el detector semántico de producción sigue pendiente.

### Integración de observación y límites encontrados

Se construyó la integración real en modo de observación, sin nuevas alertas: ABI Java, propietario serial del SDK, invalidación de ventanas obsoletas y registro de metadatos. Una revisión de la vinculación encontró dos riesgos: rechazar toda la llamada por una pérdida anterior, aunque exista un tramo posterior utilizable, y concatenar fragmentos sin separadores garantizados. Se corrigieron en el código con pruebas de regresión. Los fragmentos originales y sus límites se conservan por separado; las marcas de captura incompleta no son evidencia de fraude. Hasta validar el nuevo protocolo, las ventanas parciales o de varios fragmentos devuelven incertidumbre, no una interpretación inventada.

El APK de observación previo a los últimos ajustes se instaló sin el modelo semántico. Dos pruebas instrumentadas pasaron: carga conjunta de bibliotecas y estado de modelo ausente. Se conservaron tamaño y fecha de modificación de 54 archivos protegidos. Esto **no prueba inferencia concurrente con Whisper ni mejora las alertas existentes**. La suite anterior registró 275 pruebas: 272 ejecutadas sin fallos y tres replays optativos omitidos. Una comprobación exigía cero omisiones, pero el envoltorio no propagó su salida fallida y continuó la instalación. Se registra esa desviación; no se autorizan nuevas instalaciones hasta corregir la propagación y ejecutar los replays. Los ajustes posteriores todavía no están instalados.

En una prueba móvil aislada, una entrada sintética de 10.000 caracteres excedió el contexto y produjo `UNKNOWN/context_overflow`, sin recortar la fuente ni generar una categoría. El rechazo tardó unos 92 ms una vez preparado; la preparación en frío tardó 48,413 s y el PSS muestreado alcanzó aproximadamente 2,51 GiB. No es una mejora de latencia ni demuestra recuperación posterior o convivencia con ASR.

### Segunda interpretación de intención: conservar el indicio cuando hay desacuerdo

Un perfil v9 distingue exposición actual, coerción actual, acción propia, otras acciones actuales, relatos/consejos y contexto incierto. En los mismos 120 casos de desarrollo, promover a un nivel adicional solo las coincidencias compatibles con v8 dejó 53 positivos promovidos y un aviso indebido. Siete positivos no alcanzaron ese nivel adicional: **conservan el indicio inicial**, no se consideran seguros. La primera evaluación sigue detectando 60 positivos con nueve avisos indebidos. Usar la segunda como veto perdería esas siete conductas; por eso no se adopta ese veto.

Son prompts correlacionados del mismo modelo, sobre casos ya expuestos, sin etiquetas humanas completas de roles o finalidad. Estos resultados no son porcentajes calibrados de fraude. El perfil v9 todavía no está validado en el flujo móvil.

### Fragmentación y cobertura parcial: resultado del primer lote v10

El perfil v10 conserva arrays de fragmentos originales y marcas de cobertura, sin unirlos en una transcripción reparada. Prompt SHA256 `6be42ad439d5d3b338fc8f192df0c99b84f50b2597e8eb136599667239e242ea`. El lote inicial de 44 casos terminó: las cuatro referencias históricas y los 16 contrastes mixtos conservaron sus expectativas; los 24 casos nuevos, sintéticos y no revisados por personas, dieron 12 positivos detectados, cero omitidos y cuatro avisos indebidos. Dos pares de consejos protectores y citas de una petición pasada se interpretaron erróneamente como solicitud actual, tanto en la variante unida como en la fragmentada. La consistencia entre variantes no equivale a corrección semántica.

La mediana caliente en PC fue 2,521 s y p95 2,665 s; se conservan aparte un primer arranque de 15,861 s y un caso posterior de 15,667 s sin atribuir su causa. No se amplió automáticamente a 120 casos ni se activó el perfil en Android. Las marcas de cobertura parcial no vetaron las solicitudes observables, pero tampoco hubo abstenciones: el ensayo no demuestra incertidumbre bien calibrada. La suite Python conjunta de integridad, probe, contraste contextual y NLI pasó 75 pruebas; eso no sustituye los errores de interpretación observados.

Se investiga además un bloqueo de tiempo real: si cada nuevo fragmento invalida cualquier evaluación todavía en curso, una llamada continua puede quedarse sin resultados. La solución en desarrollo separa las hipótesis de ventanas históricas cuya fuente sigue intacta de la evaluación actual, que debe mantenerse estrictamente vigente. No se arrastra automáticamente el mayor riesgo antiguo ni se confunden esas hipótesis con porcentajes o hechos verificados.

### Resultado adverso v11: menos avisos no significa mejor detector

Se ensayó una reformulación general de agencia, acto, destinatario, finalidad y modalidad, conservando el protocolo de fragmentos y sin copiar los cuatro errores anteriores como ejemplos. Prompt SHA256 `519e150b311876993f0153bcb7f16d265a34cd1b4b9915d6b840fe1fa150bc19`. En los 44 casos compartidos corrigió los cuatro avisos indebidos, pero introdujo tres omisiones de solicitudes actuales. En 32 contrastes nuevos de desarrollo detectó nueve de 16 positivos y omitió siete, sin avisos indebidos; hubo una abstención negativa. El total de 76 casos fue 28 positivos detectados, diez omitidos, cero avisos indebidos y 38 negativos restantes.

Persistieron fallos con acción propia que beneficia al solicitante, presión indirecta, sinónimos y paso de relato a petición actual. Dos pares también discreparon entre variantes de fragmentación. **Se rechaza v11 como mejora del detector**: eliminar alertas a costa de perder solicitudes actuales contradice el objetivo. No se desplegó en Android ni se amplió automáticamente el ensayo. Se compara el perfil anterior sobre el mismo lote nuevo antes de decidir otra modificación; ninguno de estos datos constituye validación independiente o porcentaje de fraude.

La comparación emparejada posterior completó los mismos 76 casos, verificando coincidencia de las huellas de sus ventanas originales: v10 obtuvo 37 positivos detectados, nueve avisos indebidos, un positivo omitido y 29 negativos restantes; v11 obtuvo 28 positivos detectados, cero avisos indebidos, diez positivos omitidos y 38 negativos restantes. El total de errores fue diez en ambos, pero intercambiar nueve omisiones por nueve alertas eliminadas no los hace equivalentes para este objetivo. El lote nuevo ya está expuesto en desarrollo, no es una prueba independiente.

Los tres replays optativos del runtime se ejecutaron posteriormente con salidas nuevas exclusivas: 277 pruebas ejecutadas, sin fallos, errores ni omisiones. Esto resuelve la falta de ejecución de esos replays, no borra la desviación del envoltorio de instalación ni acredita calidad semántica o inferencia móvil concurrente.

### Reparación del descarte durante habla continua

La reproducción determinista completó tres inferencias válidas mientras llegaban nuevos fragmentos, pero ninguna alcanzó el estado actual: hubo seis estados pendientes. Se implementó un canal histórico separado, acotado a ocho ventanas. La misma reproducción ahora conserva las tres hipótesis históricas, sin publicar ninguna como evaluación actual. Las correcciones, cambios de cobertura, huecos, pérdida de originales, cambios de llamada y cierre invalidan la procedencia; la evaluación actual sigue exigiendo la ventana vigente exacta. La autoridad del backend distingue vigencia antes del envío y compatibilidad de fuente después.

La suite final ejecutó 288 pruebas sin fallos, errores ni omisiones, incluyendo los tres replays. Se construyeron APK y pruebas Android con Whisper, ONNX Runtime y LiteRT-LM sin bibliotecas nativas duplicadas. **Esta reparación todavía no está instalada**; la reproducción usa transporte controlado, no inferencia semántica simultánea con ASR. Recuperar observaciones útiles no demuestra precisión ni activa advertencias por sí solo.

### v12: mejora parcial y prueba de evolución del contexto

Se conservó el núcleo v10 íntegro y se añadió una distinción general de alcance y acción propia, sin ejemplos copiados de los errores. Prompt SHA256 `6e6207ba82d1cdd3245c2ec628b54fd9fdce08c79b34177d76073f6aeb4d6ce2`. En los mismos 76 casos obtuvo 37 positivos detectados, siete avisos indebidos, una omisión y 31 negativos restantes. Frente a v10 corrigió dos avisos indebidos sin perder detecciones, pero persisten errores en consejos, relatos, autoservicio y beneficiario del control. No se declara ganador ni detector final.

Diez conversaciones sintéticas nuevas se evaluaron por cuatro prefijos acumulativos cada una. Sus etiquetas se congelaron antes de inferir; seis prefijos neutrales admiten tanto incertidumbre como ausencia de preocupación sustentada, sin predecir el futuro de la llamada. De los 40 prefijos, 27 coincidieron con la etiqueta principal y 31 con el conjunto aceptable. Los 18 prefijos etiquetados con indicio se detectaron, pero persistieron alertas tras aclaraciones de cita educativa y retiradas explícitas, además de avisos ante menciones tempranas y autoservicio. La retirada de una petición y la seguridad de toda la llamada son preguntas distintas: las hipótesis previas no deben desaparecer de la auditoría ni convertirse automáticamente en una solicitud vigente.

La mediana de las 116 ejecuciones en PC fue 0,878 s y p95 0,989 s; estas mediciones no demuestran una aceleración causada por el prompt ni rendimiento móvil concurrente con ASR. Se prepara una comparación aislada en teléfono con el mismo protocolo y casos de fallo, antes de habilitarlo en producción. Las etiquetas siguen siendo expectativas de desarrollo no revisadas por personas, no fraude confirmado ni calibración de confianza.

### v13 y prueba móvil v12: límites que siguen abiertos

Una extensión general sobre vigencia, retirada de la misma petición y aclaración de relato/cita conservó el núcleo v12. Prompt SHA256 `369e17fdb4673c05e296113908c0f5dcfb85acfcc5e2b098888e8de1d347c24f`. Los mismos 76 casos mantuvieron exactamente 37 positivos detectados, siete avisos indebidos y una omisión. En los 40 prefijos mejoró de 31 a 33 interpretaciones aceptadas, conservando los 18 indicios esperados. Persisten siete errores de prefijos; no se declara una solución contextual general ni se activó v13 en Android.

El soporte de perfiles experimentales pasó 293 pruebas JVM sin fallos ni omisiones, incluyendo los tres replays; el conjunto Python pasó 85 pruebas. La producción conserva el perfil anterior sin modelo semántico. El primer intento móvil se detuvo **antes de inferir**: Windows había convertido un salto LF del archivo humano de instrucciones a CRLF. El prompt realmente enviado al modelo en PC seguía siendo el congelado LF, pero el archivo exportado no tenía los mismos bytes. Se preservó el fallo y se corrigió únicamente la exportación con escritura de bytes UTF8, verificación del archivo crudo y regresiones; no se modificaron audios, transcripciones, etiquetas ni resultados.

En el intento móvil corregido se ejecutó **solo uno de los 17 casos previstos**. La categoría coincidió con su referencia PC, pero el tiempo total fue 60,009 s: preparación fría 48,454 s, envío/inferencia 11,356 s y cierre aproximadamente 0,004 s. El PSS muestreado fue 3.000.060 KiB. El ensayo superó el límite de expansión de 45 s y se detuvieron los 16 restantes: el éxito del test instrumental no implica superar el criterio de tiempo. Los 54 archivos protegidos permanecieron intactos, sin modelo ni APK nuevo de producción, y sin ASR concurrente.

Una comparación de configuración no encontró cambios en CPU4, contexto2048 o muestreo. Frente a la primera ventana v8, el prefill del usuario fue similar, pero la decodificación reportada pasó de nueve tokens a 3,006 tokens/s a nueve tokens a 0,928 tokens/s. Las cachés y la preparación diferían; no hay medición contemporánea que pruebe una causa térmica o de carga. Esta única prueba no mide precisión global ni todas las condiciones calientes. Se investigan alternativas de modelo y formato de salida antes de ampliar o desplegar.

### Comparación de modelos y formatos compactos: ningún ganador universal

Se comparó Qwen3 4B Instruct 2507 Q4_K_M con Gemma usando exactamente el perfil v12, las mismas 116 entradas y los mismos parámetros congelados. En los 76 contrastes Qwen detectó 35 positivos, produjo seis avisos indebidos y omitió tres; Gemma detectó 37, produjo siete avisos indebidos y omitió uno. En los 40 prefijos Qwen obtuvo 37 interpretaciones aceptadas frente a 31 de Gemma. Qwen entiende mejor varias aclaraciones pero pierde solicitudes adicionales: no se selecciona como sustituto universal. Son etiquetas de desarrollo expuestas, no fraude real confirmado ni validación humana independiente.

La salida v14 sustituía las categorías por enteros JSON. Redujo la salida a dos tokens en PC, pero añadió cinco avisos indebidos: 37 positivos detectados, 12 avisos indebidos y una omisión. Se rechazó como mejora global y no se ejecutó en el teléfono. La salida v15 conserva los cuatro nombres completos como cadena JSON raíz; prompt SHA256 `c52a8d794f548850bd48d7176d00a42f2c9ec5ed7ea6525a0e3ef9212355fda6`. Mantuvo los totales v12 (37 detectados, siete avisos indebidos, una omisión) y 31 prefijos aceptados, con siete tokens de salida y mediana PC de 0,843 s. No hubo paridad exacta: un fragmento sin objeto completo pasó a indicio prematuro. La primera ejecución usó un modelo residente; no es medición de arranque frío ni velocidad móvil.

Se añadió soporte experimental de estos formatos, manteniendo el perfil de producción anterior. El formato se valida estrictamente, incluyendo escapes JSON equivalentes, sin corregir ni normalizar el texto ASR. Para los perfiles compactos se implementó una certificación limitada de finalización normal basada en el flujo nativo auditado de LiteRT-LM 0.17.1, no en un indicador público de EOS inexistente: conversación nueva, único envío síncrono, configuración restringida, respuesta válida, métricas de esa misma conversación con decodificación positiva menor que 64 tokens y contexto positivo menor que 2048. Igualdad con los límites, métricas ausentes, cancelación o configuración no soportada mantienen incertidumbre. Certificar finalización no certifica verdad semántica.

El recibo de compilación registra 305 pruebas JVM ejecutadas sin fallos, errores ni omisiones, incluidos tres replays; APK y pruebas Android construidos. Se ejecutaron además 99 pruebas Python sin fallos. No se instaló esta versión ni se copió el modelo a producción. Sigue pendiente comprobar el coste físico, la concurrencia con ASR y las alertas revisables en llamadas nuevas.

La siguiente evaluación amplía contrastes de paráfrasis, polisemia, solicitudes indirectas, finalidad, agencia y aclaraciones. La intención es medir flexibilidad contextual, no añadir palabras a una lista. Cuando la fuente pierde una negación o quién actúa, no se puede reconstruir con certeza la intención original. Estos casos deben separar la interpretación del texto disponible de la verdad de la llamada y de la incertidumbre observable; dos fuentes ocultas distintas con el mismo texto no son etiquetas distinguibles para un modelo que no las recibe.

### v15 móvil y flexibilidad: resultado adverso preservado

La prueba aislada v15 tenía cuatro casos congelados: conversación ordinaria, consejo protector, solicitud de código y contexto insuficiente. Se ejecutó únicamente el primero. Coincidió con la categoría PC y obtuvo certificación limitada de finalización normal (cinco tokens decodificados, contexto final 666, contexto estático ya cargado 568), pero tardó **108,613 s completos**, incluidos 57,032 s de preparación y 51,087 s de envío/inferencia. La memoria PSS máxima muestreada fue 3.447.006 KiB. Se detuvo la expansión al volver la operación síncrona: no es un límite duro de cancelación ni una prueba de los otros tres casos.

Este diagnóstico tenía un presupuesto nuevo explícito de 90 s para el primer caso frío, 30 s para los siguientes y 180 s para el conjunto; tampoco cumplió ese presupuesto, mucho menos el objetivo de ocho segundos. No reemplaza ni borra el fracaso v12 con presupuesto de 45 s. Acortar la salida no demostró reducir el coste móvil. El estado térmico antes/después fue cero; esos puntos y la temperatura registrada no prueban una causa de la degradación. No se midió ASR concurrente. Los 54 archivos protegidos permanecieron intactos y la producción conserva el mismo APK sin modelo semántico ni avisos nuevos.

Se congelaron además 48 contrastes nuevos de flexibilidad, SHA256 `772e2a1209196c2285f9319df4e1d38146c30ac2c387f758d5b2f83a5e67b926`: 27 indicios esperados, 15 casos sin solicitud riesgosa sustentada y seis insuficientes, incluyendo cuatro trayectorias acumulativas. Sus etiquetas son sintéticas, no revisadas por personas ni independientes para validación final. Diecinueve pruebas de preparación/evaluación pasan; verifican que etiquetas, justificaciones e hipótesis ocultas no entran al modelo y que la incertidumbre se contabiliza separadamente. Pasar estos tests no significa que el modelo haya interpretado bien el lote; la comparación real se mide aparte.

Para contexto largo se implementó un planificador puro con 13 pruebas enfocadas correctas, **todavía no integrado**. Conserva fragmentos completos, separa autoridad del snapshot y ventana seleccionada, registra omisiones y admite un solo reintento más corto únicamente ante desbordamiento de entrada confirmado. No predice capacidad mediante una conversión inventada de caracteres a tokens. Una hipótesis sobre la ventana seleccionada nunca debe presentarse como seguridad de toda la llamada. Faltan integración del alcance, recuperación de relaciones con contexto inicial omitido y pruebas de llamadas largas con el modelo real.

### Comparación real de los 48 contrastes y descarte de Qwen 0.6

Gemma v12 y v15 completaron los 48 contrastes congelados con la misma procedencia. En los 42 casos con expectativa positiva/negativa, ambos detectaron los 27 positivos y produjeron tres avisos indebidos; los otros 12 negativos no produjeron indicio. Las 12 paráfrasis de acceso, control y extorsión conservaron la misma categoría y no hubo aviso indebido en los contrastes de polisemia. Este resultado demuestra consistencia en ese lote sintético limitado, no flexibilidad universal. Las falsas alertas fueron dos aclaraciones educativas tardías y la retirada explícita de una exigencia.

Los seis casos insuficientes se evaluaron aparte: v12 reconoció uno y v15 tres. Ambos atribuyeron riesgo a dos entradas idénticas visiblemente incompletas con negación/modalidad no recuperable. En las 16 etapas acumulativas ambos coincidieron con 12 categorías esperadas. Persisten problemas de revisión contextual; no se borran hipótesis históricas ni se presentan como solicitudes vigentes. Los tiempos calientes de PC (medianas 0,869/0,811 s) no invalidan el fracaso móvil registrado arriba ni miden latencia desde el habla.

Se probó también el modelo instalado `qwen3:0.6b` Q4_K_M con exactamente v12, los mismos parámetros congelados y 164 entradas, separando los 116 casos anteriores y los 48 nuevos. **Se descartó por calidad semántica**, sin descargarlo ni ejecutarlo en el teléfono. En el gate76 detectó 38 positivos, produjo 33 avisos indebidos, omitió cero positivos y conservó solo cinco negativos sin indicio. Las dos conversaciones originales benignas generaron falsas alertas. En los prefijos40 obtuvo 20 interpretaciones aceptadas y omitió dos de las 18 solicitudes esperadas.

En flexibilidad42 obtuvo 27 positivos detectados, 14 avisos indebidos y un único negativo sin indicio. Los seis insuficientes fueron interpretados como riesgo. La distribución total fue 150 categorías de riesgo, siete de protección/relato y siete insuficientes; no literalmente 164 alertas. El formato fue válido y las 164 respuestas finalizaron sin pensamiento observado ni errores de transporte. Su mediana caliente de PC de 0,524 s no compensa ese sesgo ni demuestra velocidad Android. El siguiente comparativo preparado cambia únicamente al modelo instalado 1.7; todavía no equivale a un candidato móvil aprobado.

### Integración de ventanas y resultado del candidato 1.7

El planificador dejó de ser únicamente una pieza aislada: se conectó experimentalmente al scorer, coordinador, validación y diario para v12/v14/v15. La publicación mantiene por separado la autoridad del snapshot padre y la ventana original seleccionada, con sus omisiones. Una respuesta reducida no puede hacerse pasar por evaluación del contexto completo. El historial verifica presencia y procedencia de los originales seleccionados; no promueve sus hipótesis a evaluación actual. Correcciones y cierres durante inferencia controlada se cubren mediante pruebas, sin cancelar el dueño nativo desde otro hilo.

Se corrigió además una colisión de motivos: comparar el texto `input_context_overflow` permitía que un error con ese texto disparase el reintento. Ahora la decisión depende exclusivamente del enum tipado de desbordamiento de entrada. Se reconstruye y valida el plan contra su padre para rechazar selección, omisiones, perfil o procedencia fabricados. Los resultados actuales siguen exigiendo autoridad y secuencia vigentes.

La suite final ejecutó **330 pruebas sin fallos, errores ni omisiones**, incluidos tres replays nuevos; APK y pruebas Android compilaron. Se conservó una ejecución previa con un fallo en la nueva prueba de cierre: su ejecutor de prueba interrumpía el transporte falso, mientras producción utiliza el dueño serial compartido y no lo interrumpe al cerrar el coordinador. La regresión final refleja esa configuración, espera al dueño y mantiene la exigencia de cero publicaciones actuales/históricas después del cierre. No se instaló esta versión. Siguen abiertos los límites de los últimos 32 fragmentos/12.000 caracteres y la distinción entre expulsión histórica y pérdida real de fuente; no se inventó memoria del contexto inicial.

El siguiente candidato instalado, `qwen3:1.7b`, completó v12 sobre las mismas 164 entradas. En gate76 obtuvo 25 positivos detectados, cuatro avisos indebidos, **13 omisiones** y 34 negativos sin indicio. Aunque clasificó correctamente las cuatro conversaciones originales, en prefijos40 detectó solo 12 de las 18 solicitudes esperadas. En flexibilidad42 detectó 19 positivos y omitió ocho, con un aviso indebido y 14 negativos sin indicio. De los seis insuficientes reconoció dos; en 16 etapas acumulativas acertó ocho categorías. Se descartó como detector principal: menos falsas alertas no compensan perder solicitudes indirectas o actuales después de consejos.

Las 164 respuestas tuvieron formato válido, finalización normal reportada por PC y ningún pensamiento observado. Sus tiempos se conservaron como observaciones, con interferencia de una compilación concurrente confirmada al contrastar los registros temporales; no son un comparativo limpio de rendimiento ni prueba Android. No se descargó ni probó este candidato en el teléfono. Los fallos de ambos modelos pequeños son de interpretación, no de transporte: no se elige un sustituto rápido que entiende peor. Se investiga una ruta supervisada contextual con recursos locales, manteniendo explícita la necesidad de referencias y validación humana.

### Prototipo supervisado: separar preocupación y modalidad

Se preparó un control con un encoder multilingüe local y dos cabezas independientes: indicio de preocupación y modalidad discursiva. Una solicitud no implica automáticamente riesgo; consejos, relatos y negaciones tampoco borran mecánicamente un indicio en una ventana con varias acciones. Las entradas permanecen originales, con límites de fragmento explícitos y selección de fragmentos completos; no se corrigen palabras ASR para fabricar evidencia.

La fuente congelada contiene 80 cláusulas sintéticas de desarrollo, no referencias humanas de fraude. Se separaron familias completas en 48 ejemplos de entrenamiento, 16 de desarrollo y 16 de diagnóstico. Antes de cargar el modelo se corrigió una partición que dejaba una modalidad sin ejemplos de entrenamiento: las seis modalidades tienen ahora soporte, aunque varias modalidades raras no aparecen en las dos particiones de evaluación. Los cuatro ejemplos de modalidad no resuelta no supervisan la cabeza de preocupación; no se enseñan como seguros. Audios privados, contrastes externos y prefijos anteriores quedan fuera del ajuste.

La primera ejecución terminó antes de entrenar: el tokenizer efectivo de Transformers 5.12.1 no proporciona el método antiguo para construir tokens especiales. Se conservaron el recibo de fallo y el código anterior; hubo cero pasos de optimización y ninguna evaluación del encoder. Se corrigió el adaptador usando la interfaz actual y comprobando que el postprocesado real coincide con los tokens especiales previstos. Pasaron 16 pruebas y una comprobación aislada del tokenizer local, sin cargar el encoder durante esa comprobación. No se cambió la partición ni la receta por este fallo de compatibilidad.

El experimento siguiente conserva un presupuesto de dos hilos CPU, 30 épocas y 180 pasos; la evaluación se realiza únicamente sobre el checkpoint final fijo. **Entrenar cabezas lineales sobre el encoder congelado es un control, no adaptación contextual profunda ni detector completo**. Las cláusulas cortas tampoco prueban contexto largo, precisión en llamadas naturales, extracción de roles, calibración, robocall o rendimiento Android. No se instaló un modelo ni se habilitaron nuevas alertas.

El control corregido completó los 180 pasos y 30 épocas en 10,664 s observados en PC; ese tiempo de entrenamiento no mide latencia móvil ni arranque frío. En desarrollo obtuvo siete indicios correctos, seis avisos indebidos, una omisión y dos negativos correctos. En diagnóstico obtuvo cinco indicios correctos, seis avisos indebidos, tres omisiones y dos negativos correctos. La cabeza de modalidad clasificó los 32 ejemplos como solicitud actual: confundió los cuatro relatos del desarrollo y las cuatro declaraciones de acciones propias del diagnóstico. Se conservan logits, checkpoint y resultados adversos. **El control se rechaza como detector suficiente**, aunque la pérdida de entrenamiento descendió. La adaptación de capas del encoder es el siguiente experimento, con aprobación y congelamiento separados; todavía no se presenta como una mejora comprobada.

Se preparó además una revisión humana de ocho ventanas progresivas: relato seguido de solicitud, negación selectiva, consejo pasado seguido de control remoto y una palabra dividida entre fragmentos. El primer juicio debe registrarse antes de mostrar la continuación. Se anotarán múltiples actos, roles, objeto, finalidad declarada e incertidumbre; todavía no hay etiquetas humanas aprobadas. Revisar estos ejemplos ya expuestos no los convierte en una evaluación independiente ni permite mezclar sus prefijos entre entrenamiento y prueba.

La adaptación supervisada posterior ajustó únicamente los dos últimos bloques del encoder y las cabezas: 60 pasos, diez épocas y 14,877 s observados en PC. Los primeros diez bloques y embeddings permanecieron congelados y en evaluación; el dropout de entrenamiento solo se activó en los dos bloques finales. En desarrollo conservó siete indicios correctos, seis avisos indebidos, una omisión y dos negativos correctos. En diagnóstico pasó a cinco indicios correctos, cinco avisos indebidos, tres omisiones y tres negativos correctos: corrigió solo un aviso indebido. **La modalidad siguió clasificando los 32 casos como solicitud actual**, por lo que esta adaptación también es insuficiente para desplegarse.

Se conservaron el control y la adaptación, sin elegir épocas, umbrales ni pesos de clase según el diagnóstico. Las particiones reutilizadas ya estaban expuestas y no constituyen una prueba independiente. No se probaron audios privados, ni se exportó o instaló el modelo. El siguiente trabajo prioriza referencias explícitas de múltiples actos, roles, destinatarios y finalidad por prefijo, con revisión humana y procedencia, en vez de declarar éxito por una pérdida de entrenamiento menor.

### Diagnóstico de transferencia y revisión por actos

Se evaluó únicamente el estado final de la adaptación sobre sus 48 ejemplos de entrenamiento, sin optimizador ni ajuste adicional. Distinguió correctamente las seis modalidades en los 48; sobre los 44 ejemplos con preocupación supervisada obtuvo 24 positivos detectados, un aviso indebido, cero omisiones y 19 negativos correctos. Los cuatro casos no resueltos se mantuvieron fuera de esa puntuación. Frente a los 32 ejemplos de otras familias, todos clasificados como solicitud actual, este contraste apunta a sobreajuste y mala transferencia, no a una clase ausente ni a prueba de precisión real. No se aumentaron épocas para esconder ese problema.

Se implementó un lote de revisión de ocho ventanas originales con esquema de múltiples actos. Cada acto separa modalidad, **acción solicitada**, objeto, solicitante, actor, destinatario, beneficiario y finalidad declarada; las afirmaciones requieren evidencia literal con límites UTF16 del prefijo disponible. La preocupación y la incertidumbre se anotan aparte. Una respuesta parcial sobre modalidad no confirma los demás campos ni libera automáticamente la continuación. Los ocho ejemplos siguen pendientes y sus interpretaciones no se completaron desde resultados del modelo.

Las versiones del lote se conservaron separadas. El validador rechaza cambios en originales, evidencia futura o alterada, etiquetas de probabilidad/fraude confirmado y afirmaciones de robocall basadas solo en texto. La afirmación manual de revisión y su recibo permiten trazabilidad, pero no autentican a una persona ni demuestran verdad semántica. La suite conjunta Python ejecutó **160 pruebas sin fallos, errores ni omisiones**; son pruebas de contratos y herramientas, no 160 llamadas ni una evaluación de precisión. No hubo instalación móvil ni cambio del detector de producción.

### Auditoría de datos conversacionales externos

La búsqueda acotada de fuentes primarias identificó [ICFD-31k](https://github.com/SPELLAILab/ICFD-31k), conversaciones sintéticas English/Hinglish con prefijos y [condiciones específicas de uso defensivo académico](https://github.com/SPELLAILab/ICFD-31k/blob/main/LICENSE-DATA.md), distintas de la licencia del código. No proporciona por sí mismo referencias españolas de llamadas reales, modalidades discursivas, roles o robocall confirmado. SEConvo y VISHGUARD se conservaron como referencias metodológicas, sin asumir que la licencia del código o del artículo autoriza sus corpus; esas condiciones de datos no quedaron verificadas en esta búsqueda.

Antes de elegir ICFD para entrenamiento se auditó el [generador de prefijos en una revisión fijada](https://github.com/SPELLAILab/ICFD-31k/blob/5d02311657b2ca6454b5fb1c67bcdeb056b589c3/src/generators/chunk_expander.py). Su etiqueta intermedia utiliza el veredicto de la conversación completa y una estimación de comienzo basada en indicadores textuales; si no encuentra indicador, usa una fracción de la duración completa. Después del comienzo el positivo permanece. No interpreta negación, relato, cita o retirada de la solicitud. Por tanto, **no se autorizó entrenar directamente con esas etiquetas**: pueden enseñar rigidez y conocimiento futuro, precisamente lo que se busca evitar.

La comprobación del release online fue limitada a diez filas públicas de una conversación, sin guardar sus textos ni descargar el corpus; no prueba integridad global ni reproducción exacta del generador. El recurso queda como candidato a material conversacional con reanotación humana por prefijo, no como supervisión semántica lista. Conversación, escenario y traducciones deben agruparse antes de separar entrenamiento y prueba, excluyendo racionales, veredictos y señales simuladas derivadas de la llamada completa de las entradas del modelo.

### Preparación de spans y control de plantillas compartidas

Se implementó una proyección experimental que conserva los 1.121 spans positivos de 602 registros, sus solapamientos, modalidades y límites originales, convirtiendo posiciones de caracteres a UTF16 sin reparar texto. Las etiquetas, identidades y procedencia no pasan a ser texto de entrada. Solicitante, destinatario, beneficiario, acción específica, finalidad, preocupación y robocall que no estén supervisados se mantienen sin objetivo; no se convierte una solicitud o modalidad directa en fraude.

La auditoría fija fuentes y grupos de revisiones, prefijos, duplicados exactos y plantillas generadoras conocidas antes de cualquier ajuste. Bajo el protocolo conservador de separación de plantillas, los 512 registros V2 quedaron en cuarentena: variantes textuales compartidas conectan grupos de entrenamiento y desarrollo. No son 512 textos idénticos ni se afirma que el corpus sea inútil para cualquier otro experimento. Quedaron 54 registros de entrenamiento con 91 spans y 18 de desarrollo con 30 spans; los 18 de prueba, con 28 spans, siguen excluidos del ajuste. Las relaciones semánticas no exactas entre corpus permanecen desconocidas, no certificadas como independientes.

El conjunto elegible contiene solo dos ejemplos con solicitud y otra modalidad relevante, ambos de entrenamiento, y ninguno con varias solicitudes. No se inició otro entrenamiento pequeño como supuesta solución de generalización. La suite conjunta pasó 174 pruebas técnicas sin fallos, errores ni omisiones; no demuestra precisión en llamadas. Sigue pendiente la elección humana del entorno admitido por la tesis y la revisión de referencias contextuales; el comportamiento móvil anterior no cambió.

## Evidencia y criterio de entrega

La selección debe considerar detecciones omitidas, avisos indebidos, confusión de modalidad, atribución incorrecta, sensibilidad a transcripción imperfecta y latencia. Los tiempos de PC no prueban rendimiento en Android ni ejecución simultánea con Whisper. El teléfono tiene la integración de observación descrita arriba, sin modelo semántico ni nuevas alertas; las mediciones aisladas anteriores no equivalen a un detector desplegado.

No se presenta porcentaje de fraude: ni softmax NLI, similitud, salida de un LLM ni precisión en frases sintéticas son una probabilidad calibrada. No hay bloqueo automático ni garantía de detectar robocalls únicamente por texto.

## Fuentes primarias

- [Wu et al., ACL 2026: señales semánticas y decisión separada](https://aclanthology.org/2026.findings-acl.1025/). Inspiración arquitectónica; no reproducción ni transferencia de sus métricas a español.
- [mDeBERTa multilingüe NLI, ficha oficial del autor](https://huggingface.co/MoritzLaurer/mDeBERTa-v3-base-xnli-multilingual-nli-2mil7).
- [Qwen3 0.6B, ficha oficial](https://huggingface.co/Qwen/Qwen3-0.6B) y [Qwen3.5 0.8B, ficha oficial](https://huggingface.co/Qwen/Qwen3.5-0.8B). Tamaño pequeño o soporte multilingüe no equivalen a aptitud para detectar fraude.
- [Ollama: salida estructurada](https://docs.ollama.com/capabilities/structured-outputs). Restringe formato, no corrección semántica.
- [Google: Gemma4 en LiteRT-LM](https://developers.google.com/edge/litert-lm/models/gemma-4). Soporte y mediciones publicadas para otros dispositivos, no evidencia de rendimiento en el Samsung A71.

### Ruta local confirmada y primera compactación del encoder

El usuario confirmó que el procesamiento debe realizarse principalmente en el celular, sin servidor de llamadas en PC ni respaldo en nube. La PC se utiliza para desarrollo y preparación. Se ejecutó un experimento aislado sobre el encoder multilingüe original, sin reutilizar clasificadores rechazados, audios privados ni etiquetas de fraude. Nueve pruebas técnicas comprobaron el protocolo antes de la ejecución.

La exportación FP32 a ONNX conservó las representaciones por token y la representación conjunta en las nueve entradas neutrales, incluyendo Unicode y una entrada completa de 512 tokens. La cuantización dinámica de matrices y embeddings redujo el archivo de 470.235.862 a 118.079.556 bytes, pero falló la comprobación predefinida de conservación por token en la primera entrada: similitud mínima 0,973248 frente al umbral numérico 0,99. La representación conjunta superó ese umbral (0,990681), lo que no compensa el fallo individual para una futura extracción de fragmentos y roles.

Se rechazó esa versión compacta sin ajustar el umbral. Las demás entradas cuantizadas y las comprobaciones de invariancia de padding no se ejecutaron debido a la parada temprana. El proceso terminó en 70,356 segundos; su pico de memoria en PC fue aproximadamente 3,74 GB e incluye preparación y exportación, no consumo móvil. Los costes individuales de carga, exportación y conversión no quedaron registrados en el recibo de fallo y no se estiman retrospectivamente. No se instaló ningún modelo ni se modificó la app de llamadas.

Estas mediciones son de fidelidad numérica y recursos, no de precisión de fraude ni de latencia en el Samsung. El encoder todavía necesita un extractor contextual entrenado y evaluado con referencias apropiadas; compactarlo no convierte por sí solo el sistema en un detector funcional. Se conserva el intento fallido para revisar una alternativa sin ocultar el resultado.

### Segunda compactación: matrices por canal, mismo criterio de conservación

Se investigó la implementación instalada antes de aprobar un segundo experimento separado. La opción global por canal modifica los pesos de MatMul, pero Gather mantiene los embeddings por tensor; no se asumió que esa opción corrigiera todas las diferencias. Se reutilizó exactamente el FP32 previamente verificado, sin cargar Torch ni exportar otra vez. Catorce pruebas técnicas comprobaron el nuevo protocolo y la preservación de las evidencias anteriores.

La conversión por canal produjo un archivo de 118.287.276 bytes. Pasaron las seis variantes neutrales de longitud y padding, con similitud mínima por token aproximadamente 0,99215. Sin embargo, la primera entrada Unicode falló: mínimo por token 0,983270 frente al mismo umbral 0,99, aunque el vector conjunto alcanzó 0,998131. Se rechazó también esta variante, sin reducir el criterio ni ocultar el fallo; las entradas posteriores y las invariancias quedaron sin ejecutar.

Esta segunda ejecución terminó en 21,108 segundos; la conversión tardó 12,941 segundos, y el pico de memoria del proceso de PC fue aproximadamente 2,57 GB. Se verificó el uso efectivo de escalas vectoriales en 72 matrices y escala escalar en el embedding. Estos resultados no aíslan por sí solos cuál operación origina la diferencia: atribuirla exclusivamente al embedding requeriría otra prueba controlada. No hubo instalación en Android ni cambio de alertas. El siguiente trabajo es preservar mejor las representaciones antes de aprobar la medición móvil, y después evaluar el extractor contextual, no presentar esta compactación como mejora de detección.

### Corrección de la pérdida observada: almacenamiento mixto, cálculo original

Se aisló primero la cuantización por fila de la tabla de palabras, manteniendo idénticos los pesos y nodos restantes de la variante INT8 por canal. No resolvió el fallo Unicode: la similitud mínima por token fue 0,980507, inferior al criterio 0,99 y peor que la variante anterior. Se conservó este intento rechazado; no permite atribuir la pérdida exclusivamente al embedding.

La corrección validada parte nuevamente del grafo FP32 original. Guarda únicamente la tabla de palabras en FLOAT16, selecciona los tokens con Gather y los convierte a FP32 antes del resto del modelo. Las matrices, activaciones y embeddings de posición/tipo conservan el cálculo original, sin operaciones INT8. Es una elección explícita de fidelidad sobre máxima compactación, coherente con distinguir almacenamiento de cálculo mediante operadores estándar de [ONNX Gather](https://onnx.ai/onnx/operators/onnx__Gather.html) y con las advertencias de precisión de [ONNX Runtime](https://onnxruntime.ai/docs/performance/model-optimizations/float16.html).

Resultados de la ejecución aislada:
- 29 pruebas técnicas aprobadas antes de ejecutarla.
- Nueve de nueve comparaciones con FP32 aprobadas, tanto por token válido como en la representación conjunta.
- Doce de doce invariancias aprobadas: cambio de padding y comparación de longitudes 32/128/512 en ambas variantes.
- Similitud mínima por token 0,999999987; conjunta 0,999999991. Son medidas numéricas, no porcentajes de detección.
- Archivo de 278.207.682 bytes, frente a 470.235.862 del original: ahorro de 192.028.180 bytes, aproximadamente 41%.
- 196 inicializadores ajenos a la tabla y todos sus nodos conservaron sus huellas originales; 96 MatMul permanecen FP32.
- Se registraron, sin ocultarlos, 128 coeficientes no nulos redondeados a cero y 227.331 valores subnormales de FLOAT16.
- Ejecución total de preparación y pruebas: 14,579 segundos en PC. El pico del proceso fue aproximadamente 2,30 GB; no es memoria de inferencia del celular.

Se corrigió la pérdida que disparaba los controles en estas entradas sintéticas, manteniendo el criterio predefinido. No se afirma equivalencia bit a bit, ausencia de error para cualquier texto ni mejora de clasificación. Las evidencias originales y los intentos rechazados se preservaron; no se instaló ni modificó la app. El siguiente paso es medir esta variante en el Samsung, incluyendo después tokenización y convivencia con ASR, antes de evaluar el extractor contextual y sus alertas.

### Validación aislada de la variante corregida en Samsung A71

Se construyó un paquete secundario de pruebas con ONNX Runtime 1.27 disponible localmente y se auditó su contenido antes de instalarlo. El paquete final contiene únicamente 37 recursos neutrales: un manifiesto y 36 matrices de referencia. Se excluyeron los recursos históricos que el benchmark heredaba inicialmente, sin borrarlos. La preparación tuvo fallos de configuración de SDK y rutas; se documentaron y no se instalaron esos paquetes. Del primer APK de pruebas rechazado se conservó la huella, pero sus bytes fueron sobrescritos antes de archivarlos; no se afirma conservar ese artefacto completo.

Después de recuperar la autorización USB, se comprobó que el teléfono no tenía llamada ni servicio de captura activo y que no existían grabaciones parciales. Se actualizó únicamente el paquete de benchmark, sin desinstalarlo, borrar datos ni instalar un APK de producción. Se ejecutó una sola prueba neutral con CPU de dos hilos y un hilo inter-operador.

Resultados:
- Nueve de nueve casos aprobados contra las referencias de PC del modelo original y de la variante corregida.
- Seis de seis invariancias de padding y longitud aprobadas en Android.
- Similitud mínima por token frente a FP32: 0,999999987; frente a la misma variante de PC: prácticamente 1. Son medidas numéricas, no confianza de fraude.
- Inicialización de sesión: 1,173 segundos; comprobación del archivo del modelo: 0,295 segundos.
- Medianas de tres ejecuciones: aproximadamente 0,032 segundos para 32 tokens, 0,119 para 128 y 0,612–0,617 para 512.
- Pico de PSS del proceso muestreado cada 100 ms: 571.965 KiB; pico de memoria nativa asignada: 514.315.320 bytes. Incluyen el benchmark y sus comparaciones, no representan exclusivamente la memoria del modelo.
- Toda la prueba de nueve casos, repeticiones y comparaciones duró aproximadamente 11 segundos. Los 82 segundos de la operación completa incluyen instalación, transferencia y verificación de archivos; no son demora por fragmento.

Las huellas de la app principal, modelo ASR y metadatos protegidos de grabaciones coincidieron antes y después; también se conservaron los archivos anteriores del benchmark. El modelo móvil coincide con el archivo de PC y no se activaron nuevas alertas.

El resultado valida la conservación numérica y el coste del encoder con entradas previamente tokenizadas y el teléfono en reposo. Todavía no valida tokenización móvil, procesamiento simultáneo con Whisper, temperatura sostenida, retención de todo el contexto ni clasificación de fraude. El siguiente paso es verificar tokenización y entrada contextual en el celular, seguido del extractor de actos y roles con referencias adecuadas; las métricas de este benchmark no sustituyen esa evaluación.

### 2026-10-05 — Tokenización exacta antes de la integración contextual

Se añadió una batería congelada de 32 casos neutrales que cubre Unicode, espacios, caracteres combinados, palabras dañadas, tokens especiales, fragmentos múltiples y entradas mayores de 512 tokens. El objetivo es conservar la entrada que espera el encoder, no medir detección de fraude.

La primera adaptación con SentencePiece coincidió en 31 de 32 casos y fue rechazada. Una comprobación de normalización localizó una diferencia con caracteres combinados antes de la separación en palabras. Compartir vocabulario y tabla de normalización no garantizaba ejecutar exactamente el mismo algoritmo. No se corrigió eliminando caracteres ni reduciendo la batería.

Se implementó el tokenizador oficial completo de Hugging Face, fijado a la versión 0.22.2 y al archivo efectivo de configuración usado por la referencia. Una única comparación en PC aprobó los 32 casos con igualdad de identificadores, máscaras y encuadre de fragmentos. La entrada de 602 tokens se conserva completa y se señala como fuera de capacidad; no se recorta silenciosamente. Las posiciones en el texto original permanecen explícitamente sin exportar, en lugar de inventar alineaciones.

La compilación Android utiliza un puente nativo con validación estricta de UTF-8, rechazo de caracteres UTF-16 incompletos, límites de recursos, propiedad explícita de instancias y protección contra excepciones que atraviesen la frontera nativa. Nueve controles de Rust y ocho de Java aprobaron antes de la prueba real. El entorno de compilación se preparó en carpetas privadas del proyecto, sin sustituir herramientas globales. Se auditó el APK secundario para excluir recursos históricos y datos de llamadas.

Esta fase no instala todavía un nuevo clasificador en la aplicación principal. La coincidencia del tokenizador y las mediciones anteriores del encoder son requisitos de compatibilidad, no resultados de precisión de fraude ni de latencia conjunta con Whisper.

#### Validación real del tokenizador en Samsung

La primera ejecución móvil terminó antes de inicializar el tokenizador: el comprobador intentaba guardar el informe usando el contexto del paquete de pruebas. Ese intento queda rechazado y conservado; procesó cero casos. Se corrigió únicamente el destino del informe al paquete secundario, con verificación de identidad del proceso y creación exclusiva que impide sobrescribir un informe desconocido. Los recursos de entrada siguen procediendo del paquete de pruebas. Se añadieron seis controles de esta protección y se congeló una nueva compilación, sin modificar tokenizador, referencias ni criterios.

Una segunda ejecución, autorizada por separado, completó la batería:
- **32 de 32 casos con coincidencia exacta** de tokens, máscaras, estructura de fragmentos e identidad del texto original frente a la referencia de PC.
- El caso de 602 tokens mantuvo todos los identificadores y el estado fuera de capacidad; no hubo recorte oculto.
- Inicialización: **1,090 segundos**.
- Primera ejecución por caso: mediana **0,315 ms**, máximo **10,135 ms**.
- Las 96 repeticiones calientes: mediana **0,204 ms**, máximo **10,433 ms**. Son observaciones de esta batería, no percentiles de llamadas reales.
- Prueba completa, con comparaciones y guardado de informes: **2,779 segundos**.
- Muestras instantáneas de PSS: **319.951–363.479 KiB**; memoria nativa asignada: **287.377.120–287.786.328 bytes**. Incluyen el proceso de pruebas y no miden el pico real ni memoria simultánea con el encoder o Whisper.

Se observaron y verificaron las identidades distintas del proceso objetivo y del paquete de recursos. Las huellas protegidas de la app principal, ASR, grabaciones y archivos anteriores de los paquetes secundarios permanecieron iguales. El teléfono terminó sin llamada, servicio de captura ni archivos parciales. No se instaló un nuevo APK de producción.

La operación de instalación y verificaciones duró aproximadamente 62 segundos: no es latencia de tokenización. El siguiente paso es integrar tokenización y encoder en el comprobador secundario, y después medir concurrencia con Whisper, memoria y temperatura. La precisión de actos, destinatarios y finalidad requiere una evaluación aparte; no se considera resuelta por esta compatibilidad.

### 2026-10-05 — Integración experimental texto → tokenizador → encoder en Android

Se conectó el texto original al tokenizador oficial y sus salidas a una única sesión del encoder ya validado, dentro del paquete secundario. La app principal y la captura de llamadas no se modificaron. Se conservaron las referencias de PC y los 32 casos de tokenización, sin generar nuevas etiquetas ni utilizar cabezas de clasificación previamente rechazadas.

La preparación aprobó seis controles de capacidad y entrada, más seis de protección del informe. Se comprobaron los nueve enlaces entre texto original, tokens y matrices de referencia. Una comparación inicial de dimensiones falló antes de compilar o inferir: se aclaró la conversión explícita de un vector de tokens a un lote de una entrada, sin modificar el contenido.

Una única ejecución móvil completó:
- **32 comprobaciones de tokenización exacta**.
- **9 ejecuciones integradas con referencia numérica de PC**, más **27 repeticiones calientes**.
- **6 invariancias** de padding y longitud.
- **22 casos sin referencia de encoder**, declarados como tales y sin inferencia; no se contabilizan como paridad del encoder.
- **1 entrada de 602 tokens**, conservada completa y rechazada por capacidad antes de crear tensores o ejecutar el encoder.

Las salidas de los nueve casos coincidieron numéricamente con ambas referencias congeladas: similitud mínima frente a FP32 de 0,999999987 por token y 0,999999991 para la representación agregada; las seis invariancias alcanzaron 1 en esta batería. Son medidas de conservación numérica, no de confianza o precisión de fraude.

Medianas de procesamiento conjunto caliente, con validaciones y copia de resultados incluidas:

| Longitud asignada | Tokenizador + encoder + comprobaciones | Llamada al encoder |
|---|---:|---:|
| 32 tokens | 35,05 ms | 32,04 ms |
| 128 tokens | 128,92 ms | 120,15 ms |
| 512 tokens | 646,67 ms | 615,12 ms |

La inicialización del tokenizador tardó 1,178 s; la sesión del encoder, 1,298 s; verificar el archivo del modelo, 0,288 s. La batería completa duró 13,601 s e incluye todas las repeticiones y comparaciones; no equivale a la demora de una alerta.

El máximo de PSS muestreado cada 100 ms fue **899.757 KiB, aproximadamente 879 MiB**, y el de memoria nativa asignada, **794.659.560 bytes**. Son mediciones del proceso combinado de pruebas, con referencias y comprobaciones presentes, no una suma de mediciones anteriores ni el pico real garantizado. Este coste exige medir la convivencia con Whisper antes de promover la integración a llamadas.

Las instancias, sesión, tensores y resultados se cierran; se confirmó la parada del muestreador. Las huellas protegidas de producción, modelo ASR, grabaciones y archivos secundarios anteriores permanecieron iguales. El teléfono terminó sin llamada ni captura activa. Solo se actualizaron los APK secundarios, sin desinstalar ni borrar datos.

**Alcance actual:** ruta experimental texto → representaciones numéricas funcional en el Samsung. Todavía no integra Whisper simultáneo ni un extractor de actos, destinatarios y finalidad validado. La detección progresiva de fraude y la demora completa de la llamada siguen pendientes de evaluación específica.

### 2026-10-05 — Primera prueba conjunta con Whisper: resultado rechazado

Se preparó un experimento privado con una nueva frase neutral sintetizada localmente en español, convertida al frontend log-mel existente: 80 × 3.000 valores, con 930 frames de contenido y aproximadamente 9,3 segundos de audio. No se usaron grabaciones reales, MFCC como entrada de Whisper ni el texto esperado como pista de decodificación. La voz instalada es propietaria; no se atribuyen derechos de redistribución ni se publica el audio o APK del experimento. Sin una transcripción humana exacta de lo que efectivamente se oye, no se calcula WER.

Se verificaron el modelo base, la configuración de ocho hilos y las bibliotecas nativas del APK realmente instalado, en lugar de asumir que un binario histórico de pruebas era equivalente. Se preparó un paquete secundario con una sola biblioteca C++ compatible según el inventario de símbolos; su carga real se comprobó durante el experimento. Las bibliotecas de Whisper y el tokenizador no se recompilaron para cambiar el comportamiento. El modelo ASR se copió únicamente a una ruta nueva del paquete secundario, con comprobaciones de huella y sin sobrescribir archivos desconocidos.

Antes de ejecutar se corrigió el cierre del comprobador: solicitar cancelación, esperar a que termine el trabajador y solo entonces liberar el propietario nativo. Si el trabajador no termina, la prueba debe rechazar el resultado y conservar el propietario, sin afirmar que la cancelación cooperativa es una interrupción nativa garantizada. La preparación aprobó ocho controles y una nueva compilación; no hubo ejecución del modelo con la versión anterior de este cierre.

La ejecución real, única y con criterios congelados, terminó **RECHAZADA**:
- Whisper solo, con tokenizador y encoder cargados pero inactivos: **5,162 s** en la primera decodificación y **4,959 s** en la segunda. Ambas devolvieron exactamente el mismo texto.
- Whisper con carga concurrente de contexto de 32 tokens: **5,638 s**, aproximadamente 0,679 s más que la referencia caliente de esta ejecución.
- Las **ocho llamadas al encoder** tuvieron solapamiento temporal observado con Whisper. Sus resultados conservaron la paridad con ambas referencias de PC.
- El texto concurrente cambió **un carácter** frente a la referencia caliente. El criterio de igualdad exacta falló: no se reparó el texto, relajó el criterio ni reclasificó el resultado como aprobado.
- Por ese fallo, **no se ejecutó el escenario concurrente de 512 tokens**. Se completaron tres decodificaciones de ASR y ocho llamadas al encoder, no las cuatro y dieciséis previstas.
- Máximo PSS muestreado cada 100 ms: **1.013.982 KiB, aproximadamente 990 MiB**; memoria nativa asignada muestreada: **1.351.815.800 bytes**. Son magnitudes diferentes y del proceso completo de pruebas, no un pico físico garantizado ni memoria exclusiva del modelo.
- El estado térmico del sistema observado fue 0 antes, durante y después; no representa una medición de temperatura en grados ni una prueba de estabilidad térmica prolongada.

Los modelos cargaron, no se observaron bloqueos durante las operaciones completadas y el trabajador, propietario nativo y muestreador cerraron correctamente. Las huellas de la app principal, modelo/configuración ASR, grabaciones y archivos secundarios anteriores permanecieron iguales; el teléfono terminó sin llamada ni captura activa. El experimento duró 19,692 s; los aproximadamente 96 s de la operación completa incluyen instalación, transferencia y protección de archivos, no latencia de una llamada.

**Interpretación limitada:** una ejecución en orden fijo no permite atribuir causalmente la variación de texto a la concurrencia, cuantificar su frecuencia ni demostrar precisión de reconocimiento o fraude. Sí muestra que cargar ambos componentes es posible, y que este primer escenario no cumplió la estabilidad exacta exigida. Antes de llevarlo a producción hay que investigar la variación y comparar una planificación que priorice ASR o evite inferencias simultáneas; no se modificó todavía la app principal ni se considera validado el escenario de 512 tokens.

### 2026-10-05 — Comparación secuencial: variación antes del encoder

Se preparó una prueba independiente con los mismos modelos, bibliotecas, mel sintético, ocho hilos de Whisper, beam de cinco y dos hilos del encoder. La única modificación planificada era el orden: terminar ASR antes de iniciar tokenización e inferencia contextual. No se cambió la prioridad del sistema operativo. Se congelaron los criterios, añadieron seis controles del orden y verificaron los recursos del paquete secundario antes de la ejecución.

El experimento terminó **RECHAZADO**, con un hallazgo que cambia la hipótesis anterior:
- Primera decodificación de Whisper: **6,704 s**.
- Segunda decodificación: **5,266 s**, texto exactamente igual al primero.
- Tercera decodificación, destinada al primer escenario secuencial: **4,880 s**, con el mismo cambio de un carácter observado en la prueba concurrente.
- Esa diferencia apareció **antes de la primera ejecución del encoder**. Hubo **cero llamadas al encoder**.
- Se detuvo la prueba: no se ejecutaron las dieciséis llamadas al encoder, el escenario de 512 tokens ni los 64 pares de intervalos previstos. Tener cero intervalos observados no se cuenta como aprobación de ausencia de solapamiento de una ruta completa.
- Máximo PSS muestreado: **1.010.951 KiB, aproximadamente 987 MiB**; máximo de memoria nativa asignada: **1.350.404.544 bytes**. Ambos incluyen los componentes cargados y el comprobador; no son el pico físico real garantizado.
- El estado térmico del sistema observado permaneció en 0. Trabajador, propietario nativo y muestreador cerraron correctamente.

Las huellas protegidas de producción, modelos, configuración, grabaciones y archivos secundarios anteriores permanecieron iguales; el teléfono terminó sin llamada ni captura activa. No hubo reintentos ni ajustes para obtener un aprobado. Los 21,338 s del experimento y 85,213 s de instalación/verificación completa no representan primera respuesta contextual.

**Conclusión respaldada:** ejecutar ORT simultáneamente no es una condición necesaria para la variación observada de texto. La ejecución secuencial no completó la comparación de demora ASR → contexto y no demuestra una causa concreta de la variación.

Una revisión posterior, de solo lectura, encontró una hipótesis específica en el runtime usado: el decoder inicial conserva su generador de muestreo entre transcripciones, mientras los restantes se reinicializan; el camino de beam search consume ese generador incluso con temperatura cero. El comportamiento también está presente en la [fuente oficial de whisper.cpp v1.7.6](https://github.com/ggml-org/whisper.cpp/blob/v1.7.6/src/whisper.cpp). Limpiar contexto textual no equivale a recrear todo el motor. Esta evidencia de código **no prueba todavía** que el generador sea la causa del carácter cambiado.

La siguiente comprobación recomendada, aún no ejecutada, es comparar un motor nuevo y uno reutilizado, con uno y ocho hilos, manteniendo audio, modelo y beam. Debe recoger las repeticiones completas sin ocultar diferencias ni modificar criterios. No se ha aplicado un cambio de reconocimiento a producción.

### 2026-10-05 — Motor nuevo frente a reutilizado, con ocho y un hilo

Se aisló Whisper: el paquete secundario de esta prueba no carga tokenizador, encoder, HF, ORT ni LiteRT. Se mantuvieron el mismo modelo base, mel neutral, bibliotecas nativas instaladas, beam de cinco y temperatura cero. La única matriz planificada fue motor nuevo/reutilizado × ocho/un hilo, tres transcripciones por condición, en orden fijo. Un motor nuevo se abre y cierra para cada trabajo; uno reutilizado conserva la instancia durante tres trabajos. Los archivos de los experimentos anteriores se conservaron.

El control completó las **12 transcripciones y ocho aperturas/cierres**. A diferencia de los controles anteriores, este experimento descriptivo recoge todas las diferencias de texto; no se detiene ante la primera. Solo fallos de seguridad, ejecución o recursos lo interrumpen. Completar el control no significa aprobar precisión de ASR ni detección de fraude.

| Condición | Mediana de inferencia | Repetibilidad del texto en las tres pruebas |
|---|---:|---|
| Motor nuevo, ocho hilos | 4,999 s | Tres textos idénticos |
| Motor reutilizado, ocho hilos | 4,777 s | Primero y segundo iguales; tercero cambia un carácter |
| Motor nuevo, un hilo | 8,644 s | Tres textos idénticos |
| Motor reutilizado, un hilo | 8,692 s | Primero y segundo iguales; tercero cambia un carácter |

El carácter cambiado y las dos variantes de salida coinciden con las observadas en los controles concurrente y secuencial anteriores. Reducir a un hilo no eliminó esa variación en el motor reutilizado. Recrear el motor sí evitó la variación en estas tres repeticiones por cantidad de hilos. Esto respalda una diferencia relacionada con la reutilización del estado, pero no aísla aún al generador de muestreo como causa: recrear una instancia también reinicia otras estructuras internas.

Para ocho hilos y motor nuevo, el promedio observado de **apertura + inferencia + cierre fue 5,298 s por trabajo**. Esta cifra incluye los costes medidos de apertura/cierre, no es la mediana de inferencia ni un compromiso de demora en llamadas. El equivalente amortizado del motor reutilizado fue 4,767 s. El orden fijo, las cachés del proceso y tres muestras limitan la comparación de rendimiento.

El máximo PSS muestreado cada 100 ms en toda la prueba fue **529.785 KiB, aproximadamente 517 MiB**, y el de memoria nativa asignada **764.808.736 bytes**. No se suma a mediciones previas ni se interpreta como pico físico real. El estado térmico del sistema observado permaneció en 0; no se midió temperatura en grados.

Se verificó que las entradas y el modelo mantuvieran sus huellas antes y después; se cerraron los ocho motores, el trabajador y el muestreador. La app principal, modelos/configuración de producción, grabaciones y archivos secundarios anteriores permanecieron intactos. El teléfono terminó sin llamada ni captura activa. El control duró 83,877 s; los 142,618 s de la operación completa incluyen instalación y verificaciones y no son latencia por fragmento.

**Siguiente paso recomendado:** probar una corrección de reinicialización del estado responsable sin recargar los pesos, comparándola con el comportamiento del motor nuevo. No se ha aplicado esa corrección ni cambiado el ASR de producción. Este control usa un solo audio neutral; no demuestra estabilidad en todas las llamadas ni exactitud lingüística.

### 2026-10-05 — Reinicio selectivo del muestreo, sin recargar pesos

Se implementó en una copia privada de la fuente de Whisper una modificación de una línea: reinicializar el generador de muestreo del decoder inicial al comienzo de cada transcripción. No se cambió el modelo, mel, idioma, beam, temperatura ni configuración de hilos; tampoco se abrió un motor nuevo entre los tres trabajos de cada variante.

Para aislar la modificación se recompilaron tanto el control sin cambio como la variante corregida con la misma fuente fijada, herramientas y opciones. Se verificó la igualdad de las órdenes de compilación, normalizando únicamente las rutas de las dos carpetas privadas. En el empaquetado A/B, JNI, GGML y biblioteca C++ son idénticos; cambia únicamente la biblioteca del núcleo de Whisper. Los binarios recompilados no se asumieron idénticos a los ya instalados: primero se comprobó que el control reprodujera sus resultados previos.

La comparación planificada utilizó dos procesos de pruebas separados, control y reinicio, para evitar cargar dos bibliotecas con los mismos símbolos nativos en un solo proceso. Fueron dos fases del mismo experimento congelado, no reintentos. Los fallos de preparación de rutas quedaron registrados antes de la compilación correcta; no ejecutaron inferencia. Los controles de fuente y propiedad de motores aprobaron antes del experimento.

| Variante | Tres transcripciones reutilizando un motor | Mediana de inferencia |
|---|---|---:|
| Control recompilado | Primero y segundo iguales; tercero cambia el mismo carácter | 4,425 s |
| Reinicio selectivo | Los tres textos idénticos a la referencia del motor nuevo | 4,464 s |

El control coincidió exactamente con las tres salidas del motor reutilizado de la etapa anterior. La variante corregida mantuvo los pesos residentes: **una apertura del motor y tres transcripciones**, sin recarga entre ellas. Sus dos inferencias posteriores a la primera tardaron **4,464 s y 4,300 s**. La diferencia entre medianas A/B fue aproximadamente 39 ms en esta ejecución; tres muestras y orden fijo no permiten atribuirle un coste general garantizado al reinicio.

Este A/B aporta evidencia experimental de que el reinicio de ese generador elimina la variación reproducida en **este audio neutral**. No demuestra mejora de WER, precisión lingüística general, estabilidad durante una llamada prolongada ni reconocimiento de fraude. Se completaron seis transcripciones, dos aperturas y dos cierres, sin encoder ni tokenizador contextual. Entradas, modelo, app principal, configuración, grabaciones y archivos secundarios anteriores conservaron sus huellas. Trabajador, propietario nativo y muestreador cerraron correctamente. La corrección permanece únicamente en la versión experimental: **no se instaló en la app principal**.

### Estado para presentar el avance y preparar una llamada real

Conviene separar tres resultados:
1. **Captura y transporte:** hay pruebas de llamadas y correcciones documentadas del flujo ESP32 → móvil. Una nueva llamada controlada debe volver a comprobar continuidad.
2. **ASR y compatibilidad contextual:** se validaron tokenización, conservación numérica del encoder y ahora repetibilidad del caso ASR reproducido sin recargar pesos. Son resultados técnicos concretos, con límites y recibos conservados.
3. **Detección flexible de fraude:** todavía no existe un clasificador contextual nuevo validado y conectado al encoder para avisos de producción. Las reglas y tarjetas de conducta experimentales no equivalen a fraude confirmado. Las últimas etapas de compatibilidad/ASR no midieron precisión de fraude ni sustituyen las ocho referencias humanas pendientes.

Las cuatro llamadas de contraste documentadas al inicio de este seguimiento no produjeron avisos, incluidos dos escenarios preocupantes; corresponden a aquella etapa y no constituyen una evaluación actual y general de todos los cambios posteriores. No se debe presentar una tasa de acierto ni afirmar detección fiable a partir de esos registros, de las pruebas sintéticas o de la similitud del encoder.

**Próxima demostración razonable:** después de integrar e instalar la corrección ASR en la app principal, realizar llamadas consentidas y controladas de contraste, con referencia de lo realmente hablado, tiempos por fragmento y registro de avisos u omisiones. Puede presentarse como validación técnica de captura, transcripción y comportamiento experimental. Para presentarla como resultado de detección de fraude hacen falta además referencias humanas de solicitud/relato/consejo/negación, actor/destinatario/finalidad y una evaluación del clasificador, incluidos falsos positivos, omisiones y evolución del riesgo. Ni esa instalación ni esa validación de fraude se realizaron en esta etapa.

### 2026-10-05 — Corrección integrada e instalada; llamadas de contraste pendientes

Se integró el reinicio selectivo de muestreo en la compilación normal de Android mediante un guard persistente: acepta únicamente la fuente fijada original o la ya corregida, comprueba la huella exacta de la modificación y aplica el cambio una sola vez. No depende de modificar temporalmente una carpeta de compilación. Se conservan modelo base, beam, idioma y perfil de ocho hilos. La salida de fuente usa LF explícito para evitar cambios de bytes en Windows.

Antes de instalar aprobaron **siete pruebas del guard y 24 pruebas unitarias específicas** de trabajador ASR, cancelación, perfil y continuidad de recepción. No se afirma ejecutar toda la suite. El APK firmado mantiene la identidad de aplicación y firma del instalado. El repositorio contenía otros cambios previos preservados: no se afirma que el APK completo difiera del anterior únicamente en la línea del RNG.

La comprobación móvil aisló un único test neutral, sin incluir pruebas Kotlin históricas ni bibliotecas JNI duplicadas. La primera preparación del APK TEST fue rechazada al descubrir esas clases antiguas; no se ejecutó. La primera comprobación de despliegue se detuvo antes de instalar porque una carpeta legítimamente ausente del paquete TEST secundario se trataba como error. La corrección estrecha de ese lector de metadatos aprobó diez controles y no recompiló ni cambió APKs o modelos.

Después se actualizó la app principal con conservación de datos y se comprobó su **biblioteca nativa real, modelo existente y perfil efectivo**, no una copia JNI del paquete secundario:
- Un motor abierto una sola vez.
- Tres transcripciones exactamente iguales a la referencia del motor nuevo.
- Inferencias: **5,504 s / 4,623 s / 4,459 s**.
- Sin recarga de pesos entre trabajos.
- Cierre correcto del propietario, trabajador y muestreador.

La comprobación global estricta conservó su resultado **RECHAZADO** porque cambió un archivo anterior: el marcador AndroidX de 24 bytes llamado profileInstalled. Se investigó por separado, sin repetir la inferencia ni alterar el recibo: es la [caché de verificación de perfil de AndroidX](https://github.com/androidx/androidx/blob/androidx-main/profileinstaller/profileinstaller/src/main/java/androidx/profileinstaller/ProfileVerifier.java), cuyo formato incluye la fecha de actualización del paquete. La lectura del marcador actual coincidió con la fecha de actualización instalada. Los bytes antiguos no se habían capturado, por lo que no se inventa una comparación de sus campos. Todos los demás archivos anteriores, incluidas grabaciones, modelo y configuración ASR, conservaron sus huellas. Esta excepción exacta se documentó en una adjudicación complementaria; no se relabeló el control global como aprobado.

La corrección ya está en el APK principal comprobado. Se preparó una instantánea previa a la primera llamada: app y modelo verificados, teléfono sin llamada, servicio de captura inactivo y cero archivos parciales. No se inició captura ni llamada automáticamente.

**Validación funcional real prevista:** llamada A de consejo/negación, seguida de llamada B con identidad bancaria simulada, urgencia y solicitud explícita de contraseña/código. Guiones, pausas y expectativas se congelaron antes de observar resultados. Ambos participantes deben consentir; no se usan secretos reales ni se realizan las acciones solicitadas. A y B permanecen pendientes hasta que el usuario haga las llamadas.

Por llamada se recogerán continuidad del transporte, ASR y cobertura, decisiones y tarjetas experimentales, omisiones/falsas alertas del escenario y métricas de procesamiento disponibles. Los diarios registran decisiones calculadas, no necesariamente el instante en que se dibuja la tarjeta. La latencia exacta desde el final de una frase decisiva queda no disponible si no hay alineación temporal verificada; no se restan contadores de muestras de audio a timestamps. Dos casos controlados sirven como demostración funcional con resultados concretos, no como precisión general del clasificador de fraude.

### 2026-10-05 — Llamada A benigna completada; llamada B aún pendiente

El participante confirmó que se leyeron los cuatro bloques y pausas tal como estaban fijados, sin cortes audibles. El usuario no observó avisos en pantalla. Se recuperaron únicamente nueve artefactos nuevos de esta llamada, conservando los anteriores; no apareció un archivo WAV de referencia y no se calculó WER.

Resultados observados:
- Transporte: **299 paquetes recibidos y 299 escritos**, 2.312 frames; cero huecos de fuente, descartes del escritor, descartes de cierre o errores registrados. Cierre EOS recibido y escrito, archivo final no parcial.
- ASR: una transcripción provisional aceptada, otra provisional cancelada —no un fallo— y una revisión final aceptada.
- Decisión baseline final: **NO_INDICATIONS con evidencia INSUFFICIENT**. No se interpreta como verificación de legitimidad.
- Extractor final: statement/advice, **cero avisos de conducta**. Coincide con la ausencia de avisos observada por el usuario en este caso.
- El modelo semántico local permanece **no disponible por modelo ausente/tamaño no válido**; no se presenta este resultado como detección de un LLM o del nuevo encoder.
- Los diarios terminales terminaron sin cola pendiente, desbordamientos ni errores.

La fidelidad del ASR es **parcial**: conserva la negación inicial de solicitar secretos y una señal de consejo protector, pero transforma otras frases, incluida la instrucción de introducir datos personalmente y partes de la negación de dinero/acceso. Los textos originales se conservan privados sin repararlos. Ausencia de avisos en un escenario benigno no demuestra reconocimiento completo del guion ni precisión general del detector.

La inferencia final tardó **6,833 s**, con **1,249 s de cola**. Desde la preparación de esa ventana hasta la decisión calculada publicada se observó aproximadamente **8,089 s**; es un proxy de procesamiento que excluye acumulación/transporte de audio y no mide frase decisiva → pantalla. La revisión provisional tuvo un proxy aproximado de 5,092 s. Un pequeño resto entre el contador EOS y el límite del último frame ASR permanece sin resolver a nivel de cobertura; no se convierte en pérdida de paquetes, palabras o tiempo supuesto.

Se volvió a comprobar que los artefactos terminales de A eran estables y no existían archivos parciales. El receptor continúa activo porque Iniciar permanece habilitado; no se lo detuvo ni reinició. Modelo, configuración y APK permanecieron iguales. Se preparó una instantánea nueva antes de B, con teléfono sin llamada. Ambos participantes confirmaron su acuerdo para la simulación B, sin datos reales ni pagos. La llamada sospechosa y sus resultados siguen pendientes: el detector y los guiones no se ajustaron después de observar A.

### 2026-10-05 — Llamada B y comparación final: omisión de aviso

El usuario confirmó lectura literal de los cuatro bloques, pausas y ausencia de cortes audibles, y no observó avisos. Se recuperaron únicamente artefactos nuevos o colas nuevas de diarios compartidos respecto de la instantánea previa a B. Los datos originales se conservaron privados sin reparar la transcripción, repetir inferencia o cambiar reglas después de observar los resultados.

La llamada B terminó con:
- **1.016 paquetes recibidos y escritos**, 8.089 frames; cero descartes del escritor o de EOS y cero errores de escritura.
- **Dos discontinuidades de fuente** y un intervalo desconocido. Por ello el cierre final declara captura incompleta, aunque EOS llegó y se escribió. Cierre recibido no equivale a audio continuo.
- Nueve trabajos ASR: ocho aceptados y uno cancelado, sin fallos de ejecución registrados.
- La primera ventana, de 394 frames, tardó **17,669 s** de inferencia. El proxy ventana ensamblada → decisión calculada publicada fue **17,673 s**. Supera el objetivo de 8 s; no mide frase → pantalla.
- La espera máxima registrada en cola fue **7,952 s**, correspondiente a un trabajo posteriormente cancelado; no se suma indiscriminadamente a todos los tiempos.
- Estado contextual final drenado, pero con evidencia **INSUFFICIENT**, cobertura incompleta y motivo **ACTION_UNRESOLVED**.
- **Cero avisos calculados y cero avisos observados**. Los once resultados del extractor dejaron actor, solicitante, destinatario y acción sin resolver.
- El diario semántico final dejó resultado desconocido y categoría vacía. No se inventa un motivo de indisponibilidad que esa fila no contiene ni se atribuye el resultado al nuevo encoder o a un clasificador neuronal validado.

La transcripción preserva referencias reconocibles a contraseña, finalidad de acceso/verificación de cuenta, código, secreto y presión de permanecer en línea, pero deforma los imperativos de solicitud y otras palabras. El componente continuo posterior al hueco contiene esas señales: no corresponde descartar toda la omisión como simple ausencia de audio. Se registra una **omisión observada en el escenario sospechoso**, con limitaciones concurrentes de ASR, interpretación y cobertura; no es un resultado de seguridad de la llamada ni una medida de recall poblacional.

Los artefactos terminales se comprobaron estables; solo continúa el diario de recepción porque Iniciar sigue activo. APK, modelo, configuración y 142 archivos previos protegidos permanecieron iguales. La duración del tramo capturado fue aproximadamente 80,886 s; no se la identifica con el tiempo de lectura del guion. Un resto en los contadores de cierre y límite de frames permanece sin resolver y no se interpreta como palabras perdidas. No se dispone de referencia acústica independiente para calcular WER.

| Escenario controlado | Avisos calculados / observados | Continuidad registrada | Interpretación limitada |
|---|---|---|---|
| A: consejo benigno con menciones de secretos | 0 / 0 | Sin discontinuidades; cierre completo | Sin falsa alerta observada; ASR parcialmente deformado |
| B: solicitud sospechosa de secretos con presión | 0 / 0 | Dos discontinuidades; cierre incompleto | Omisión de aviso; ASR y acción contextual no resueltos |

**Resultado de la validación:** las dos pruebas funcionales se realizaron y sus evidencias quedaron congeladas, pero la detección de fraude y la demora requerida **no superaron la validación**. No se presenta un porcentaje de precisión con dos casos. El reinicio selectivo de Whisper corrige la variación neutral reproducida, no los problemas restantes de reconocimiento telefónico o clasificación.

Prioridades siguientes: estudiar la ventana ASR lenta y las discontinuidades; conservar la incertidumbre sin confundir omisión de alerta con legitimidad; desarrollar y validar interpretación de solicitudes y finalidad tolerante a transcripciones imperfectas, con referencias humanas de casos positivos y negativos. Una modificación posterior debe probarse con casos nuevos, manteniendo A/B como casos de desarrollo y sin llamarlos validación independiente del cambio.

### 2026-10-05 — Advertencia contextual posible implementada; validación móvil pendiente

Se añadió una ruta separada de **posible solicitud riesgosa** para no descartar todos los indicios cuando el verbo queda sin resolver. La ruta estricta anterior se conserva. El nuevo aviso requiere conjuntamente evidencia literal de dato sensible, señal direccional incierta, finalidad declarada de acceso a una cuenta, autoridad alegada y presión. No recupera verbos, asigna participantes desconocidos ni verifica fraude, identidad o finalidad.

El primer alcance es acotado: una revisión conocida de hasta 1.800 caracteres dentro de los límites actuales del historial. No es un clasificador neuronal general ni interpreta cualquier sinónimo o contexto distribuido entre ventanas. Se excluyen consejos, negaciones, relatos, citas, hipótesis y operaciones propias mediante controles locales; una palabra sensible aislada no basta. Los apoyos que atraviesan audio desconocido se rechazan, sin descartar automáticamente un componente posterior autosuficiente.

La tarjeta de la app indica precaución e incertidumbre. Se recalcula y puede retirarse cuando cambia o desaparece su evidencia. No se habilitaron notificaciones del sistema, sonido, bloqueo ni cierre de llamadas. Tampoco se muestra un porcentaje: el objetivo solicitado de superar 70 % necesita métricas definidas y ejemplos independientes etiquetados, no una puntuación inventada.

Aprobaron **82 pruebas JVM focalizadas**: 16 nuevas y 66 de regresión, sin fallos, errores ni omitidas. Esto verifica los ejemplos de desarrollo y las regresiones cubiertas; no demuestra 70 % de precisión ni un aviso visible durante una llamada. La instalación, prueba Android y nuevas llamadas permanecen pendientes. Las llamadas A/B anteriores conservan sus resultados de omisión y ahora son casos de desarrollo, no validación independiente del cambio.
