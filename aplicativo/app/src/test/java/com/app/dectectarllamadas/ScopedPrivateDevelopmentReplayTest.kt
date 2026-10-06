package com.app.dectectarllamadas

import com.app.dectectarllamadas.asr.MelSession
import com.app.dectectarllamadas.context.*
import com.app.dectectarllamadas.context.extractor.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.security.MessageDigest

/** Local-only opt-in ASR replay. No expected annotations, raw text export or network. */
class ScopedPrivateDevelopmentReplayTest {
    private fun setting(property:String,environment:String)=System.getProperty(property)?.takeIf { it.isNotBlank() }
        ?: System.getenv(environment)?.takeIf { it.isNotBlank() }
    private fun q(value:String):String=buildString {
        append('"')
        value.forEach { char -> when(char) {
            '"' -> append("\\\""); '\\' -> append("\\\\"); '\n' -> append("\\n"); '\r' -> append("\\r"); '\t' -> append("\\t")
            else -> if(char.code < 32) append("\\u%04x".format(char.code)) else append(char)
        } }
        append('"')
    }
    private fun rawText(line:String):String {
        val found=Regex("\"rawText\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"").findAll(line).toList()
        require(found.size==1) { "One rawText field required" }
        val encoded=found.single().groupValues[1]
        return buildString {
            var index=0
            while(index < encoded.length) {
                val char=encoded[index++]
                if(char!='\\') { append(char); continue }
                require(index < encoded.length)
                when(val escape=encoded[index++]) {
                    '"','\\','/' -> append(escape)
                    'b' -> append('\b'); 'f' -> append('\u000c'); 'n' -> append('\n'); 'r' -> append('\r'); 't' -> append('\t')
                    'u' -> { require(index+4<=encoded.length); append(encoded.substring(index,index+4).toInt(16).toChar()); index+=4 }
                    else -> error("Invalid JSON string escape")
                }
            }
        }
    }
    private fun number(line:String,key:String):Long {
        val matches=Regex("\"${Regex.escape(key)}\"\\s*:\\s*([0-9]+)(?=\\s*[,}])").findAll(line).toList()
        require(matches.size==1) { "One bounded integer $key required" }
        return matches.single().groupValues[1].toLong()
    }
    private fun provisional(line:String):Boolean {
        val matches=Regex("\"provisional\"\\s*:\\s*(true|false)(?=\\s*[,}])").findAll(line).toList()
        require(matches.size==1) { "One provisional boolean required" }
        return matches.single().groupValues[1].toBooleanStrict()
    }
    private fun hash(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }
    private fun warningJson(warning:ScopedBehaviorWarning):String {
        val evidence=warning.evidence.joinToString(",") { proof ->
            val support=proof.support
            "{\"kind\":${q(proof.kind.name)},\"sourceStart\":${support.sourceStart},\"sourceEnd\":${support.sourceEnd},\"provisional\":${support.provisional},\"charStartUtf16\":${support.span.start},\"charEndUtf16\":${support.span.end}}"
        }
        return "{\"kind\":${q(warning.kind.name)},\"revisable\":${warning.revisable},\"action\":${q(warning.action.name)},\"object\":${q(warning.objectType.name)},\"evidence\":[$evidence]}"
    }
    @Test fun replayProvidedAsrRevisionsThroughActualLedgerAndEvaluator() {
        val input=setting("context.scoped.replay.input","CONTEXT_SCOPED_REPLAY_INPUT")
        val output=setting("context.scoped.replay.output","CONTEXT_SCOPED_REPLAY_OUTPUT")
        assumeTrue("Private replay opt-in not supplied",input!=null && output!=null)
        val file=File(input!!); require(file.isFile && file.length()<=2*1024*1024)
        val bytes=file.readBytes()
        val rows=bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF").lineSequence().filter { it.isNotBlank() }.toList()
        require(rows.size in 1..64 && rows.all { it.length<=65536 })
        // Synthetic identity wraps supplied text/ranges, not the original live session.
        val session=MelSession(6163,1)
        val ledger=ContextLedger(); ledger.accept(ContextEvent.Started(session,1))
        val evaluator=ScopedSnapshotEvaluator()
        val stages=rows.mapIndexed { index,line ->
            val start=number(line,"offset");val end=number(line,"endOffset")
            require(start>=0 && end>start)
            val text=rawText(line); require(text.length<=16000)
            val event=ContextEvent.Revision(session,1,start,end,text,provisional(line),"private-development-replay",0,0)
            ledger.accept(event)
            val evaluated=evaluator.evaluate(ledger.snapshot)
            val decisions=evaluated.decisions.joinToString(",") { decision ->
                val fact=decision.fact
                val supports=decision.supports.joinToString(",") { support ->
                    "{\"sourceStart\":${support.sourceStart},\"sourceEnd\":${support.sourceEnd},\"provisional\":${support.provisional},\"charStartUtf16\":${support.span.start},\"charEndUtf16\":${support.span.end}}"
                }
                "{"+listOf("\"state\":${q(decision.state.name)}", "\"kind\":${q(fact.kind.name)}",
                    "\"modality\":${q(fact.modality.name)}", "\"action\":${q(fact.action.name)}", "\"object\":${q(fact.objectType.name)}",
                    "\"requester\":${q(fact.requester.name)}", "\"actor\":${q(fact.actor.name)}", "\"recipient\":${q(fact.recipient.name)}",
                    "\"channel\":${q(fact.channel.name)}", "\"declaredPurposePresent\":${fact.declaredPurpose!=null}",
                    "\"reason\":${q(decision.reason)}", "\"supports\":[$supports]").joinToString(",")+"}"
            }
            "{"+listOf("\"providedRevisionIndex\":$index", "\"providedOffset\":$start", "\"providedEndOffset\":$end",
                "\"acceptedActiveRevisions\":${ledger.snapshot.revisions.size}", "\"state\":${q(evaluated.state.name)}",
                "\"incomplete\":${evaluated.incomplete}", "\"automaticAlert\":${evaluated.automaticAlert}",
                "\"behavior_warning_overflow\":${evaluated.behaviorWarningsOverflow}",
                "\"behavior_warnings\":[${evaluated.behaviorWarnings.joinToString(",") { warningJson(it) }}]",
                "\"decisions\":[$decisions]").joinToString(",")+"}"
        }
        val report="{"+listOf("\"schema_version\":1", "\"input_sha256\":${q(hash(bytes))}",
            "\"engine\":\"ACTUAL_SCOPED_LEDGER_RULE_EVALUATOR\"", "\"session_wrapper\":\"SYNTHETIC_FIXED_IDENTITY\"",
            "\"raw_text_exported\":false", "\"semantic_literals_exported\":false", "\"expected_annotations_used\":false",
            "\"source_offsets\":\"PROVIDED_NOT_VALIDATED_AGAINST_AUDIO\"", "\"fraud_score_computed\":false",
            "\"heldout_accuracy_computed\":false", "\"mobile_timing_claimed\":false", "\"stages\":[${stages.joinToString(",")}]").joinToString(",")+"}\n"
        Files.write(File(output!!).toPath(),report.toByteArray(Charsets.UTF_8),StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE)
    }
}
