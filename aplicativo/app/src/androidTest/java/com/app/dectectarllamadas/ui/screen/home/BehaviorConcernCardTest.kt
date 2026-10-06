package com.app.dectectarllamadas.ui.screen.home

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.junit.Rule
import org.junit.Test

/** Synthetic rendering/retraction only; not a live call or alert latency test. */
class BehaviorConcernCardTest {
    @get:Rule val compose=createComposeRule()
    @Test fun provisionalWarningRendersAndCorrectionRemovesBanner() {
        val warnings=mutableStateOf(listOf(HomeBehaviorWarning("Presión observada","No verifiques",true)))
        compose.setContent { MaterialTheme { BehaviorConcernCard(warnings.value) } }
        compose.onNodeWithText("Precaución: indicios de conducta riesgosa").assertIsDisplayed()
        compose.onNodeWithText("Resultado experimental; no confirma fraude").assertIsDisplayed()
        compose.onNodeWithText("Provisional: puede cambiar al revisarse la transcripción").assertIsDisplayed()
        compose.runOnIdle { warnings.value=emptyList() }
        compose.onNodeWithText("Precaución: indicios de conducta riesgosa").assertDoesNotExist()
    }
    @Test fun finalReplacementRemovesProvisionalMarker() {
        val warnings=mutableStateOf(listOf(HomeBehaviorWarning("Petición observada","Detalle",true)))
        compose.setContent { MaterialTheme { BehaviorConcernCard(warnings.value) } }
        compose.runOnIdle { warnings.value=listOf(HomeBehaviorWarning("Petición final","Detalle",false)) }
        compose.onNodeWithText("Petición final").assertIsDisplayed()
        compose.onNodeWithText("Petición observada").assertDoesNotExist()
        compose.onNodeWithText("Provisional: puede cambiar al revisarse la transcripción").assertDoesNotExist()
    }
}
