package com.app.dectectarllamadas.ui.screen.home

import com.app.dectectarllamadas.context.fraud.FraudTrafficLight
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeFraudLightTest {
    @Test fun defaultStateIsGreen() = assertEquals(HomeFraudLight.GREEN, HomeState().fraudLight)

    @Test fun mapsDetectorTrafficLight() {
        assertEquals(HomeFraudLight.GREEN, HomeFraudLight.from(FraudTrafficLight.GREEN))
        assertEquals(HomeFraudLight.YELLOW, HomeFraudLight.from(FraudTrafficLight.YELLOW))
        assertEquals(HomeFraudLight.RED, HomeFraudLight.from(FraudTrafficLight.RED))
    }

    @Test fun observationsReplaceTheLight() {
        val red = HomeState().withExtractorObservations("s", emptyList(), HomeFraudLight.RED)
        assertEquals(HomeFraudLight.RED, red.fraudLight)
        assertEquals(HomeFraudLight.GREEN, red.withExtractorObservations("s", emptyList(), HomeFraudLight.GREEN).fraudLight)
    }
}
