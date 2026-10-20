package com.app.dectectarllamadas.alert

import com.app.dectectarllamadas.context.fraud.FraudPattern

/** Plain-Spanish wording for each matched fraud pattern. Never claims certainty. */
internal object FraudPatternCopy {
    /** Third person, for the family member: what is happening to the protected person. */
    fun familyExplanation(pattern: FraudPattern): String = when (pattern) {
        FraudPattern.REMOTE_ACCESS_PRESSURE -> "le están pidiendo instalar una aplicación para controlar su celular"
        FraudPattern.CREDENTIAL_HARVEST -> "le están pidiendo claves o códigos"
        FraudPattern.PAYMENT_PRESSURE -> "le presionan para transferir o depositar dinero"
        FraudPattern.FAMILY_EMERGENCY_MONEY -> "alguien dice ser un familiar en emergencia y pide dinero"
        FraudPattern.IMPERSONATION_PRESSURE -> "alguien dice ser de un banco, empresa o autoridad y le presiona por sus datos o su dinero"
        FraudPattern.SENSITIVE_DATA_PRESSURE -> "le presionan para que entregue datos privados, como claves o códigos"
        FraudPattern.COERCIVE_REQUEST -> "le exigen algo con un plazo y con amenazas"
        FraudPattern.EXTORTION_THREAT -> "le amenazan con hacerle daño o dañar a su familia (posible extorsión)"
    }

    /** Short label for the call history timeline. */
    fun shortLabel(pattern: FraudPattern): String = when (pattern) {
        FraudPattern.REMOTE_ACCESS_PRESSURE -> "presión para acceso remoto"
        FraudPattern.CREDENTIAL_HARVEST -> "piden claves o códigos"
        FraudPattern.PAYMENT_PRESSURE -> "presión para transferir dinero"
        FraudPattern.FAMILY_EMERGENCY_MONEY -> "supuesta emergencia familiar pide dinero"
        FraudPattern.IMPERSONATION_PRESSURE -> "dice ser una entidad y presiona"
        FraudPattern.SENSITIVE_DATA_PRESSURE -> "presión por datos privados"
        FraudPattern.COERCIVE_REQUEST -> "exigencia con plazo y amenaza"
        FraudPattern.EXTORTION_THREAT -> "amenaza o extorsión"
    }

    fun parse(name: String): FraudPattern? = FraudPattern.entries.firstOrNull { it.name == name }
}
