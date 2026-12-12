package com.bobbuy.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import javax.imageio.ImageIO;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LlmGatewayPinnedTest {
    private static final URI NODE=URI.create("https://ccnode.briconbric.com:49530/v1");
    static class Fake extends LlmGateway {
        final List<URI> targets=new ArrayList<>();String payload;String models="{\"data\":[{\"id\":\"fixture-model\",\"capabilities\":{\"vision\":true}}]}";
        String raw="{\"model\":\"fixture-model\",\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"content\":\"{}\"}}]}";
        String transportFailure;
        Fake(){this(NODE.toString(),"synthetic-test-key");}
        Fake(String url,String key){super(new ObjectMapper(),"http://must-not-use-main.invalid","must-not-use-main","openai-compatible","must-not-run-cli",1,url,"fixture-model",key,1,"","","","",200000,"",1,"http://must-not-use-edge.invalid","must-not-use-edge","");}
        @Override public Optional<String> generate(String prompt,String model,List<String> images){throw new AssertionError("legacy fallback called");}
        @Override protected String exchangePinnedJson(URI target,String key,String body){
            targets.add(target);assertEquals("synthetic-test-key",key);if(transportFailure!=null)throw new PinnedFailure(transportFailure);
            if(body==null)return models;payload=body;return raw;
        }
    }
    @Test void configurationIsMetadataOnlyAndWrongNodeFailsBeforeNetwork(){
        var gateway=new Fake();assertTrue(gateway.pinnedConfiguration(NODE).ready());assertTrue(gateway.targets.isEmpty());
        assertEquals("ai.pinned_endpoint",assertThrows(LlmGateway.PinnedFailure.class,()->gateway.generatePinned(URI.create("https://other.invalid/v1"),"{}",List.of())).getMessage());assertTrue(gateway.targets.isEmpty());
        assertFalse(new Fake("https://other.invalid/v1","synthetic-test-key").pinnedConfiguration(NODE).ready());
        assertFalse(new Fake(NODE.toString(),"").pinnedConfiguration(NODE).ready());
    }
    @Test void exactModelDiscoveryAndOneV1PathAndUnknownUsageRemainUnknown(){
        var gateway=new Fake();var result=gateway.generatePinned(NODE,"Return JSON",List.of());
        assertEquals(List.of(URI.create(NODE+"/models"),URI.create(NODE+"/chat/completions")),gateway.targets);
        assertEquals(NODE,result.endpoint());assertEquals("fixture-model",result.model());assertNull(result.promptTokens());assertNull(result.completionTokens());
        assertFalse(gateway.payload.contains("synthetic-test-key"));gateway.generatePinned(NODE,"Again",List.of());
        assertEquals(3,gateway.targets.size()); // one short-lived discovery cache, two actual completions
    }
    @Test void actualImageStaysOnPinnedChatRouteAndRequiresDiscoveredVision(){
        var gateway=new Fake();gateway.generatePinned(NODE,"Inspect pixels",List.of(new LlmGateway.PinnedImage("image/png",new byte[]{1,2,3})));
        assertTrue(gateway.payload.contains("data:image/png;base64,AQID"));assertFalse(gateway.payload.contains("must-not-use-edge"));
        var denied=new Fake();denied.models="{\"data\":[{\"id\":\"fixture-model\",\"supports_vision\":false}]}";
        assertEquals("ai.pinned_vision_unattested",assertThrows(LlmGateway.PinnedFailure.class,()->denied.generatePinned(NODE,"Inspect",List.of(new LlmGateway.PinnedImage("image/png",new byte[]{1})))).getMessage());assertEquals(1,denied.targets.size());
    }
    @Test void missingVisionMetadataRequiresVerifiedSyntheticPixelsBeforeSendingPrivatePhoto(){
        var image = new LlmGateway.PinnedImage("image/png", new byte[]{1,2,3});
        var blind = new Fake();
        blind.models = "{\"data\":[{\"id\":\"fixture-model\"}]}";
        assertEquals("ai.pinned_vision_unattested", assertThrows(LlmGateway.PinnedFailure.class,
                () -> blind.generatePinned(NODE,"Private intake",List.of(image))).getMessage());
        assertEquals(2, blind.targets.size());
        assertFalse(blind.payload.contains("Private intake"));
        assertFalse(blind.payload.contains("AQID"));

        var mapper = new ObjectMapper();
        var seeing = new Fake() {
            @Override protected String exchangePinnedJson(URI target,String key,String body) {
                String response = super.exchangePinnedJson(target,key,body);
                if (body == null || !body.contains("eight colored squares")) return response;
                try {
                    var content = mapper.readTree(body).path("messages").path(1).path("content");
                    String base64 = content.path(1).path("image_url").path("url").asText().split(",",2)[1];
                    var pixels = ImageIO.read(new ByteArrayInputStream(Base64.getDecoder().decode(base64)));
                    var names = Map.of(0xff0000,"red",0x00ff00,"green",0x0000ff,"blue",
                            0xffff00,"yellow",0x00ffff,"cyan",0xff00ff,"magenta");
                    var colors = new ArrayList<String>();
                    for (int index = 0; index < 8; index++) colors.add(names.get(pixels.getRGB(80 * index + 40,40) & 0xffffff));
                    return mapper.writeValueAsString(Map.of("model","fixture-model","choices",List.of(Map.of(
                            "finish_reason","stop","message",Map.of("content",mapper.writeValueAsString(Map.of("colors",colors)))))));
                } catch (Exception error) {
                    throw new AssertionError(error);
                }
            }
        };
        seeing.models = blind.models;
        seeing.generatePinned(NODE,"Private intake",List.of(image));
        assertEquals(3, seeing.targets.size());
        assertTrue(seeing.payload.contains("Private intake"));
        seeing.generatePinned(NODE,"Private intake",List.of(image));
        assertEquals(4, seeing.targets.size());
    }
    @Test void unsupportedOrAmbiguousModelNeverCallsCompletion(){
        var absent=new Fake();absent.models="{\"data\":[{\"id\":\"different\"}]}";
        assertEquals("ai.pinned_model_unavailable",assertThrows(LlmGateway.PinnedFailure.class,()->absent.generatePinned(NODE,"Return",List.of())).getMessage());assertEquals(1,absent.targets.size());
        var duplicate=new Fake();duplicate.models="{\"data\":[{\"id\":\"fixture-model\"},{\"id\":\"fixture-model\"}]}";
        assertEquals("ai.pinned_models_protocol",assertThrows(LlmGateway.PinnedFailure.class,()->duplicate.generatePinned(NODE,"Return",List.of())).getMessage());
    }
    @Test void completionMustAttestSameModelAndCompleteJsonObject(){
        var wrong=new Fake();wrong.raw=wrong.raw.replace("fixture-model","different");
        assertEquals("ai.pinned_response_model_mismatch",assertThrows(LlmGateway.PinnedFailure.class,()->wrong.generatePinned(NODE,"Return",List.of())).getMessage());
        var partial=new Fake();partial.raw=partial.raw.replace("\"stop\"","\"length\"");
        assertEquals("ai.pinned_incomplete_response",assertThrows(LlmGateway.PinnedFailure.class,()->partial.generatePinned(NODE,"Return",List.of())).getMessage());
        var nonObject=new Fake();nonObject.raw=nonObject.raw.replace("\"{}\"","\"[]\"");
        assertEquals("ai.pinned_json_object_required",assertThrows(LlmGateway.PinnedFailure.class,()->nonObject.generatePinned(NODE,"Return",List.of())).getMessage());
    }
    @Test void redirectRateAndTransportFailureNeverInvokeFallbackOrPrintBody(){
        for(String code:List.of("ai.pinned_redirect_blocked","ai.pinned_rate_limited","ai.pinned_http_failure")){
            var gateway=new Fake();gateway.transportFailure=code;
            assertEquals(code,assertThrows(LlmGateway.PinnedFailure.class,()->gateway.generatePinned(NODE,"Return",List.of())).getMessage());assertEquals(1,gateway.targets.size());
        }
    }
    @Test void imageAndPromptBudgetsRejectBeforeCompletion(){
        var gateway=new Fake();assertThrows(LlmGateway.PinnedFailure.class,()->gateway.generatePinned(NODE,"x".repeat(100001),List.of()));assertTrue(gateway.targets.isEmpty());
        var image=new LlmGateway.PinnedImage("image/png",new byte[]{1});assertThrows(LlmGateway.PinnedFailure.class,()->gateway.generatePinned(NODE,"Return",List.of(image,image,image,image,image)));assertTrue(gateway.targets.isEmpty());
    }
    @Test void savedSettingsOnTheRequiredNodeReplaceThePinnedModelWithoutDecryptingDuringMetadata(){
        var gateway=new Fake();
        gateway.models="{\"data\":[{\"id\":\"gpt-6.3-astra\",\"capabilities\":{\"vision\":true}}]}";
        gateway.raw=gateway.raw.replace("fixture-model","gpt-6.3-astra");
        var settings=mock(AiSystemSettingsService.class);
        when(settings.savedSelection()).thenReturn(Optional.of(new AiSystemSettingsService.Selection(NODE,"gpt-6.3-astra",true)));
        when(settings.runtime()).thenReturn(new AiSystemSettingsService.Runtime(NODE,"gpt-6.3-astra",Optional.of("synthetic-test-key"),2,true));
        gateway.setAiSystemSettings(settings);
        var configuration=gateway.pinnedConfiguration(NODE);
        assertTrue(configuration.ready());assertEquals("gpt-6.3-astra",configuration.model());
        verify(settings,never()).runtime();
        var result=gateway.generatePinned(NODE,"Return JSON",List.of());
        assertEquals("gpt-6.3-astra",result.model());assertTrue(gateway.payload.contains("\"model\":\"gpt-6.3-astra\""));
    }
    @Test void savedSettingsOnAnotherEndpointDoNotRetargetThePinnedNode(){
        var gateway=new Fake();var settings=mock(AiSystemSettingsService.class);
        when(settings.savedSelection()).thenReturn(Optional.of(new AiSystemSettingsService.Selection(URI.create("https://other.example/v1"),"other-model",true)));
        gateway.setAiSystemSettings(settings);
        assertEquals("fixture-model",gateway.pinnedConfiguration(NODE).model());
        assertEquals("fixture-model",gateway.generatePinned(NODE,"Return JSON",List.of()).model());
        verify(settings,never()).runtime();
    }
    @Test void actualSubscriberCancelsOversizedBodiesAndImageBytesCannotMutate() throws Exception {
        var type=Class.forName("com.bobbuy.service.LlmGateway$LimitedJsonSubscriber");var constructor=type.getDeclaredConstructor();constructor.setAccessible(true);
        @SuppressWarnings("unchecked") var subscriber=(java.net.http.HttpResponse.BodySubscriber<byte[]>)constructor.newInstance();
        var cancelled=new java.util.concurrent.atomic.AtomicBoolean();
        subscriber.onSubscribe(new java.util.concurrent.Flow.Subscription(){public void request(long n){}public void cancel(){cancelled.set(true);}});
        subscriber.onNext(List.of(java.nio.ByteBuffer.wrap(new byte[2*1024*1024+1])));
        var failure=assertThrows(java.util.concurrent.ExecutionException.class,()->subscriber.getBody().toCompletableFuture().get());
        assertTrue(cancelled.get());assertEquals("ai.pinned_response_budget",failure.getCause().getMessage());
        byte[] bytes={1,2};var image=new LlmGateway.PinnedImage("image/png",bytes);bytes[0]=9;assertEquals(1,image.bytes()[0]);byte[] exposed=image.bytes();exposed[0]=8;assertEquals(1,image.bytes()[0]);
    }
}
