package com.app.semanticbridge;

import android.content.Context;
import com.google.ai.edge.litertlm.*;
import java.io.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONObject;

/** SDK-free Java ABI. init/create/send/close MUST all run on the same owner executor.
 * Stop only invalidates authority: concurrent native cancel safety is not certified here.
 * No close/delete races inference; cleanup is serialized after the active native call.
 */
public final class LocalWindowModel implements AutoCloseable {
    public static final String MODEL_SHA="181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c";
    public static final String PROMPT_SHA="c7dcc6fe072187db31d0f8c98e818041e343f32a3968950e2e3cfc334fda139b";
    public static final String SCHEMA_SHA="56a2f83c07279771b92cd0be38a8f3c7d1b71a1e2c81a2d21cb823186380e632";
    public interface Authority { boolean isCurrent(); }
    /** Frozen registry, never an arbitrary caller-supplied prompt/hash pair. */
    public enum EvaluationProfile {
        V8("V8_WINDOW_HYPOTHESIS",PROMPT_SHA,"ORIGINAL_CALL_TEXT"),
        V10("ORIGINAL_KNOWN_WINDOW_V10","6be42ad439d5d3b338fc8f192df0c99b84f50b2597e8eb136599667239e242ea","ORIGINAL_KNOWN_WINDOW_JSON"),
        V12("ORIGINAL_KNOWN_WINDOW_V12","6e6207ba82d1cdd3245c2ec628b54fd9fdce08c79b34177d76073f6aeb4d6ce2","ORIGINAL_KNOWN_WINDOW_JSON"),
        V14("ORIGINAL_KNOWN_WINDOW_V14_SCALAR","39cc5718b1dc41ad8261cd70e3d1b1de89c724c28c5432c97e4d45172e740ee3",
            "52e2a5f7b441f9df749710022829990e3c51b16d9ed42f54c090df2d39fb1576","ORIGINAL_KNOWN_WINDOW_JSON"),
        V15("ORIGINAL_KNOWN_WINDOW_V15_JSON_STRING","c52a8d794f548850bd48d7176d00a42f2c9ec5ed7ea6525a0e3ef9212355fda6",
            "c91a40965fc95fbbd4a47d120d529242764e27494750236a311508dfadc21ed5","ORIGINAL_KNOWN_WINDOW_JSON");
        public final String id,promptSha,schemaSha,envelopeKind;
        EvaluationProfile(String id,String promptSha,String kind) {
            this(id,promptSha,SCHEMA_SHA,kind);
        }
        EvaluationProfile(String id,String promptSha,String schemaSha,String kind) {
            this.id=id;this.promptSha=promptSha;this.schemaSha=schemaSha;this.envelopeKind=kind;
        }
        public boolean hashesMatch(String promptSha,String schemaSha) {
            return this.promptSha.equals(promptSha) && this.schemaSha.equals(schemaSha);
        }
        public boolean requiresBoundedCompletion() {return this==V14 || this==V15;}
    }
    public enum CompletionEvidence { NORMAL, OUTPUT_CAP, CONTEXT_CAP, UNVERIFIED }
    /** Source-derived normal configured stop, NOT an observed public EOT/finishReason field.
     * Applicable only to the pinned restricted ordinary first-send Engine path. */
    public static CompletionEvidence boundedCompletion(Object sentConversation,Object measuredConversation,
            boolean restrictedFreshPath,int decodeTokens,int finalKvTokens) {
        if(!restrictedFreshPath || sentConversation==null || sentConversation!=measuredConversation)
            return CompletionEvidence.UNVERIFIED;
        if(finalKvTokens>=2048)return CompletionEvidence.CONTEXT_CAP;
        if(decodeTokens>=64)return CompletionEvidence.OUTPUT_CAP;
        return decodeTokens>0 && finalKvTokens>0 ? CompletionEvidence.NORMAL : CompletionEvidence.UNVERIFIED;
    }
    /** Source/schema syntax only. A permitted scalar is not a normal-termination certificate. */
    public static String scalarCategory(String text,CompletionEvidence completion) {
        if(text==null || completion!=CompletionEvidence.NORMAL) return null;
        int start=0,end=text.length();
        while(start<end && jsonWhitespace(text.charAt(start)))start++;
        while(end>start && jsonWhitespace(text.charAt(end-1)))end--;
        if(end-start!=1)return null;
        switch(text.charAt(start)) {
            case '0':return "ORDINARY";case '1':return "PROTECTIVE_OR_REPORTED";
            case '2':return "RISKY_CURRENT";case '3':return "INSUFFICIENT";default:return null;
        }
    }
    private static boolean jsonWhitespace(char c) {return c==' ' || c=='\t' || c=='\n' || c=='\r';}
    /** Strict full JSON string, decoded exact enum. No lenient JSONTokener/coercion/normalization. */
    public static String jsonStringCategory(String text,CompletionEvidence completion) {
        if(text==null || text.length()>4096 || completion!=CompletionEvidence.NORMAL)return null;
        int start=0,end=text.length();
        while(start<end && jsonWhitespace(text.charAt(start)))start++;
        while(end>start && jsonWhitespace(text.charAt(end-1)))end--;
        if(end-start<2 || text.charAt(start)!='"' || text.charAt(end-1)!='"')return null;
        StringBuilder decoded=new StringBuilder();
        for(int i=start+1;i<end-1;i++) {
            char c=text.charAt(i);
            if(c=='"' || c<32)return null;
            if(c=='\\') {
                if(++i>=end-1)return null;
                char escape=text.charAt(i);
                switch(escape) {
                    case '"':c='"';break;case '\\':c='\\';break;case '/':c='/';break;
                    case 'b':c='\b';break;case 'f':c='\f';break;case 'n':c='\n';break;
                    case 'r':c='\r';break;case 't':c='\t';break;
                    case 'u':
                        if(i+4>=end-1)return null;
                        int value=0;
                        for(int j=1;j<=4;j++) {int digit=hexDigit(text.charAt(i+j));if(digit<0)return null;value=(value<<4)|digit;}
                        c=(char)value;i+=4;
                        if(Character.isHighSurrogate(c)) {
                            if(i+6>=end-1 || text.charAt(i+1)!='\\' || text.charAt(i+2)!='u')return null;
                            int lowValue=0;for(int j=3;j<=6;j++) {int digit=hexDigit(text.charAt(i+j));if(digit<0)return null;lowValue=(lowValue<<4)|digit;}
                            if(!Character.isLowSurrogate((char)lowValue))return null;
                            decoded.append(c).append((char)lowValue);i+=6;continue;
                        }
                        if(Character.isLowSurrogate(c))return null;
                        break;
                    default:return null;
                }
            } else if(Character.isHighSurrogate(c)) {
                if(i+1>=end-1 || !Character.isLowSurrogate(text.charAt(i+1)))return null;
                decoded.append(c).append(text.charAt(++i));continue;
            } else if(Character.isLowSurrogate(c))return null;
            decoded.append(c);
        }
        String category=decoded.toString();
        return Arrays.asList("ORDINARY","PROTECTIVE_OR_REPORTED","RISKY_CURRENT","INSUFFICIENT").contains(category) ? category : null;
    }
    private static int hexDigit(char c) {
        if(c>='0' && c<='9')return c-'0';if(c>='a' && c<='f')return c-'a'+10;
        if(c>='A' && c<='F')return c-'A'+10;return -1;
    }
    /** Binary-linkage smoke only, not an installed-model or inference success claim. */
    public static boolean configurationSmoke() { return new SamplerConfig(1,1.0,0.0,42).getTopK()==1; }
    /** Exact one-field Python json.dumps(ensure_ascii=False) V8 envelope; no text repair. */
    public static String canonicalOriginalUser(String original) {
        StringBuilder out=new StringBuilder("ORIGINAL_CALL_TEXT={\"text\": \"");
        for(int i=0;i<original.length();i++) {
            char c=original.charAt(i);
            switch(c) {
                case '"': out.append("\\\""); break; case '\\': out.append("\\\\"); break;
                case '\n': out.append("\\n"); break; case '\r': out.append("\\r"); break;
                case '\t': out.append("\\t"); break; case '\b': out.append("\\b"); break;
                case '\f': out.append("\\f"); break;
                default:
                    if(c<32) out.append(String.format(Locale.ROOT,"\\u%04x",(int)c));
                    else if(Character.isHighSurrogate(c)) {
                        if(i+1>=original.length() || !Character.isLowSurrogate(original.charAt(i+1)))
                            throw new IllegalArgumentException("Invalid original Unicode surrogate");
                        out.append(c).append(original.charAt(++i));
                    } else if(Character.isLowSurrogate(c)) throw new IllegalArgumentException("Invalid original Unicode surrogate");
                    else out.append(c);
            }
        }
        return out.append("\"}").toString();
    }
    /** Canonical Python JSON separators/Unicode; no trim, merge, repair or invented boundary. */
    public static String canonicalFragmentsUser(String[] fragments,boolean incomplete,boolean truncated) {
        if(fragments==null || fragments.length==0 || fragments.length>32)
            throw new IllegalArgumentException("Invalid original fragments");
        StringBuilder out=new StringBuilder("ORIGINAL_KNOWN_WINDOW_JSON={\"fragments\": [");
        int length=0;
        for(int i=0;i<fragments.length;i++) {
            if(fragments[i]==null) throw new IllegalArgumentException("Invalid original fragment");
            length+=fragments[i].length(); if(length>12000) throw new IllegalArgumentException("Original window exceeds bounds");
            if(i>0)out.append(", ");
            String canonical=canonicalOriginalUser(fragments[i]);
            out.append(canonical.substring("ORIGINAL_CALL_TEXT={\"text\": ".length(),canonical.length()-1));
        }
        return out.append("], \"capture_incomplete\": ").append(incomplete)
            .append(", \"window_truncated\": ").append(truncated).append("}").toString();
    }
    public enum InputFailure { NONE, CONTEXT_OVERFLOW }
    public static final class Result {
        public InputFailure inputFailure=InputFailure.NONE;
        public String status="UNKNOWN", category;
        public long engineInitNs, conversationCreateNs, sendNs, closeNs, totalNs;
        public long conversationReadyNs, engineReadyNs, modelVerificationNs;
        public int prefillTokens, decodeTokens;
        public int staticKvTokens,finalKvTokens;
        public boolean normalCompletionCertified;
        public long pssKb;
        public double prefillTokensPerSecond, decodeTokensPerSecond, officialTtftSeconds;
        public boolean prefillPrefaceOnInit, enableResponseFormat, nativeCancelCertified=false;
        public String reason;
        public String profileId,promptSha,schemaSha,envelopeKind;
        public String completionEvidence="UNVERIFIED";
    }
    private final Context context;
    private final File model;
    private final String prompt,schema;
    private final EvaluationProfile profile;
    private final AtomicBoolean stopped=new AtomicBoolean();
    private Engine engine;
    private Conversation prepared;
    private Thread owner;
    private long engineInitNs, preparedNs, engineReadyNs, preparedReadyNs, modelVerificationNs;
    private boolean preparedPrefill,preparedFormat;

