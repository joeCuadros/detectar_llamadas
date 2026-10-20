package com.app.dectectarllamadas.context.fraud

/** Interpretable fraud-relevant concepts observed in a fragment. Not a fraud verdict by themselves. */
internal enum class FraudConcept {
    AUTHORITY, CREDENTIAL, REQUEST, URGENCY, THREAT_CONSEQUENCE, SECRECY_ISOLATION,
    MONEY_MOVE, REMOTE_ACCESS, PRETEXT, FAMILY_EMERGENCY, HARM_THREAT
}

/** Local modifiers that dampen or qualify nearby cues; never call-global. */
internal enum class FraudMarker { PROTECTIVE, REPORTED, BENIGN_OBJECT, SELF_MAINTENANCE }

internal data class PatternToken(val stem: String, val prefix: Boolean) {
    val fold: String = FraudTextNormalizer.phoneticFold(stem)
}

/**
 * Normalized multi-token pattern. Function words written in the middle of a pattern are optional:
 * [gaps] holds how many arbitrary tokens may be skipped before each token (index 0 unused).
 */
internal data class LexiconPattern(val source: String, val tokens: List<PatternToken>, val gaps: List<Int>,
    val weight: Double, val fuzzy: Boolean, val excludeSuffixes: List<String> = emptyList())

