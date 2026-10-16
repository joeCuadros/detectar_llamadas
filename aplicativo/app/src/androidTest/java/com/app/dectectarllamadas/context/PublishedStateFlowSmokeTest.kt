package com.app.dectectarllamadas.context

import android.os.Bundle
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import com.app.dectectarllamadas.context.fraud.FraudPublication
import com.app.dectectarllamadas.context.fraud.FraudPublishedState
import com.app.dectectarllamadas.context.fraud.FraudTrafficLight
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/** Synthetic idle publication -> Main collector, NOT Compose drawing or ASR/live call latency. */
@RunWith(AndroidJUnit4::class)
class PublishedStateFlowSmokeTest {
    @Test fun syntheticPublicationReachesDispatchedMainWithoutPolling() {
        val owner=Any()
        FraudPublishedState.claim(owner)
        val subscribed=CountDownLatch(1)
        val received=CountDownLatch(1)
        val sentNs=AtomicLong(0)
        val deliveredNs=AtomicLong(0)
        val expected=FraudPublication(1,trafficLight=FraudTrafficLight.RED)
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main)
        try {
            scope.launch {
                FraudPublishedState.updates.collect { publication ->
                    subscribed.countDown()
                    if(publication==expected) {
                        deliveredNs.set(SystemClock.elapsedRealtimeNanos())
                        received.countDown()
                    }
                }
            }
            assertTrue("Main collector subscribed",subscribed.await(10,TimeUnit.SECONDS))
            sentNs.set(SystemClock.elapsedRealtimeNanos())
            assertTrue(FraudPublishedState.reserve(owner,1))
            FraudPublishedState.publish(owner,expected)
            assertTrue("Published snapshot delivered without polling",received.await(10,TimeUnit.SECONDS))
            assertEquals(expected,FraudPublishedState.value)
            val elapsedNs=deliveredNs.get()-sentNs.get()
            assertTrue(elapsedNs>=0)
            InstrumentationRegistry.getInstrumentation().sendStatus(0,Bundle().apply {
                putString("publication_scope","synthetic_idle_publish_to_dispatched_main_collector")
                putString("publication_delivery_ms",(elapsedNs/1_000_000.0).toString())
                putString("publication_compose_render_measured","false")
                putString("publication_live_asr_latency_measured","false")
            })
        } finally {
            scope.cancel()
            FraudPublishedState.close(owner,2,0)
        }
    }
}