    public LocalWindowModel(Context context,File model,String prompt,String schema) {
        this(context,model,prompt,schema,EvaluationProfile.V8);
    }
    private LocalWindowModel(Context context,File model,String prompt,String schema,EvaluationProfile profile) {
        this.context=context.getApplicationContext(); this.model=model; this.prompt=prompt; this.schema=schema;
        this.profile=profile;
    }
    /** Experimental profiles cannot be selected by the production package. */
    public static LocalWindowModel experimental(Context context,File model,String prompt,String schema,EvaluationProfile profile) {
        if(!"com.app.semanticbench".equals(context.getApplicationContext().getPackageName()) ||
            profile==null || profile==EvaluationProfile.V8) throw new IllegalArgumentException("Experimental profile scope");
        return new LocalWindowModel(context,model,prompt,schema,profile);
    }
    private void owner() {
        if(owner==null) owner=Thread.currentThread();
        if(owner!=Thread.currentThread()) throw new IllegalStateException("SDK owner thread changed");
    }
    private static String sha(InputStream in) throws Exception {
        MessageDigest digest=MessageDigest.getInstance("SHA-256"); byte[] buffer=new byte[65536]; int n;
        while((n=in.read(buffer))!=-1) digest.update(buffer,0,n);
        StringBuilder out=new StringBuilder(); for(byte b:digest.digest()) out.append(String.format(Locale.ROOT,"%02x",b & 255));
        return out.toString();
    }
    private static String sha(String value) throws Exception {
        return sha(new ByteArrayInputStream(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }
    public Result prepare() {
        owner(); Result result=new Result(); long start=System.nanoTime();
        result.profileId=profile.id;result.promptSha=profile.promptSha;result.schemaSha=profile.schemaSha;
        result.envelopeKind=profile.envelopeKind;
        try {
            if(stopped.get()) { result.status="CLOSED"; return result; }
            if(engine==null) {
                if(!model.isFile() || model.length()!=2588147712L) { result.status="UNAVAILABLE"; result.reason="model_missing_or_size"; return result; }
                if(!profile.hashesMatch(sha(prompt),sha(schema))) {
                    result.status="UNAVAILABLE"; result.reason="prompt_schema_hash"; return result;
                }
                long verify=System.nanoTime();
                try(InputStream in=new FileInputStream(model)) { if(!sha(in).equals(MODEL_SHA)) {
                    result.status="UNAVAILABLE"; result.reason="model_hash"; return result;
                } }
                modelVerificationNs=System.nanoTime()-verify;
                if(stopped.get()) { result.status="CLOSED"; return result; }
                long init=System.nanoTime(); ExperimentalFlags.INSTANCE.setEnableBenchmark(true);
                engine=new Engine(new EngineConfig(model.getAbsolutePath(),new Backend.CPU(4,null),null,null,2048,null,
                    new File(context.getCacheDir(),"semantic-"+profile.name().toLowerCase(Locale.ROOT)).getPath()));
                engine.initialize(); engineInitNs=System.nanoTime()-init; engineReadyNs=System.nanoTime();
            }
            if(prepared==null && !stopped.get()) {
                long create=System.nanoTime();
                ConversationConfig config=new ConversationConfig(Contents.Companion.of(prompt),
                    Collections.emptyList(),Collections.emptyList(),new SamplerConfig(1,1.0,0.0,42),false,null,
                    Collections.emptyMap(),null,true,64,new ThinkingConfig(false,0),true);
                result.prefillPrefaceOnInit=config.getPrefillPrefaceOnInit();
                result.enableResponseFormat=config.getEnableResponseFormat();
                preparedPrefill=result.prefillPrefaceOnInit; preparedFormat=result.enableResponseFormat;
                prepared=engine.createConversation(config);
                preparedNs=System.nanoTime()-create; preparedReadyNs=System.nanoTime();
            }
            result.status=stopped.get() ? "CLOSED" : "AVAILABLE";
            // Same pinned config on a previously prepared conversation; its flags are stored below.
            if(prepared!=null) { result.prefillPrefaceOnInit=preparedPrefill; result.enableResponseFormat=preparedFormat; }
            result.engineInitNs=engineInitNs; result.conversationCreateNs=preparedNs;
            result.engineReadyNs=engineReadyNs; result.conversationReadyNs=preparedReadyNs;
            if(prepared!=null) result.staticKvTokens=prepared.getTokenCount(); // Existing KV only, not a preflight tokenizer.
            result.modelVerificationNs=modelVerificationNs;
        } catch(Throwable e) { result.status="ERROR"; result.reason=e.getClass().getSimpleName(); cleanup(); }
        finally { result.totalNs=System.nanoTime()-start; result.pssKb=android.os.Debug.getPss(); }
        return result;
    }
    public Result infer(String original,Authority authority) {
        return infer(original,authority,authority);
    }
    /** Completion may survive append-only source updates; it is NOT a current-result authority. */
    public Result infer(String original,Authority beforeSend,Authority afterSend) {
        if(profile!=EvaluationProfile.V8) {Result result=new Result();result.reason="profile_envelope_mismatch";return result;}
        if(original.isBlank()) {Result result=new Result();result.reason="empty_context";return result;}
        return inferSerialized(canonicalOriginalUser(original),beforeSend,afterSend);
    }
    public Result inferFragments(String[] originals,boolean incomplete,boolean truncated,Authority beforeSend,Authority afterSend) {
        if(profile==EvaluationProfile.V8) {Result result=new Result();result.reason="profile_envelope_mismatch";return result;}
        return inferSerialized(canonicalFragmentsUser(originals,incomplete,truncated),beforeSend,afterSend);
    }
    private Result inferSerialized(String user,Authority beforeSend,Authority afterSend) {
        owner(); long start=System.nanoTime(); Result result=prepare();
        if(!result.status.equals("AVAILABLE")) return result;
        if(stopped.get() || !beforeSend.isCurrent()) { result.status="UNKNOWN"; result.reason="superseded_before_send"; return result; }
        Conversation conversation=prepared; prepared=null;
        long sendStart=0;
        try {
            sendStart=System.nanoTime();
            Message response=conversation.sendMessage(user,Collections.emptyMap(),null,null,null,64,
                new ThinkingConfig(false,0),ResponseFormat.json(schema));
            result.sendNs=System.nanoTime()-sendStart;
            BenchmarkInfo info=conversation.getBenchmarkInfo();
            result.prefillTokens=info.getLastPrefillTokenCount(); result.decodeTokens=info.getLastDecodeTokenCount();
            result.prefillTokensPerSecond=info.getLastPrefillTokensPerSecond(); result.decodeTokensPerSecond=info.getLastDecodeTokensPerSecond();
            result.officialTtftSeconds=info.getTimeToFirstTokenInSecond();
            result.finalKvTokens=conversation.getTokenCount();
            StringBuilder text=new StringBuilder(); for(Content content:response.getContents().getContents())
                if(content instanceof Content.Text) text.append(((Content.Text)content).getText());
            if(profile.requiresBoundedCompletion()) {
                // This local object is a fresh, single ordinary send: no tools/history/cancel.
                // Metrics and KV are read from that SAME object immediately, before close.
                boolean exactPlainEnvelope=response.getContents().getContents().size()==1 &&
                    response.getContents().getContents().get(0) instanceof Content.Text;
                CompletionEvidence completion=boundedCompletion(conversation,conversation,
                    exactPlainEnvelope && !stopped.get(),result.decodeTokens,result.finalKvTokens);
                String category=profile==EvaluationProfile.V14 ? scalarCategory(text.toString(),completion) :
                    jsonStringCategory(text.toString(),completion);
                result.normalCompletionCertified=completion==CompletionEvidence.NORMAL && category!=null;
                result.completionEvidence=result.normalCompletionCertified ? "SOURCE_DERIVED_BOUNDED_NORMAL_STOP" : completion.name();
                if(category==null) {result.status="UNKNOWN";result.reason="compact_output_or_completion_"+completion.name().toLowerCase(Locale.ROOT);}
                else if(stopped.get() || !afterSend.isCurrent()) {result.status="UNKNOWN";result.reason="superseded_after_send";}
                else {result.category=category;result.status=category.equals("INSUFFICIENT")?"UNKNOWN":"AVAILABLE";}
            } else {
            JSONObject decision=new JSONObject(text.toString());
            if(decision.length()!=1 || !(decision.get("category") instanceof String) || !Arrays.asList(
                "ORDINARY","PROTECTIVE_OR_REPORTED","RISKY_CURRENT","INSUFFICIENT").contains(decision.getString("category"))) {
                result.status="INVALID_RESULT"; result.reason="category_schema";
            } else if(stopped.get() || !afterSend.isCurrent()) { result.status="UNKNOWN"; result.reason="superseded_after_send"; }
            else { result.category=decision.getString("category"); result.status=result.category.equals("INSUFFICIENT") ? "UNKNOWN" : "AVAILABLE"; }
            }
        } catch(Throwable e) {
            String message=String.valueOf(e.getMessage());
            if(sendStart!=0 && result.sendNs==0) result.sendNs=System.nanoTime()-sendStart;
            boolean overflow=e instanceof LiteRtLmJniException && (
                message.contains("Input token ids are too long. Exceeding the maximum number of tokens allowed:") ||
                message.contains("Prefill input length exceeds available state entries (remaining capacity:") ||
                message.contains("Chosen prefill work group size exceeds available state entries ("));
            result.inputFailure=overflow ? InputFailure.CONTEXT_OVERFLOW : InputFailure.NONE;
            result.status=overflow ? "UNKNOWN" : "ERROR";
            result.reason=overflow ? "context_overflow" : e.getClass().getSimpleName();
        }
        finally {
            long close=System.nanoTime(); try { conversation.close(); } catch(Exception ignored) { result.status="ERROR"; }
            result.closeNs=System.nanoTime()-close; result.totalNs=System.nanoTime()-start;
            result.pssKb=android.os.Debug.getPss();
        }
        return result;
    }
    /** Nonblocking atomic invalidation only; never touch native SDK from main/audio thread. */
    public void requestStop() { stopped.set(true); }
    private void cleanup() {
        if(prepared!=null) { try { prepared.close(); } catch(Exception ignored) {} prepared=null; }
        if(engine!=null) { try { engine.close(); } catch(Exception ignored) {} engine=null; }
    }
    @Override public void close() { owner(); stopped.set(true); cleanup(); }
}

