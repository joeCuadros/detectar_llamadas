package com.app.dectectarllamadas.context.semantic

import com.app.semanticbridge.LocalWindowModel

/** One SDK owner executor. Coarse category only; no old regex model or invented evidence fallback. */
internal interface SemanticLocalTransport:AutoCloseable {
    fun prepare():LocalWindowModel.Result
    fun infer(original:String,before:()->Boolean,after:()->Boolean):LocalWindowModel.Result
    fun inferFragments(originals:Array<String>,incomplete:Boolean,truncated:Boolean,before:()->Boolean,after:()->Boolean):LocalWindowModel.Result =
        LocalWindowModel.Result().also{it.reason="fragment_transport_unavailable"}
    fun requestStop()
}
internal class LocalSemanticScorer(private val runtime:SemanticLocalTransport,
    private val current:(SemanticInput)->Boolean,private val compatible:(SemanticInput)->Boolean,
    private val journal:(Map<String,Any?>)->Unit,
    private val profile:LocalWindowModel.EvaluationProfile=LocalWindowModel.EvaluationProfile.V8):SemanticScorer,AutoCloseable {
    constructor(runtime:LocalWindowModel,current:(SemanticInput)->Boolean,compatible:(SemanticInput)->Boolean,
        journal:SemanticShadowJournal,profile:LocalWindowModel.EvaluationProfile=LocalWindowModel.EvaluationProfile.V8):this(object:SemanticLocalTransport {
            override fun prepare()=runtime.prepare()
            override fun infer(original:String,before:()->Boolean,after:()->Boolean)=runtime.infer(original,
                LocalWindowModel.Authority{before()},LocalWindowModel.Authority{after()})
            override fun inferFragments(originals:Array<String>,incomplete:Boolean,truncated:Boolean,before:()->Boolean,after:()->Boolean)=
                runtime.inferFragments(originals,incomplete,truncated,LocalWindowModel.Authority{before()},LocalWindowModel.Authority{after()})
            override fun requestStop()=runtime.requestStop()
            override fun close()=runtime.close()
        },current,compatible,journal::offer,profile)
    private val identity=SemanticModelIdentity("gemma-4-E2B-it-litert-lm",profile.id+"-0.17.1",LocalSemanticConstants.MODEL_SHA)
    // Pinned static CPU executor rejects full-prefill overflow; actual device overflow gate pending.
    // Never crop or normalize original ASR. Device validation is mandatory before deployment.
    @Volatile var contextSafetyVerified=true
    fun prepare() {
        val begin=System.nanoTime(); val result=runtime.prepare()
        journal(mapOf("event" to "static_prepare","monotonic_ns" to begin,"status" to result.status,
            "engine_init_ns" to result.engineInitNs,"conversation_create_ns" to result.conversationCreateNs,
            "total_ns" to result.totalNs,"pss_kb" to result.pssKb,"reason" to result.reason,
            "model_verification_ns" to result.modelVerificationNs,"conversation_ready_ns" to result.conversationReadyNs,
            "prefill_preface_on_init" to result.prefillPrefaceOnInit,"enable_response_format" to result.enableResponseFormat,
            "native_cancel_certified" to false,"prompt_sha256" to profile.promptSha,
            "evaluation_profile" to profile.id,"schema_sha256" to profile.schemaSha,
            "static_existing_kv_tokens_not_preflight" to result.staticKvTokens))
    }
    override fun score(input:SemanticInput):SemanticModelResult = scoreInternal(input,0,null).copy(evaluationProfile=profile)
    override fun score(input:SemanticInput,sequence:Long,authority:SemanticJobAuthority):SemanticModelResult =
        scoreInternal(input,sequence,authority).copy(evaluationProfile=profile)
    private fun scoreInternal(parent:SemanticInput,sequence:Long,authority:SemanticJobAuthority?):SemanticModelResult {
        fun before()=authority?.current(parent,sequence) ?: current(parent)
        var plan=if(SemanticWindowPlanner.supports(profile)) {
            val first=SemanticWindowPlanner.first(parent,sequence,profile)
            first.plan ?: return SemanticModelResult(SemanticStatus.UNKNOWN,unknownReason=first.unknown?.name)
        } else null
        while(true) {
            if(!before())return SemanticModelResult(SemanticStatus.UNKNOWN,windowPlan=plan,unknownReason="authority_changed")
            val selected=plan?.selectedBinding?.input ?: parent
            val activePlan=plan
            fun after()=if(activePlan!=null) authority?.selectedStillPresent(activePlan) ?: compatible(parent) else compatible(parent)
            val result=scoreOne(selected,parent,activePlan,::before,::after)
            if(activePlan==null || result.inputFailure!=SemanticWindowFailure.INPUT_CONTEXT_OVERFLOW)return result
            // Native owner already closed the failed conversation; no other failure retries.
            if(!before())return SemanticModelResult(SemanticStatus.UNKNOWN,windowPlan=activePlan,unknownReason="authority_changed")
            val retry=SemanticWindowPlanner.retry(activePlan,SemanticWindowFailure.INPUT_CONTEXT_OVERFLOW,parent,sequence)
            plan=retry.plan ?: return SemanticModelResult(SemanticStatus.UNKNOWN,windowPlan=activePlan,
                unknownReason=retry.unknown?.name)
        }
    }
    private fun scoreOne(input:SemanticInput,parent:SemanticInput,plan:SemanticWindowPlan?,
        before:()->Boolean,after:()->Boolean):SemanticModelResult {
        val binding=plan?.selectedBinding ?: SemanticWindowBinding.bind(input,profile)
            ?: return SemanticModelResult(SemanticStatus.UNKNOWN)
        if(!before()) return SemanticModelResult(SemanticStatus.UNKNOWN,windowPlan=plan,unknownReason="authority_changed")
        if(profile==LocalWindowModel.EvaluationProfile.V8 && binding.text==null) {
            journal(mapOf("event" to "fragment_profile_pending","status" to "UNKNOWN",
                "fingerprint" to input.fingerprint,"request_key" to binding.requestKey,
                "fragment_count" to binding.fragments.size,"capture_incomplete" to input.incomplete,
                "window_truncated" to input.truncated,"monotonic_ns" to System.nanoTime()))
            return SemanticModelResult(SemanticStatus.UNKNOWN)
        }
        if(profile==LocalWindowModel.EvaluationProfile.V8 && (input.incomplete || input.truncated)) {
            journal(mapOf("event" to "partial_profile_pending","status" to "UNKNOWN",
                "fingerprint" to input.fingerprint,"request_key" to binding.requestKey,
                "capture_incomplete" to input.incomplete,"window_truncated" to input.truncated,
                "monotonic_ns" to System.nanoTime()))
            return SemanticModelResult(SemanticStatus.UNKNOWN)
        }
        if(!contextSafetyVerified) {
            journal(mapOf("event" to "context_safety_pending","fingerprint" to input.fingerprint,
                "status" to "UNAVAILABLE","monotonic_ns" to System.nanoTime()))
            return SemanticModelResult(SemanticStatus.UNAVAILABLE)
        }
        val accepted=input.components.single().segments.maxOf{it.revisionNs}
        val begin=System.nanoTime()
        val result=if(profile==LocalWindowModel.EvaluationProfile.V8)
            runtime.infer(binding.text!!,before,after) else
            runtime.inferFragments(binding.fragments.map{it.text}.toTypedArray(),input.incomplete,input.truncated,
                before,after)
        journal(mapOf("event" to "infer","monotonic_ns" to begin,"input_accepted_ns" to accepted,
            "queue_wait_ns" to (begin-accepted).coerceAtLeast(0),"fingerprint" to input.fingerprint,
            "request_key" to binding.requestKey,"boot" to input.session?.boot,"session" to input.session?.session,
            "generation" to input.generation,"status" to result.status,"category" to result.category,
            "engine_init_ns" to result.engineInitNs,"conversation_create_ns" to result.conversationCreateNs,
            "engine_ready_ns" to result.engineReadyNs,"conversation_ready_ns" to result.conversationReadyNs,
            "conversation_ready_before_input" to (result.conversationReadyNs>0 && result.conversationReadyNs<=accepted),
            "historical_preparation_not_additive" to true,"model_verification_ns" to result.modelVerificationNs,
            "send_ns" to result.sendNs,"close_ns" to result.closeNs,"owner_total_ns" to result.totalNs,
            "since_input_accepted_ns" to (System.nanoTime()-accepted).coerceAtLeast(0),
            "prefill_tokens" to result.prefillTokens,"decode_tokens" to result.decodeTokens,
            "official_ttft_seconds_not_post_input_wall" to result.officialTtftSeconds,
            "prefill_tokens_per_second" to result.prefillTokensPerSecond,"decode_tokens_per_second" to result.decodeTokensPerSecond,
            "pss_kb" to result.pssKb,"reason" to result.reason,"prompt_sha256" to profile.promptSha,
            "capture_incomplete" to input.incomplete,"window_truncated" to input.truncated,
            "model_sha256" to LocalSemanticConstants.MODEL_SHA,"native_cancel_certified" to false,
            "evaluation_profile" to profile.id,"evaluation_prompt_sha256" to profile.promptSha,
            "evaluation_schema_sha256" to profile.schemaSha,"evaluation_envelope_kind" to profile.envelopeKind,
            "static_existing_kv_tokens" to result.staticKvTokens,"final_existing_kv_tokens" to result.finalKvTokens,
            "normal_completion_certified" to result.normalCompletionCertified,"completion_evidence" to result.completionEvidence,
            "parent_authority_fingerprint" to parent.fingerprint,"selected_request_key" to binding.requestKey,
            "selected_window_only_not_whole_call" to true,"typed_input_failure" to result.inputFailure.name) +
            (plan?.journalFields() ?: emptyMap()))
        val status=runCatching{SemanticStatus.valueOf(result.status)}.getOrDefault(SemanticStatus.ERROR)
        if(!after()) return SemanticModelResult(SemanticStatus.UNKNOWN,windowPlan=plan,unknownReason="source_invalidated")
        if(result.inputFailure==LocalWindowModel.InputFailure.CONTEXT_OVERFLOW && status==SemanticStatus.UNKNOWN) {
            if(result.profileId!=profile.id || result.promptSha!=profile.promptSha || result.schemaSha!=profile.schemaSha ||
                result.envelopeKind!=profile.envelopeKind) return SemanticModelResult(SemanticStatus.INVALID_RESULT,windowPlan=plan)
            return SemanticModelResult(SemanticStatus.UNKNOWN,windowPlan=plan,unknownReason="input_context_overflow",
                inputFailure=SemanticWindowFailure.INPUT_CONTEXT_OVERFLOW)
        }
        if(status!=SemanticStatus.AVAILABLE) return SemanticModelResult(status,windowPlan=plan,unknownReason=result.reason)
        if(profile.requiresBoundedCompletion() && (!result.normalCompletionCertified ||
            result.decodeTokens !in 1..63 || result.finalKvTokens !in 1..2047 ||
            result.completionEvidence!="SOURCE_DERIVED_BOUNDED_NORMAL_STOP"))
            return SemanticModelResult(SemanticStatus.UNKNOWN,windowPlan=plan,unknownReason="uncertified_completion")
        if(result.profileId!=profile.id || result.promptSha!=profile.promptSha || result.schemaSha!=profile.schemaSha ||
            result.envelopeKind!=profile.envelopeKind) return SemanticModelResult(SemanticStatus.INVALID_RESULT,windowPlan=plan)
        val category=runCatching{CompactSemanticCategory.valueOf(result.category)}.getOrNull()
            ?: return SemanticModelResult(SemanticStatus.INVALID_RESULT)
        if(category==CompactSemanticCategory.INSUFFICIENT) return SemanticModelResult(SemanticStatus.UNKNOWN,windowPlan=plan,unknownReason="semantic_insufficient")
        return SemanticModelResult(status,model=identity,windowHypothesis=SemanticWindowHypothesis(category,binding.requestKey,
            input.incomplete,input.truncated,profile),evaluationProfile=profile,normalCompletionCertified=result.normalCompletionCertified,windowPlan=plan)
    }
    fun requestStop()=runtime.requestStop()
    override fun close()=runtime.close()
}