internal class FraudConceptLexicon(
    val concepts: Map<FraudConcept, List<LexiconPattern>>,
    val markers: Map<FraudMarker, List<LexiconPattern>>
) {
    companion object {
        /** Tokens that may be skipped between pattern tokens and that never count as content. */
        val FUNCTION_WORDS = setOf("de", "del", "la", "el", "los", "las", "lo", "le", "les", "me", "te", "se", "nos",
            "su", "sus", "tu", "tus", "mi", "mis", "un", "una", "unos", "unas", "a", "al", "en", "que", "por", "para",
            "y", "o", "con", "ese", "esa", "este", "esta", "usted")

        /** Real words that must never be fuzzily turned into a cue. */
        val FUZZY_BLOCKLIST = setOf("clase", "clases", "llave", "llaves", "clavo", "calle", "blanco", "blanca", "duda",
            "dudas", "cuento", "mucha", "mucho", "nombre", "hombre", "cobre", "cabra", "pedido", "perdido", "partido",
            "tarjetero", "codo", "cogido", "toque", "tome", "tomen", "barco", "banda", "bando", "suspenso", "clavel", "pasaje", "masaje", "mensaje", "deposito", "seguro", "segura", "invitar",
            "visitar", "insistir", "instante", "estado", "pagina", "hablar", "llamar", "contar", "cantar", "dinero", "dineros")

        val FUZZY_BLOCKLIST_FOLDS: Set<String> by lazy { FUZZY_BLOCKLIST.mapTo(HashSet()) { FraudTextNormalizer.phoneticFold(it) } }

        /** Account/identity data ("numero de cuenta", "DNI"): weaker than a secret credential. */
        const val ACCOUNT_DATA_WEIGHT = 0.6

        val NEGATIONS = setOf("no", "nunca", "jamas", "ni", "tampoco", "ningun", "ninguna", "ninguno")

        private fun compile(source: String, weight: Double, fuzzy: Boolean, exclude: List<String>): LexiconPattern {
            val words = FraudTextNormalizer.normalize(source).split(' ').filter { it.isNotBlank() }
            val tokens = ArrayList<PatternToken>(); val gaps = ArrayList<Int>()
            var pendingOptional = 0
            words.forEachIndexed { i, w ->
                val optional = i > 0 && i < words.size - 1 && w in FUNCTION_WORDS
                if (optional) { pendingOptional++; return@forEachIndexed }
                tokens += PatternToken(w.removeSuffix("*"), w.endsWith("*"))
                gaps += pendingOptional
                pendingOptional = 0
            }
            return LexiconPattern(source, tokens, gaps, weight, fuzzy, exclude)
        }

        private class Builder {
            val list = ArrayList<LexiconPattern>()
            fun add(weight: Double, vararg entries: String, fuzzy: Boolean = true, exclude: List<String> = emptyList()) {
                entries.forEach { list += compile(it, weight, fuzzy, exclude) }
            }
        }

        private fun build(block: Builder.() -> Unit) = Builder().apply(block).list

        // Inbound / past / reported verb endings: "depositado", "depositaremos", "yapeara" are not a current move.
        // "depositarte/transferirle": money sent TO the listener (salary, refund), not a move asked of them.
        private val MONEY_EXCLUDE = listOf("ado", "ada", "ados", "adas", "ido", "ida", "remos", "ramos", "ara", "aran",
            "iera", "ieran", "aba", "aban", "aste", "io", "amos", "imos", "arte", "arle", "arles", "irte", "irle", "irles")

        val DEFAULT: FraudConceptLexicon by lazy {
            val c = LinkedHashMap<FraudConcept, List<LexiconPattern>>()
            c[FraudConcept.AUTHORITY] = build {
                add(1.0, "banco", "bancos", "entidad financiera", "entidad bancaria", "bcp", "banco de credito", "interbank", "bbva",
                    "banco continental", "scotiabank", "scotia", "banco de la nacion", "banbif", "pichincha", "mibanco", "caja arequipa",
                    "caja huancayo", "caja piura", "caja municipal", "caja trujillo", "caja cusco", "caja sullana", "financiera",
                    "visa", "mastercard", "american express", "diners", "movistar", "de claro", "claro peru", "entel", "bitel", "telefonica",
                    "soporte tecnico", "servicio tecnico", "servicio al cliente", "atencion al cliente", "area de seguridad",
                    "area de fraudes", "prevencion de fraudes", "departamento de fraudes", "central de seguridad",
                    "departamento de seguridad", "banca digital", "banca por internet", "asesor*", "ejecutivo", "ejecutiva",
                    "funcionario", "policia", "policia nacional", "capitan", "coronel", "comandante", "fiscal", "fiscalia",
                    "juzgado", "juez", "poder judicial", "sunat", "reniec", "sbs", "superintendencia", "indecopi", "essalud",
                    "ministerio", "migraciones", "microsoft", "google", "mercado libre", "saga falabella", "ripley", "plaza vea",
                    "soporte", "area de tarjetas", "portabilidad", "inversiones")
                // ASR renderings of bank acronyms ("BCP" -> "VCP"/"be ce pe"); short tokens are never fuzzy.
                add(1.0, "vcp", "bsp", "be ce pe", "ve ce pe", "bbv", "bebeva", fuzzy = false)
                add(0.6, "le llamamos de", "le llamo de", "le llamo del", "le habla", "le hablamos", "le saluda", "le llama",
                    "somos de", "somos del", "soy de", "soy del", "le hablo de", "le escribimos de", "le contactamos", "de parte de",
                    "le hablo desde", "le llamo desde", "le atiende", "le contacta", "le contacto desde", "represento",
                    "soy agente", "soy representante", "soy responsable", "soy encargado", "llamo como", "soy supervisor",
                    "les llamamos de", "les llamamos del", "lo llamamos de", "lo llamamos del", "la llamamos de",
                    "la llamamos del", "te llamamos de", "te llamamos del", "te llamo de", "te llamo del",
                    "le estamos llamando de", "le estamos llamando del", fuzzy = false)
            }
            c[FraudConcept.CREDENTIAL] = build {
                add(1.0, "contrasena", "contrasenas", "password", "clave secreta", "clave de internet", "clave sol", "clave dinamica",
                    "clave token", "codigo de verificacion", "codigo de seguridad", "codigo de validacion", "codigo sms",
                    "codigo de acceso", "codigo otp", "otp", "cvv", "cvc", "cvv2", "numero de tarjeta", "numeros de tarjeta",
                    "digitos de tarjeta", "fecha de vencimiento", "fecha de caducidad", "numeros de atras", "codigo de atras",
                    "usuario y clave", "usuario y contrasena", "palabra clave", "token", "pin", "clave", "claves",
                    "frase de recuperacion", "codigo que le lleg*", "codigo que te lleg*", "numero que le lleg*", "numero que le aparece",
                    "numero que te aparece", "numero que aparece", "numeros que le lleg*")
                add(0.8, "codigo", "codigos", "digitos", "seis numeros", "cuatro numeros", "tres numeros", fuzzy = true)
                // Account/identity data: only a credential harvest with supporting fraud context (see CallRiskAccumulator).
                add(ACCOUNT_DATA_WEIGHT, "numero de cuenta", "numeros de cuenta", "numero de cuentas", "numero de su cuenta",
                    "datos de su cuenta", "datos bancarios", "datos de su tarjeta", "numero de dni", "su dni",
                    "numero de documento", fuzzy = false)
            }
            c[FraudConcept.REQUEST] = build {
                add(1.0, "dime", "digame", "dimelo", "digamelo", "dame", "deme", "damelo", "demelo", "pasame", "paseme", "pasamelo",
                    "pasemelo", "dictame", "dicteme", "dicte", "dicta", "dictamelo", "dictemelo", "dictarme", "leame", "leeme",
                    "lea", "leamelo", "confirmame", "confirmeme", "confirme", "confirmemelo", "confirmamelo", "repitame", "repita",
                    "repiteme", "repitamelo", "indiqueme", "indicame", "indique", "proporcioneme", "proporcione", "proporcioname",
                    "compartame", "comparteme", "comparta", "compartamelo", "enviame", "envieme", "envie", "mandame", "mandeme",
                    "mande", "mandes", "escribame", "escribeme", "escriba", "facilitame", "faciliteme", "brindeme", "brindame",
                    "otorgueme", "remiteme", "remitame", "comunicame", "comuniqueme", "digite", "marque", "diga", "decirme",
                    "necesito que", "necesito su", "necesito tu", "necesito el", "necesito la", "necesito los", "necesito las",
                    "necesitamos que", "necesitamos su", "necesitamos el", "necesitamos la", "necesitamos los",
                    "tiene que", "tienes que", "tendra que", "va a tener que", "hay que",
                    "me puede", "me puedes", "me podria", "me podrias", "nos puede", "nos podria", "me lo puede", "me lo puedes",
                    "hagame el favor", "hazme el favor", "me va a dar", "me va a dictar", "me va a confirmar", "me va a pasar",
                    "me va a decir", "me va a leer", "me va a indicar", "me vas a dar", "me vas a pasar", "me da", "me das",
                    "deposite", "depositeme", "depositame", "depositale", "depositele", "transfiera", "transfierame", "transfiereme",
                    "transfiere", "yapee", "yapeame", "yapeeme", "yapeale", "yapea", "pliname", "plinea", "devuelvamelo",
                    "devuelvame", "devuelveme", "devuelvemelo", "pague", "paguelo", "abone", "haga", "hagalo", "hazlo",
                    "instale", "instala", "descargue", "descarga", "abra", "abralo", "ingrese", "ingresa", "acceda",
                    "mueva", "envielo", "mandelo", "recargue", "invierta", "realiza", "realice", "autoriza", "autorice",
                    "concedeme", "concedame", "habilita", "habilite", "deposita", "permiteme", "permitame",
                    "puedes pasar", "puede pasar", "puede pasarme", "puedes pasarme", "puede dar", "puedes dar",
                    "puede dictar", "puedes dictar", "puede decir", "puedes decir", "puede confirmar", "puede leer",
                    "dictes", "me dictes", "que dictes", "que me dictes", "dictar", "me envies", "que me envies", "enviarme",
                    "debes enviarme", "debe enviarme", "me lo envias", "me lo envie", fuzzy = false)
                add(0.7, "cual es su", "cual es tu", "cual es el", "debe", "debes", "deberia", "me lo dicta", fuzzy = false)
                // Conditional demands: "si no deposita(s) ... tendra problemas".
                add(0.8, "si no deposit*", "si no transfier*", "si no transfir*", "si no paga*", "si no pague*", "si no yape*",
                    "si no me da*", "si no me dice*", "si no me pasa*", "si no me confirma*", "si no me dicta*", "si no instala*",
                    "si no abona*", "si no envia*", "si no manda*", "si no me lo envia*", "si no me lo da*", fuzzy = false)
            }
            c[FraudConcept.URGENCY] = build {
                add(1.0, "urgente", "urgencia", "urgentemente", "inmediato", "inmediatamente", "de inmediato", "ahora mismo",
                    "ahorita", "en este momento", "en este instante", "rapido", "rapidito", "apurese", "apurate", "apure",
                    "lo antes posible", "cuanto antes", "proximos minutos", "en cinco minutos", "en una hora", "en diez minutos",
                    "hoy mismo", "ya mismo", "vence hoy", "se vence", "se vence en", "ultimo dia", "ultima oportunidad",
                    "oportunidad unica", "no hay tiempo", "solo tiene", "antes de las", "antes de que", "plazo", "poco tiempo",
                    "en breve", "finaliza pronto", "termina pronto", "se cerrara pronto", "antes del cierre", "hoy termina",
                    "esta oportunidad", "si tardas", "si se demora", "en los proximos", "en las proximas", "las proximas", "los proximos")
                add(0.5, "minutos", "vence", "hoy", fuzzy = false)
            }
            c[FraudConcept.THREAT_CONSEQUENCE] = build {
                add(1.0, "bloque*", "suspend*", "suspension", "dado de baja", "dar de baja", "cargo no reconocido", "cargo extrano",
                    "cobro duplicado", "deuda", "deudas", "multa", "multas", "embarg*", "detenid*", "orden de captura", "denuncia",
                    "demanda", "proceso judicial", "lavado de activos", "compra no reconocida", "movimiento sospechoso",
                    "movimientos sospechosos", "operacion sospechosa", "actividad sospechosa", "sospechos*", "hacke*", "jacke*",
                    "clonad*", "robando", "robar", "robo", "virus", "en riesgo", "corre peligro", "peligro", "perder su dinero",
                    "perder su cuenta", "intento de acceso", "acceso no autorizado", "otro dispositivo", "eliminada", "eliminado",
                    "vas a tener problemas", "sabemos donde vives", "evitar el corte", "anular su",
                    "capturar", "carcel", "problema con su cuenta", "cargo no autorizado", "cargo indebido", "se cancelara",
                    "se perdera", "quedara detenido", "quedara pendiente", "se cerrara", "perderas", "perdera", "perderan",
                    "perder el acceso", "perderas el acceso", "perdera el acceso", "perder tu cuenta", "perder el acceso a",
                    "movimiento inesperado", "movimiento extrano", "movimientos inusuales", "movimiento inusual",
                    "consumo no reconocido")
                add(0.6, "pierde", "se pierde", "perder", "denuncia", "demanda", fuzzy = false)
                add(0.5, "problema", "cargo", "cargos", "cobro", "intereses", fuzzy = false)
            }
            c[FraudConcept.SECRECY_ISOLATION] = build {
                add(1.0, "no cuelgue", "no cuelgues", "no corte", "no cortes", "mantengase en linea", "mantengase en la linea",
                    "quedese en linea", "no le diga a nadie", "no le digas a nadie", "no le cuente a nadie", "no le cuentes a nadie",
                    "no le digas nada", "no le diga nada", "no comente", "no comentes", "no se lo comente", "no avises", "no avise",
                    "confidencial", "secreto", "entre nosotros", "no llame al banco", "no llames al banco", "no llame a la policia",
                    "no llames a la policia", "no vaya al banco", "no acuda", "no le cuente", "no le cuentes", "no le digas",
                    "no le diga", "no hable con", "no hables con", "no se lo diga", "no se lo digas", "guarda reserva",
                    "guarde reserva", "no consultes", "no consulte", "no informes", "no informe", "no menciones", "no mencione",
                    "que esto no salga", "en secreto", "no se lo cuentes", "no se lo cuente", "ni consulte", "ni consultes",
                    "ni comente", "ni comentes", "no cierres", "no cierre", "no cierre la llamada", "no cierres la llamada",
                    "no colgar", "no me cuelgue", "no me cuelgues", fuzzy = false)
                add(0.6, "con nadie", fuzzy = false)
                add(0.6, "a nadie", fuzzy = false)
            }
            c[FraudConcept.MONEY_MOVE] = build {
                // "transfiera(n)" is a current imperative; listed explicitly because the "iera(n)" exclusion would drop it.
                add(1.0, "transfer*", "transfier*", "transfir*", "transfiera", "transfieran", "deposit*", "yape", "yapea*",
                    "yapee*", "yapeo", "yapear", "yapeale",
                    "plin", "pliname", "plinea*", "giro", "girar", "western union", "cuenta segura", "cuenta de resguardo",
                    "cuenta de seguridad", "cuenta puente", "tarjeta de regalo", "gift card", "recarga", "recargar", "recargue",
                    "mover su dinero", "mover sus ahorros", "envie dinero", "mande dinero", "mandes dinero", "enviar dinero",
                    "mandar dinero", "mandes plata", "mande plata", "devolver el dinero", "devuelvamelo", "devuelvame", "fondos",
                    exclude = MONEY_EXCLUDE)
                add(0.8, "invertir", "invierta", "inversion", "criptomonedas", fuzzy = false)
                add(0.5, "pagar", "pague", "pagues", "paga", "pago", "pagos", "pagarlo", "paguelo", "abonar", "abone", "abono",
                    "dinero", "plata", "monto", "cuota", "comision", "garantia", "tasa", "saldo", "efectivo", "importe", fuzzy = false)
            }
            c[FraudConcept.REMOTE_ACCESS] = build {
                add(1.0, "anydesk", "any desk", "teamviewer", "team viewer", "quicksupport", "rustdesk", "instal*", "descarg*",
                    "aplicacion de soporte", "app de soporte", "enlace", "link", "compartir pantalla", "comparta la pantalla",
                    "compartame la pantalla", "comparteme la pantalla", "acceso remoto", "control remoto", "conexion remota",
                    "conectarme", "me conecto", "conectarnos", "abra el link", "abralo", "ingrese al link", "manejar el dispositivo",
                    "manejar su equipo", "manejar tu equipo", "controlar su celular", "controlar tu celular", "controlar el equipo",
                    exclude = listOf("ado", "ada"))
                add(0.5, "aplicacion", "app", "pantalla", "programa", fuzzy = false)
            }
            c[FraudConcept.PRETEXT] = build {
                add(1.0, "verificar su identidad", "validar su identidad", "validar la identidad", "validar sus datos",
                    "verificar sus datos", "actualizar sus datos", "actualizar datos", "confirmar su identidad", "confirmar que es usted",
                    "desbloque*", "reactivar", "reembolso", "anularlo", "anularla", "anular la compra", "anular la operacion",
                    "cancelar el cargo", "revertir", "revertirla", "premio", "sorteo", "ganador", "ganadora", "felicitaciones",
                    "proteger su dinero", "por su seguridad", "proteger su cuenta", "prestamo aprobado", "credito aprobado",
                    "preaprobado", "desembols*", "aumento de linea", "por error", "equivocacion", "seleccionad*", "resguardar",
                    "archivarla", "evitar el embargo", "evitar la suspension", "proteger sus ahorros", "actualizar su informacion")
                add(0.6, "validar", "verificar", "validacion", "verificacion", "devolucion", "anular", "gano", "felicidades",
                    "aprobado", "beneficio", "bono", "oferta", "procedimiento", "garantia", "archivar", "evitar", fuzzy = false)
            }
            c[FraudConcept.FAMILY_EMERGENCY] = build {
                add(1.0, "accidente", "hospital", "emergencia", "soy yo tu", "adivina quien", "sabes quien te habla", "estoy en problemas",
                    "problema grave", "me meti en un problema", "me meti en problemas", "me detuvieron", "comisaria", "operarla",
                    "operarlo", "cirugia", "secuestr*", "tenemos a tu", "tenemos a su", "atropell*")
                add(0.6, "tu hijo", "su hijo", "tu hija", "su hija", "tu nieto", "tu nieta", "tu sobrino", "tu sobrina", "soy yo",
                    "tu esposo", "tu esposa", fuzzy = false)
            }
            // Violent or extortion threats. Never fuzzy: "pagar algo" must not become "pasar algo", "lastima" not "lastimar".
            // Kidnapping cues stay in FAMILY_EMERGENCY too, so the family-emergency pattern keeps working.
            c[FraudConcept.HARM_THREAT] = build {
                add(1.0, "en la mira", "tengo en la mira", "lo tengo en la mira", "te tenemos vigilad*", "lo tenemos vigilad*",
                    "te estoy vigilando", "lo estamos vigilando", "te estamos vigilando", "sabemos donde vive*",
                    "sabemos donde estudia*", "sabemos donde trabaja*", "le va a pasar algo", "te va a pasar algo",
                    "les va a pasar algo", "vamos a matar*", "te voy a matar", "lo voy a matar", "te vamos a matar",
                    "lo vamos a matar", "la vamos a matar", "los vamos a matar", "hacerle dano", "hacerte dano",
                    "no lo vuelves a ver", "no la vuelves a ver", "no lo vuelve a ver", "no la vuelve a ver", "secuestr*",
                    "tenemos a tu hijo", "tenemos a tu hija", "tenemos a tus hijos", "tenemos a tu esposo", "tenemos a tu esposa",
                    "tenemos a tu nieto", "tenemos a tu nieta", "tenemos a tu familia", "tenemos a tu hermano",
                    "tenemos a tu hermana", "tenemos a tu mama", "tenemos a tu papa", "pagar el rescate", "pague el rescate",
                    "paga el rescate", "plata o plomo", fuzzy = false)
                // Ambiguous alone ("me voy a matar estudiando", "equipo de rescate"): context only.
                add(0.6, "matar*", "lastimar*", "rescate", "cupo", "plata o", "pagas o", "a tu familia", "a tus hijos",
                    "a tus hermanos", "a tu hijo", "a tu hija", "a su familia", "a sus hijos", fuzzy = false)
            }
            val m = LinkedHashMap<FraudMarker, List<LexiconPattern>>()
            m[FraudMarker.PROTECTIVE] = build {
                add(1.0, "nunca", "jamas", "tampoco", "no compartas", "no comparta", "no compartir", "no des", "no le des",
                    "no se la des", "no entregues", "no entregue", "no proporciones", "el banco nunca",
                    "nunca le pediremos", "te recomiendo", "le recomiendo", "le recomendamos", "te aconsejo", "le aconsejo",
                    "mi consejo", "ten cuidado", "tenga cuidado", "tengas cuidado", "cuidado con", "si alguien te", "si alguien le",
                    "si te piden", "si le piden", "si te llaman", "si le llaman", "si recibe", "si recibes", "si te dicen",
                    "si le dicen", "cuelga y llama", "cuelgue y llame", "numero oficial", "app oficial", "aplicacion oficial",
                    "pagina oficial", "canal oficial", "web oficial", "central oficial", "no te voy a pedir", "no le voy a pedir",
                    "no le pedimos", "no te pedimos", "no le solicitamos", "no le solicito", "no te solicito", "no solicitamos",
                    "no necesitamos", "no necesito", "nunca solicita", "nunca pide", "no pide", "no instales", "no instale",
                    "no deposites", "no deposite", "no transfieras", "no transfiera", "es estafa", "son estafadores",
                    "recuerde que", "recuerda que", "no te asustes", "no se asuste", "acerquese", "acercarse a",
                    "detras de su tarjeta", "detras de tu tarjeta", "llame usted", "llama tu", fuzzy = false)
            }
            m[FraudMarker.REPORTED] = build {
                add(1.0, "me llamaron", "la llamaron", "lo llamaron", "le llamaron", "les llamaron", "nos llamaron", "me dijeron",
                    "le dijeron", "les dijeron", "nos dijeron", "dijeron", "dijo", "me pidieron", "le pidieron", "les pidieron",
                    "pidieron", "me escribieron", "le escribieron", "diciendo", "decian", "decia", "dicen", "contaron", "me conto",
                    "le paso", "escuche", "lei", "en las noticias", "en la tele", "en el noticiero", "salio en", "estafadores",
                    "estafador", "estafaron", "estafa", "a mi tia", "a mi tio", "a mi vecino", "a mi vecina", "a mi mama",
                    "a mi papa", "a mi abuela", "a mi abuelo", "a un amigo", "a una amiga", "habia", "hacian pasar",
                    "haciendose pasar", "me paso", "una vez", "piden", "llaman haciendose", "relatando", "relato", "me dijo", "le dijo", fuzzy = false)
            }
            m[FraudMarker.BENIGN_OBJECT] = build {
                add(1.0, "postal", "seguimiento", "rastreo", "pedido", "reserva", "descuento", "promocion", "cupon", "producto",
                    "barras", "aula", "curso", "alumno", "wifi", "wi fi", "router", "modem", "netflix", "spotify", "disney", "hbo",
                    "entrega", "departamento", "casillero", "candado", "puerta", "colegio", "tele", "television", "televisor",
                    "smart tv", "consola", "videojuego", "streaming", fuzzy = true)
            }
            m[FraudMarker.SELF_MAINTENANCE] = build {
                add(1.0, "cambiar", "cambia", "cambie", "cambies", "cambio", "restablec*", "resete*", "reinici*", "recuper*", "olvid*",
                    "crear", "crea", "cree", "nueva", "nuevo", fuzzy = false)
            }
            FraudConceptLexicon(c, m)
        }
    }
}
