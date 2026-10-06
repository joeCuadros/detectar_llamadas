package com.app.dectectarllamadas

import com.app.dectectarllamadas.context.extractor.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.security.MessageDigest

/** Optional development replay. Emits predictions only; does NOT approve references. */
class ExtractorDevelopmentReplayTest {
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
    private fun span(value: Utf16Span) = "{\"start\":${value.start},\"end\":${value.end}}"
    private fun fact(value: ExtractedClauseFact): String {
        val supports=value.fieldSupports.entries.joinToString(",") { (key,value) -> "${quoted(key)}:${span(value)}" }
        val tactics=value.tactics.joinToString(",") { quoted(it.name) }
        return "{"+listOf(
            "\"kind\":${quoted(value.kind.name)}", "\"modality\":${quoted(value.modality.name)}",
            "\"action\":${quoted(value.action.name)}", "\"object\":${quoted(value.objectType.name)}",
            "\"requester\":${quoted(value.requester.name)}", "\"actor\":${quoted(value.actor.name)}",
            "\"recipient\":${quoted(value.recipient.name)}", "\"channel\":${quoted(value.channel.name)}",
            "\"scope_key\":${quoted(value.scopeKey)}", "\"phase\":${quoted(value.phase.name)}",
            "\"declared_identity_literal\":${value.declaredIdentity?.let { quoted(it) } ?: "null"}",
            "\"declared_purpose_literal\":${value.declaredPurpose?.let { quoted(it) } ?: "null"}",
            "\"explicit_reference_object\":${quoted(value.explicitReferenceObject.name)}",
            "\"clause_span_utf16\":${span(value.clauseSpan)}", "\"field_support_utf16\":{$supports}", "\"tactics\":[$tactics]"
        ).joinToString(",")+"}"
    }

    @Test fun emitActualPredictionsWithoutReferenceComparison() {
        val input=setting("context.extractor.replay.input","CONTEXT_EXTRACTOR_REPLAY_INPUT")
        val output=setting("context.extractor.replay.output","CONTEXT_EXTRACTOR_REPLAY_OUTPUT")
        assumeTrue("Opt-in replay paths not supplied",input != null && output != null)
        val source=File(input!!)
        require(source.isFile && source.length() <= 2*1024*1024) { "Bounded reference JSONL required" }
        val bytes=source.readBytes()
        val lines=bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF").lineSequence().filter { it.isNotBlank() }.toList()
        require(lines.size in 1..100 && lines.all { it.length <= 65536 })
        val extractor=SpanishClauseExtractor()
        val seen=mutableSetOf<String>()
        val records=lines.map { line ->
            val id=stringField(line,"id"); require(seen.add(id))
            require(stringField(line,"provenance") == "new_invented_synthetic_development_only")
            require(stringField(line,"timing_semantics") == "invented_source_offsets_not_measured_audio")
            val reviewStatus=stringField(line,"review_status")
            val reviewHash=stringField(line,"review_hash")
            val text=stringField(line,"text") // Only this string enters the extractor.
            val result=extractor.extract(text)
            require(result.facts.all { it.validFor(text) })
            "{"+listOf("\"id\":${quoted(id)}", "\"review_status\":${quoted(reviewStatus)}",
                "\"review_hash\":${quoted(reviewHash)}", "\"text_sha256\":${quoted(sha(text.toByteArray(Charsets.UTF_8)))}",
                "\"input_utf16_length\":${text.length}", "\"incomplete\":${result.incomplete}",
                "\"reasons\":[${result.reasons.joinToString(",") { quoted(it) }}]",
                "\"predicted_facts\":[${result.facts.joinToString(",") { fact(it) }}]").joinToString(",")+"}"
        }
        val report="{"+listOf("\"schema_version\":1", "\"engine\":\"SPANISH_RULE_GRAMMAR_V1\"",
            "\"input_sha256\":${quoted(sha(bytes))}", "\"reference_approval_claimed\":false",
            "\"scores_computed\":false", "\"expected_annotations_fed_to_extractor\":false",
            "\"raw_transcript_field_in_report\":false", "\"private_semantic_literals_possible\":true",
            "\"span_semantics\":\"UTF16_CHAR_OFFSETS_NOT_AUDIO_TIMESTAMPS\"",
            "\"purpose_semantics\":\"DECLARED_LITERAL_NOT_NORMALIZED_PURPOSE_ENUM_OR_VERIFIED_TRUTH\"",
            "\"records\":[${records.joinToString(",")}]").joinToString(",")+"}\n"
        Files.write(File(output!!).toPath(),report.toByteArray(Charsets.UTF_8),StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE)
    }
    private fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }
}
