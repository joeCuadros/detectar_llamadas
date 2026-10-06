package com.app.dectectarllamadas.context.semantic

import com.app.dectectarllamadas.asr.MelSession
import com.app.dectectarllamadas.context.ContextEvent
import com.app.dectectarllamadas.context.ContextSnapshot
import org.junit.Assert.*
import org.junit.Test
import java.util.Collections
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.Executors

/** Reproduces scheduling starvation only, not a claim of model fraud accuracy. */
class SemanticAppendStarvationTest {
    @Test fun continuousAppendCanSuppressEveryCompletedHypothesisUntilPause() {
        val session=MelSession(1,1)
        fun growing(count:Int)=ContextSnapshot(session,1,(0 until count).map { index ->
            ContextEvent.Revision(session,1,index*100L,(index+1)*100L,"fragment $index ",false,"fixture",index+1L,index+1L) })
        val started=LinkedBlockingQueue<Int>(); val completed=LinkedBlockingQueue<Int>(); val release=Semaphore(0)
        val events=Collections.synchronizedList(mutableListOf<SemanticPublication>())
        val owner=Executors.newSingleThreadExecutor()
        val coordinator=SemanticInferenceCoordinator(SemanticScorer { input ->
            val size=input.components.single().segments.size
            started.put(size); release.acquire()
            completed.put(size)
            SemanticModelResult(SemanticStatus.AVAILABLE,model=SemanticModelIdentity("blocked-fixture-only","1"),
                windowHypothesis=SemanticWindowHypothesis(CompactSemanticCategory.RISKY_CURRENT,
                    SemanticWindowBinding.bind(input)!!.requestKey))
        },{events.add(it)},executor=owner,shutdownExecutorOnClose=false)
        try {
            coordinator.submit(growing(1)); assertEquals(1,started.poll(2,TimeUnit.SECONDS))
            coordinator.submit(growing(2)); coordinator.submit(growing(3)); release.release()
            assertEquals(1,completed.poll(2,TimeUnit.SECONDS)); assertEquals(3,started.poll(2,TimeUnit.SECONDS))
            coordinator.submit(growing(4)); coordinator.submit(growing(5)); release.release()
            assertEquals(3,completed.poll(2,TimeUnit.SECONDS)); assertEquals(5,started.poll(2,TimeUnit.SECONDS))
            coordinator.submit(growing(6)); release.release()
            assertEquals(5,completed.poll(2,TimeUnit.SECONDS)); assertEquals(6,started.poll(2,TimeUnit.SECONDS))
            // Three AVAILABLE results were computed for exact valid append-only source windows.
            // All three are suppressed because a newer appended input exists on completion.
            assertEquals(0,events.count{it.result.status==SemanticStatus.AVAILABLE})
            assertEquals(6,events.count{it.result.status==SemanticStatus.PENDING})
            assertNull(coordinator.publication!!.result.windowHypothesis)
            // Dedicated HISTORICAL channel rescues all three without changing CURRENT.
            assertEquals(listOf(1,3,5),coordinator.historical.map{it.input.components.single().segments.size})
            coordinator.close(); release.release()
            assertTrue(coordinator.historical.isEmpty())
            assertEquals(6,completed.poll(2,TimeUnit.SECONDS))
            assertEquals(SemanticStatus.CLOSED,events.last().result.status)
        } finally {
            coordinator.close(); release.release(8); owner.shutdown(); assertTrue(owner.awaitTermination(3,TimeUnit.SECONDS))
        }
    }
}
