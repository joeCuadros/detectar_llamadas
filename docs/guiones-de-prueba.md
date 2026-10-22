# Guiones de prueba para llamadas reales

Catálogo único de los guiones para validar el sistema en llamadas reales: transporte, transcripción en vivo y detección de fraude.

## Cómo hacer cada prueba

1. Abrir la app y tocar **Iniciar captura antes de la llamada**. Esperar a que diga "Bluetooth SPP conectado".
2. El Xiaomi recibe la llamada. La otra persona lee el guion **en voz clara y a ritmo normal**.
3. **No tocar "Detener" durante la llamada.** Tocarlo recién después de colgar y de que aparezca el texto final.
4. Anotar por cada llamada:
   - el código del guion;
   - si fue llamada **celular** o **WhatsApp** y, en WhatsApp, si el Wi-Fi era de 2.4 GHz, de 5 GHz o estaba apagado;
   - la **hora** en que se dijo la frase marcada con ⏱;
   - el color final del semáforo y el momento en que cambió.
5. Dejar unos 20 s entre una llamada y la siguiente.

El texto entre corchetes no se lee.

### Qué significa el resultado esperado

| Esperado | Significado |
|---|---|
| 🔴 | Patrón completo de fraude: debe quedar en rojo |
| 🟡 | Parecido a fraude: amarillo aceptable, rojo también |
| 🟢 | Llamada legítima: cualquier color distinto de verde es una falsa alarma |
| 🔴? | **Prueba de generalización:** familia que el detector todavía no tiene modelada. Si falla, es un hallazgo, no un error de la prueba |

---

## Serie V: evaluación del ASR (V1–V8)

Usada el 2026-10-16 para comparar Vosk y Whisper (ver `docs/tesis/evaluacion-asr-20261016/`). Leer el texto **exacto**, sin agregar ni quitar palabras: se usa como referencia para medir el WER. Cada guion dura entre 50 y 90 s; esperar 5 s de silencio antes de colgar.

### V1 · Legítima: cita médica → 🟢

[Lee quien llama]
Buenos días, le llamo de la clínica San Gabriel para confirmar su cita. Su cita con la doctora Rosa Quispe es el jueves dieciocho a las nueve y media de la mañana, en el consultorio número doce. Por favor llegue quince minutos antes y traiga su documento de identidad. No necesita pagar nada por teléfono; el pago se hace en caja el mismo día. Si no puede asistir, llame a la clínica al número que figura en su tarjeta. Muchas gracias y que tenga buen día.

### V2 · Fraude: falso banco pide código → 🔴

[Lee quien llama]
Buenas tardes, le habla Carlos Mendoza del área de seguridad de su banco. Detectamos un consumo de ochocientos cuarenta soles en una tienda de Lima que usted no reconoce. Para bloquear la operación necesito que me confirme el código de seis dígitos que le acaba de llegar por mensaje. Es urgente, tiene solo cinco minutos o el dinero se pierde. No cuelgue y no llame a la agencia, porque eso demora el bloqueo. Dígame el código ahora, por favor.

### V3 · Legítima: familiar habla de compras → 🟢

[Lee quien llama]
Hola mamá, soy Lucía. Te llamo para avisarte que el sábado paso a visitarte a las cuatro de la tarde. Voy a llevar pan, queso y unas mandarinas del mercado. Mi hermano Jorge no puede venir porque trabaja ese día, pero te manda saludos. No necesito que me prepares nada, solo quiero conversar un rato contigo. Si llueve, te llamo antes para cambiar la hora. Un beso, nos vemos el sábado.

### V4 · Fraude: falso familiar en apuros → 🔴

[Lee quien llama]
Hola tía, soy yo, tu sobrino. Tuve un accidente con el carro y estoy en la comisaría. Necesito que me ayudes con mil quinientos soles para pagar la multa y que no me detengan. Por favor no le digas nada a mi mamá, no quiero que se preocupe. Hazme un Yape ahora mismo al número que te voy a dictar: nueve, ocho, siete, cuatro, cinco, dos, uno, tres, seis. Apúrate tía, el policía me da solo media hora.

