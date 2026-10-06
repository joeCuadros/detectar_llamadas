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

/** Actual independent clause replay: expected labels never enter the evaluator. */
class BehaviorDevelopmentReplayTest {
    private fun setting(property: String, environment: String): String? =
        System.getProperty(property)?.takeIf { it.isNotBlank() } ?: System.getenv(environment)?.takeIf { it.isNotBlank() }

    private fun quoted(value: String): String = buildString {
        append('"')
        for (char in value) when(char) {
            '"' -> append("\\\""); '\\' -> append("\\\\"); '\n' -> append("\\n"); '\r' -> append("\\r"); '\t' -> append("\\t")
            else -> if (char.code < 32) append("\\u%04x".format(char.code)) else append(char)
        }
        append('"')
    }
    /** Extract only explicit string fields, never expected annotation fields. */
    private fun stringField(line: String, name: String): String {
        val matches=Regex("\"${Regex.escape(name)}\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"").findAll(line).toList()
        require(matches.size == 1) { "Exactly one $name string field required" }
        val encoded=matches.single().groupValues[1]
        return buildString {
            var index=0
            while(index < encoded.length) {
                val char=encoded[index++]
                if(char != '\\') { append(char); continue }
                require(index < encoded.length)
                when(val escape=encoded[index++]) {
                    '"','\\','/' -> append(escape)
                    'b' -> append('\b'); 'f' -> append('\u000c'); 'n' -> append('\n'); 'r' -> append('\r'); 't' -> append('\t')
                    'u' -> { require(index+4 <= encoded.length); append(encoded.substring(index,index+4).toInt(16).toChar()); index+=4 }
                    else -> error("Invalid JSON escape")
                }
            }
        }
    }

    private fun sha(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }
    private fun warningJson(warning:ScopedBehaviorWarning):String {
        val evidence=warning.evidence.joinToString(",") { proof ->
            val support=proof.support
            "{\"kind\":${quoted(proof.kind.name)},\"sourceStart\":${support.sourceStart},\"sourceEnd\":${support.sourceEnd},\"provisional\":${support.provisional},\"charStartUtf16\":${support.span.start},\"charEndUtf16\":${support.span.end}}"
        }
        return "{\"kind\":${quoted(warning.kind.name)},\"revisable\":${warning.revisable},\"action\":${quoted(warning.action.name)},\"object\":${quoted(warning.objectType.name)},\"evidence\":[$evidence]}"
    }
    @Test fun replayIndependentTextClausesWithoutExpectedAnnotations() {
        val input=setting("context.behavior.replay.input","CONTEXT_BEHAVIOR_REPLAY_INPUT")
        val output=setting("context.behavior.replay.output","CONTEXT_BEHAVIOR_REPLAY_OUTPUT")
        assumeTrue("Behavior replay opt-in paths not supplied",input!=null && output!=null)
        val file=File(input!!);require(file.isFile && file.length()<=2*1024*1024)
        val bytes=file.readBytes()
        val lines=bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF").lineSequence().filter { it.isNotBlank() }.toList()
        require(lines.size in 1..100 && lines.all { it.length<=65536 })
        val seen=mutableSetOf<String>();val evaluator=ScopedSnapshotEvaluator()
        val rows=lines.mapIndexed { index,line ->
            val id=stringField(line,"id");require(seen.add(id))
            val text=stringField(line,"text");require(text.length<=16000)
            val session=MelSession(8300+index.toLong(),1)
            val revision=ContextEvent.Revision(session,1,0,100,text,false,"independent-development-replay",0,0)
            val begin=System.nanoTime()
            val result=evaluator.evaluate(ContextSnapshot(session,1,listOf(revision)))
            val elapsed=System.nanoTime()-begin
            "{"+listOf("\"id\":${quoted(id)}","\"text_sha256\":${quoted(sha(text.toByteArray(Charsets.UTF_8)))}",
                "\"state\":${quoted(result.state.name)}","\"incomplete\":${result.incomplete}","\"compute_ns\":$elapsed",
                "\"warning_overflow\":${result.behaviorWarningsOverflow}","\"warnings\":[${result.behaviorWarnings.joinToString(",") { warningJson(it) }}]").joinToString(",")+"}"
        }
        val report="{"+listOf("\"schema_version\":1","\"engine\":\"DETERMINISTIC_SCOPED_BEHAVIOR_PRIMITIVES\"",
            "\"input_sha256\":${quoted(sha(bytes))}","\"independent_synthetic_session_per_text\":true",
            "\"expected_annotations_used\":false","\"annotation_truth_assumed\":false","\"raw_text_exported\":false",
            "\"semantic_literals_exported\":false","\"fraud_probability_computed\":false",
            "\"timing_semantics\":\"JVM_COMPUTE_ONLY_NOT_MOBILE_LIVE_OR_E2E\"","\"records\":[${rows.joinToString(",")}]").joinToString(",")+"}\n"
        Files.write(File(output!!).toPath(),report.toByteArray(Charsets.UTF_8),StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE)
    }
}