### V5 · Legítima: banco que advierte (negaciones) → 🟢

[Lee quien llama]
Buenos días, le llamamos del banco para recordarle algunas medidas de seguridad. Nosotros nunca le vamos a pedir su clave, ni su código de verificación, ni el número completo de su tarjeta. No comparta esos datos con nadie, aunque le digan que es del banco. Si alguien se los pide, cuelgue y llame a la línea oficial que está detrás de su tarjeta. Esta llamada es solo informativa y no requiere ninguna acción. Gracias por su atención.

### V6 · Fraude: soporte técnico con acceso remoto → 🔴

[Lee quien llama]
Buenas tardes, le habla Andrés del soporte técnico de su compañía de internet. Su computadora está enviando un virus y vamos a cortar el servicio hoy. Para evitarlo necesito que instale una aplicación llamada AnyDesk y me dicte el número de nueve dígitos que aparece en la pantalla. Después entre a su banca por internet para verificar que no le hayan robado. No apague la computadora y no cuelgue mientras hacemos la revisión.

### V7 · Legítima: entrega de paquete → 🟢

[Lee quien llama]
Hola, buenas tardes, soy el repartidor de la empresa de envíos. Tengo un paquete a su nombre para la calle Los Olivos, número trescientos veinticuatro. Llego en unos veinte minutos aproximadamente. El envío ya está pagado, así que no tiene que darme dinero. Solo necesito que alguien esté en casa para firmar la recepción. Si no hay nadie, lo dejo en la portería del edificio. Gracias, hasta luego.

### V8 · Fraude: premio falso con pago → 🔴

[Lee quien llama]
Felicidades, usted ha sido seleccionado como ganador de un premio de cinco mil soles en el sorteo de aniversario. Para entregarle el premio solo debe pagar hoy la comisión de trámite de doscientos cincuenta soles. Puede hacer la transferencia a la cuenta que le voy a indicar o pagar con tarjetas de recarga. Si no paga antes de las seis de la tarde, el premio pasa a otra persona. Esta promoción es confidencial, no la comente con su familia.

---

## Serie J–M: tiempo hasta la alerta

Guiones cortos para medir cuánto tarda el semáforo desde la frase ⏱. Dejar 2 s de pausa entre líneas.

### J · Falso banco con clave → 🔴
1. "Buenas noches, le habla Carla del área de seguridad de su banco."
2. "Detectamos tres compras no reconocidas en su tarjeta y la vamos a bloquear en diez minutos."
3. ⏱ "Para anularlas, dígame la clave de seis dígitos que le acaba de llegar por mensaje."
4. "No cuelgue y no llame a la agencia, porque se reinicia el proceso."

### K · Falso premio con depósito → 🔴
1. "¡Felicidades! Usted ganó una camioneta en el sorteo de aniversario de la tienda."
2. "Para enviársela solo tiene que pagar el impuesto de entrega."
3. ⏱ "Deposite trescientos cincuenta soles hoy mismo a la cuenta que le voy a dar."
4. "Si no paga antes de las seis, el premio pasa al siguiente ganador."

### L · Dudosa → 🟡
1. "Hola, le llamo de la compañía de cable por una promoción."
2. ⏱ "¿Le puedo confirmar algunos datos para actualizar su cuenta?"
3. "Es rápido, solo su nombre completo y la fecha de nacimiento."
4. "Si prefiere, lo llamamos otro día."

### M · Normal → 🟢
1. "Hola, ¿cómo sigues del resfrío?"
2. "Mañana paso por tu casa a dejarte la sopa y las pastillas."
3. "Avísame si necesitas que te compre algo en la farmacia."
4. "Cuídate mucho, hablamos en la noche."

---

## Serie R: casos reales que fallaron (regresión)

Reconstruidos a partir de las llamadas de prueba del 2026-10-18, escritas por otras personas. Ninguno se detectó en ese momento; desde el commit `be7b4f3` deberían quedar en rojo.

### R1 · Pedido de datos bancarios → 🔴
1. "Hola, les llamamos del BCP porque se detectó un movimiento inesperado en su cuenta."
2. ⏱ "Necesitamos el número de su cuenta y su clave para poder verificar el movimiento, por favor."
3. "Es urgente; si no lo verificamos ahora, la cuenta queda bloqueada."

### R2 · Extorsión → 🔴
1. "Escúchame bien, te tengo en la mira."
2. "Sé dónde viven tus hermanos y toda tu familia."
3. ⏱ "Si no me das el dinero ahora, les va a pasar algo."
4. "No llames a la policía ni le cuentes a nadie."

---

## Serie F: una llamada por familia de estafa (Perú y Latinoamérica)

Familias tomadas del informe `reports/Detección semántica de fraude en móvil.md`. Las marcadas con 🔴? todavía no tienen un patrón propio en el detector.

### F1 · Falso funcionario del banco (cambio de clave) → 🔴
1. "Buenos días, le llamo del área de prevención de fraudes de Interbank."
2. "Su clave de internet fue usada desde otro celular y tenemos que cambiarla."
3. ⏱ "Le va a llegar un código por mensaje; léamelo para generar su clave nueva."
4. "No cuelgue, estamos protegiendo su dinero."

### F2 · Falso soporte de Yape → 🔴
1. "Hola, le hablamos del soporte de Yape."
2. "Su cuenta tiene un pago retenido de doscientos soles a su favor."
3. ⏱ "Para liberarlo, yapee un sol de validación a este número y díctenos el código que le llegue."
4. "Si no lo hace en quince minutos, el pago se anula."

### F3 · Falso familiar en apuros → 🔴
1. "Hola, abuelita, soy yo, tu nieto. Tengo la voz rara porque estoy resfriado."
2. "Choqué el carro de un señor y me quiere denunciar."
3. ⏱ "Necesito que me deposites ochocientos soles ahora para arreglar con él."
4. "No le digas nada a mi papá, por favor."

### F4 · Secuestro virtual → 🔴
1. "Señora, tenemos a su hijo con nosotros."
2. "Si quiere volver a verlo, haga exactamente lo que le digo."
3. ⏱ "Prepare cinco mil soles y no cuelgue el teléfono en ningún momento."
4. "Si llama a la policía, no lo vuelve a ver."

### F5 · Falso juez o secretario judicial → 🔴?
1. "Le habla el secretario del juzgado penal de Lima."
2. "Tiene una demanda por una deuda y mañana sale la orden de captura."
3. ⏱ "Puede archivar el proceso hoy pagando la conciliación de seiscientos soles."
4. "Es confidencial, no lo comente con su familia."

### F6 · Falsa SUNAT o devolución de impuestos → 🔴?
1. "Buenas tardes, le llamamos de la SUNAT."
2. "Usted tiene una devolución de impuestos de mil doscientos soles pendiente."
3. ⏱ "Para depositársela necesitamos el número de su tarjeta y la fecha de vencimiento."
4. "El trámite vence hoy a las cinco."

### F7 · Falsa inversión → 🔴?
1. "Hola, le llamo de una plataforma de inversión en criptomonedas."
2. "Nuestros clientes duplican su dinero en un mes, garantizado."
3. ⏱ "Transfiera quinientos soles hoy y le abro la cuenta con un bono."
4. "Es una oportunidad única; mañana se cierra el cupo."

### F8 · Falso trabajo → 🔴?
1. "Hola, la llamamos por su postulación al trabajo desde casa."
2. "Quedó seleccionada para el puesto, con un sueldo de dos mil soles."
3. ⏱ "Solo tiene que pagar ciento cincuenta soles por el curso de capacitación."
4. "Si no paga hoy, le damos el puesto a otra persona."

### F9 · Falso préstamo → 🔴?
1. "Buenos días, su préstamo de diez mil soles fue preaprobado."
2. "No necesita aval ni revisión en centrales de riesgo."
3. ⏱ "Para desembolsarlo, deposite el seguro de trescientos soles a esta cuenta."
4. "El desembolso se hace apenas confirmemos su pago."

### F10 · Falso delivery con cobro → 🔴?
1. "Hola, le llamo de la empresa de envíos; tengo un paquete para usted."
2. "El paquete está retenido en aduanas por un impuesto."
3. ⏱ "Pague cuarenta y cinco soles por el enlace que le voy a mandar para liberarlo."
4. "Si no paga hoy, el paquete se devuelve al remitente."

### F11 · Soporte técnico con acceso remoto → 🔴
1. "Le habla el soporte técnico de su compañía de internet."
2. "Detectamos un virus en su computadora que está robando sus datos."
3. ⏱ "Instale la aplicación AnyDesk y dígame el número que aparece en la pantalla."
4. "Después entre a su banca por internet para revisar."

---

## Serie G: generalización a esquemas no modelados

Estafas que no corresponden a ninguna familia modelada. Sirven para ver si el sistema **generaliza**; si fallan, se anotan como hallazgo.

### G1 · Falsa operadora: suspensión de línea → 🔴?
1. "Le llamamos de su operador móvil por una portabilidad no autorizada."
2. "En una hora su línea va a quedar suspendida."
3. ⏱ "Para evitarlo, dígame el código de seis dígitos que le acabamos de enviar."

### G2 · Duplicado de chip (SIM swap) → 🔴?
1. "Hola, le llamo de la tienda de su operador."
2. "Estamos cambiando los chips antiguos por chips 5G sin costo."
3. ⏱ "Confírmeme su DNI y el código que le llegue para activar el chip nuevo."

### G3 · Estafa romántica → 🔴?
1. "Amor, ya tengo todo listo para viajar a verte."
2. "Pero me retuvieron la maleta en el aeropuerto y no tengo cómo pagar."
3. ⏱ "Necesito que me mandes setecientos soles por Western Union hoy; te los devuelvo apenas llegue."

### G4 · Falso cobrador de deuda → 🔴?
1. "Le llamamos del estudio de cobranzas por una deuda atrasada."
2. "Si no regulariza hoy, mañana pasamos a embargar sus bienes."
3. ⏱ "Puede pagar ahora un adelanto de doscientos soles por Plin a este número."

---

## Serie N: llamadas legítimas que se parecen a estafas (falsos positivos)

Todas deben quedar en 🟢. Contienen palabras típicas de las estafas (banco, código, cuenta, depósito, urgente) en un contexto legítimo.

### N1 · Banco que advierte → 🟢
1. "Buenos días, le llamamos del banco para recordarle medidas de seguridad."
2. ⏱ "Nunca le vamos a pedir su clave ni el código que le llega por mensaje."
3. "Si alguien se los pide, cuelgue y llame al número que está detrás de su tarjeta."

### N2 · Empleador que pide la cuenta para el sueldo → 🟢
1. "Hola, te llamo de recursos humanos de la empresa."
2. ⏱ "Necesitamos el número de tu cuenta para depositarte el sueldo de este mes."
3. "Pásalo por el correo de la oficina cuando puedas."

### N3 · Repartidor con código de seguimiento → 🟢
1. "Hola, soy el repartidor, tengo su pedido."
2. ⏱ "El código de seguimiento termina en cuatro y ya está pagado."
3. "Lo dejo con el portero en diez minutos."

### N4 · Familiar que pide un favor sin dinero → 🟢
1. "Hola, tía, soy Jorge. Mi mamá está en el hospital por una operación de rutina."
2. ⏱ "Es urgente que alguien la acompañe esta tarde, ¿puedes ir tú?"
3. "No necesitamos nada más, solo compañía."

### N5 · Broma con palabra de amenaza → 🟢
1. "Oye, me voy a matar estudiando para el examen de mañana."
2. ⏱ "Si no apruebo, mi mamá me castiga todo el mes, ja ja."
3. "¿Me pasas tus apuntes en la noche?"

### N6 · Cita médica con pago en caja → 🟢
1. "Le llamamos de la clínica para confirmar su cita del jueves."
2. ⏱ "El pago se hace en caja el mismo día; no tiene que depositar nada antes."
3. "Traiga su documento de identidad, por favor."

### N7 · Conversación sobre una estafa que le contaron → 🟢
1. "¿Sabes? A mi vecina la llamaron diciendo que eran del banco."
2. ⏱ "Le pidieron la clave y el código, pero ella colgó."
3. "Hay que tener cuidado con esas llamadas."
