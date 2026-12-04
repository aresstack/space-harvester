package com.aresstack.enterpriseai.chat.openai;

import com.aresstack.enterpriseai.astu.chat.ChatFinishReason;
import com.aresstack.enterpriseai.astu.chat.ChatMessage;
import com.aresstack.enterpriseai.astu.chat.ChatOptions;
import com.aresstack.enterpriseai.astu.chat.ChatRequest;
import com.aresstack.enterpriseai.astu.chat.ChatToolCall;
import com.aresstack.enterpriseai.astu.chat.ChatToolDefinition;
import com.aresstack.enterpriseai.chat.api.ChatErrorKind;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static com.aresstack.enterpriseai.chat.openai.FakeOpenAiServer.data;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Chat über die Responses-Schnittstelle ({@code POST <baseUrl>/responses}). Anlass (Space Harvester, 03.12.2026): Über
 * {@code /chat/completions} kam ein von gpt-oss erzeugter Werkzeugaufruf beim Client nicht an; über {@code /responses}
 * stehen die Aufrufe vollständig in der fertigen Antwort. Erfundene Daten.
 */
public class OpenAiResponsesApiTest {

    private FakeOpenAiServer server;
    private OpenAiCompatibleChatAdapter adapter;

    @Before
    public void startServer() throws Exception {
        server = new FakeOpenAiServer();
        adapter = new OpenAiCompatibleChatAdapter(OpenAiCompatibleChatConfig.builder(server.baseUrl(), "gpt-oss")
                .bearerToken(OpenAiCompatibleChatConfig.TokenSource.fixed("sk-test")).readTimeoutMillis(10000)
                .responsesApi(true).build());
    }

    @After
    public void stopServer() {
        server.stop();
    }

    @Test
    public void theRequestGoesToResponsesWithInputItemsAndFlatTools() {
        OpenAiResponsesRequestWriter writer = new OpenAiResponsesRequestWriter("gpt-oss", DeveloperRolePolicy.REJECT);
        ChatRequest request = new ChatRequest(Arrays.asList(ChatMessage.system("Antworte auf Deutsch."),
                ChatMessage.user("Was steht im Anhang?"),
                ChatMessage.assistantToolCalls("", Collections.singletonList(
                        new ChatToolCall("call_1", "anhang_lesen", "{\"anhang\":\"Lauf.txt\"}"))),
                ChatMessage.tool("call_1", "Der Z-Lauf folgt den T-Läufen."),
                ChatMessage.assistant("Der Z-Lauf folgt den T-Läufen."),
                ChatMessage.user("Und danach?")),
                ChatOptions.builder().temperature(0.2).topK(40).maxTokens(512).stop(Collections.singletonList("x"))
                        .reasoningEffort("medium").build(),
                Collections.singletonList(new ChatToolDefinition("anhang_lesen", "Liest einen Anhang",
                        "{\"type\":\"object\",\"properties\":{\"anhang\":{\"type\":\"string\"}}}")));

        JsonObject body = JsonParser.parseString(writer.write(request, true)).getAsJsonObject();

        JsonArray input = body.getAsJsonArray("input");
        assertEquals(6, input.size());
        assertEquals("system", input.get(0).getAsJsonObject().get("role").getAsString());
        assertEquals("Was steht im Anhang?", input.get(1).getAsJsonObject().get("content").getAsString());
        JsonObject call = input.get(2).getAsJsonObject();
        assertEquals("function_call", call.get("type").getAsString());
        assertEquals("call_1", call.get("call_id").getAsString());
        assertEquals("anhang_lesen", call.get("name").getAsString());
        JsonObject output = input.get(3).getAsJsonObject();
        assertEquals("function_call_output", output.get("type").getAsString());
        assertEquals("call_1", output.get("call_id").getAsString());
        assertEquals("assistant", input.get(4).getAsJsonObject().get("role").getAsString());
        JsonObject tool = body.getAsJsonArray("tools").get(0).getAsJsonObject();
        assertEquals("function", tool.get("type").getAsString());
        assertEquals("anhang_lesen", tool.get("name").getAsString());
        assertTrue(tool.getAsJsonObject("parameters").has("properties"));
        assertFalse("optionale Parameter bleiben optional", tool.get("strict").getAsBoolean());
        assertEquals(512, body.get("max_output_tokens").getAsInt());
        assertEquals("medium", body.getAsJsonObject("reasoning").get("effort").getAsString());
        assertFalse(body.get("store").getAsBoolean());
        assertTrue(body.get("stream").getAsBoolean());
        for (String unknown : Arrays.asList("messages", "top_k", "stop", "max_tokens", "reasoning_effort",
                "stream_options")) {
            assertFalse(unknown + " gehört nicht zur Responses-Schnittstelle", body.has(unknown));
        }
    }

    @Test
    public void aCallStandsInTheFinishedResponseEvenIfTheStreamNeverShowedIt() throws Exception {
        server.respond(200, "text/event-stream",
                "event: response.created\n" + data("{\"type\":\"response.created\",\"response\":{\"status\":"
                        + "\"in_progress\",\"output\":[]}}"),
                data("{\"type\":\"response.reasoning_text.delta\",\"delta\":\"Let's open the file.\"}"),
                data("{\"type\":\"response.completed\",\"response\":{\"model\":\"gpt-oss-120b\",\"status\":"
                        + "\"completed\",\"output\":[{\"type\":\"reasoning\",\"content\":[{\"type\":\"reasoning_text\","
                        + "\"text\":\"Let's open the file.\"}]},{\"type\":\"function_call\",\"id\":\"fc_1\",\"call_id\":"
                        + "\"call_9\",\"name\":\"anhang_lesen\",\"arguments\":\"{\\\"anhang\\\":\\\"Lauf.txt\\\"}\"}],"
                        + "\"usage\":{\"input_tokens\":7956,\"output_tokens\":94,\"total_tokens\":8050}}}"));
        RecordingStreamListener listener = new RecordingStreamListener();

        adapter.stream(new ChatRequest(Collections.singletonList(ChatMessage.user("Lies den Anhang")), null),
                listener);
        listener.awaitTerminal();

        assertEquals(Arrays.asList("start", "reasoning:Let's open the file.", "complete"), listener.events());
        assertEquals(ChatFinishReason.TOOL_CALLS, listener.response.finishReason());
        ChatToolCall call = listener.response.message().toolCalls().get(0);
        assertEquals("call_9", call.id());
        assertEquals("anhang_lesen", call.name());
        assertEquals("{\"anhang\":\"Lauf.txt\"}", call.argumentsJson());
        assertEquals(94, listener.response.usage().completionTokens());
        assertEquals("/v1/responses", server.lastRequest().uri.getPath());
    }

    @Test
    public void aCallOnlyInTheSingleEventsIsStillDelivered() throws Exception {
        // Angelo 04.12.2026: über /responses kam kein Aufruf an. Ein Dienst, der den Aufruf nur in den Einzelereignissen
        // und nicht in response.completed führt, darf ihn nicht verlieren.
        server.respond(200, "text/event-stream",
                data("{\"type\":\"response.reasoning_text.delta\",\"delta\":\"Use anhang_lesen.\"}"),
                data("{\"type\":\"response.output_item.added\",\"item\":{\"type\":\"function_call\",\"id\":\"fc_1\","
                        + "\"call_id\":\"call_3\",\"name\":\"anhang_lesen\",\"arguments\":\"\"}}"),
                data("{\"type\":\"response.function_call_arguments.delta\",\"item_id\":\"fc_1\",\"delta\":\"{\\\"anhang\\\":\"}"),
                data("{\"type\":\"response.function_call_arguments.delta\",\"item_id\":\"fc_1\",\"delta\":\"\\\"a.md\\\"}\"}"),
                data("{\"type\":\"response.completed\",\"response\":{\"status\":\"completed\",\"output\":[]}}"));
        RecordingStreamListener listener = new RecordingStreamListener();

        adapter.stream(new ChatRequest(Collections.singletonList(ChatMessage.user("Lies den Anhang")), null),
                listener);
        listener.awaitTerminal();

        assertEquals(ChatFinishReason.TOOL_CALLS, listener.response.finishReason());
        ChatToolCall call = listener.response.message().toolCalls().get(0);
        assertEquals("call_3", call.id());
        assertEquals("anhang_lesen", call.name());
        assertEquals("{\"anhang\":\"a.md\"}", call.argumentsJson());
    }

    @Test
    public void aCallInTheFinishedItemEventCountsWithoutArgumentDeltas() throws Exception {
        server.respond(200, "text/event-stream",
                data("{\"type\":\"response.output_item.done\",\"item\":{\"type\":\"function_call\",\"id\":\"fc_2\","
                        + "\"call_id\":\"call_4\",\"name\":\"anhang_lesen\",\"arguments\":\"{}\"}}"),
                data("{\"type\":\"response.completed\",\"response\":{\"status\":\"completed\"}}"));
        RecordingStreamListener listener = new RecordingStreamListener();

        adapter.stream(new ChatRequest(Collections.singletonList(ChatMessage.user("Lies")), null), listener);
        listener.awaitTerminal();

        assertEquals("call_4", listener.response.message().toolCalls().get(0).id());
        assertEquals("{}", listener.response.message().toolCalls().get(0).argumentsJson());
    }

    @Test
    public void aCallCutOffByAnIncompleteResponseIsNotExecuted() throws Exception {
        server.respond(200, "text/event-stream",
                data("{\"type\":\"response.output_item.added\",\"item\":{\"type\":\"function_call\",\"id\":\"fc_5\","
                        + "\"call_id\":\"call_5\",\"name\":\"anhang_lesen\",\"arguments\":\"\"}}"),
                data("{\"type\":\"response.function_call_arguments.delta\",\"item_id\":\"fc_5\",\"delta\":\"{\\\"anh\"}"),
                data("{\"type\":\"response.incomplete\",\"response\":{\"status\":\"incomplete\","
                        + "\"incomplete_details\":{\"reason\":\"max_output_tokens\"},\"output\":[]}}"));
        RecordingStreamListener listener = new RecordingStreamListener();

        adapter.stream(new ChatRequest(Collections.singletonList(ChatMessage.user("Lies")), null), listener);
        listener.awaitTerminal();

        assertEquals(ChatFinishReason.LENGTH, listener.response.finishReason());
        assertFalse(listener.response.message().hasToolCalls());
    }

    @Test
    public void textArrivesAsDeltasAndOnlyOnce() throws Exception {
        server.respond(200, "text/event-stream",
                data("{\"type\":\"response.output_text.delta\",\"delta\":\"Hal\"}"),
                data("{\"type\":\"response.output_text.delta\",\"delta\":\"lo\"}"),
                data("{\"type\":\"response.completed\",\"response\":{\"status\":\"completed\",\"output\":[{\"type\":"
                        + "\"message\",\"role\":\"assistant\",\"content\":[{\"type\":\"output_text\",\"text\":"
                        + "\"Hallo\"}]}]}}"));
        RecordingStreamListener listener = new RecordingStreamListener();

        adapter.stream(new ChatRequest(Collections.singletonList(ChatMessage.user("Hi")), null), listener);
        listener.awaitTerminal();

        assertEquals(Arrays.asList("start", "delta:Hal", "delta:lo", "complete"), listener.events());
        assertEquals("Hallo", listener.response.content());
        assertEquals(ChatFinishReason.STOP, listener.response.finishReason());
    }

    @Test
    public void textOnlyInTheFinishedResponseIsStillDelivered() throws Exception {
        server.respond(200, "text/event-stream",
                data("{\"type\":\"response.completed\",\"response\":{\"status\":\"completed\",\"output\":[{\"type\":"
                        + "\"message\",\"content\":[{\"type\":\"output_text\",\"text\":\"Am Stück\"}]}]}}"));
        RecordingStreamListener listener = new RecordingStreamListener();

        adapter.stream(new ChatRequest(Collections.singletonList(ChatMessage.user("Hi")), null), listener);
        listener.awaitTerminal();

        assertEquals(Arrays.asList("start", "delta:Am Stück", "complete"), listener.events());
    }

    @Test
    public void aRefusalOfTheServiceIsDeliveredAsText() throws Exception {
        server.respond(200, "text/event-stream",
                data("{\"type\":\"response.refusal.delta\",\"delta\":\"Dazu kann ich nichts sagen.\"}"),
                data("{\"type\":\"response.completed\",\"response\":{\"status\":\"completed\",\"output\":[{\"type\":"
                        + "\"message\",\"content\":[{\"type\":\"refusal\",\"refusal\":\"Dazu kann ich nichts sagen.\"}]}]}}"));
        RecordingStreamListener listener = new RecordingStreamListener();

        adapter.stream(new ChatRequest(Collections.singletonList(ChatMessage.user("Hi")), null), listener);
        listener.awaitTerminal();

        assertEquals(Arrays.asList("start", "delta:Dazu kann ich nichts sagen.", "complete"), listener.events());
        assertEquals("Dazu kann ich nichts sagen.", listener.response.content());
    }

    @Test
    public void anIncompleteResponseAtTheTokenLimitEndsWithLength() throws Exception {
        server.respond(200, "text/event-stream",
                data("{\"type\":\"response.incomplete\",\"response\":{\"status\":\"incomplete\","
                        + "\"incomplete_details\":{\"reason\":\"max_output_tokens\"},\"output\":[]}}"));
        RecordingStreamListener listener = new RecordingStreamListener();

        adapter.stream(new ChatRequest(Collections.singletonList(ChatMessage.user("Hi")), null), listener);
        listener.awaitTerminal();

        assertEquals(ChatFinishReason.LENGTH, listener.response.finishReason());
    }

    @Test
    public void aFailedResponseIsAProviderErrorWithItsMessage() throws Exception {
        server.respond(200, "text/event-stream",
                data("{\"type\":\"response.failed\",\"response\":{\"status\":\"failed\",\"error\":{\"code\":"
                        + "\"server_error\",\"message\":\"Modell überlastet\"}}}"));
        RecordingStreamListener listener = new RecordingStreamListener();

        adapter.stream(new ChatRequest(Collections.singletonList(ChatMessage.user("Hi")), null), listener);
        listener.awaitTerminal();

        assertEquals(ChatErrorKind.PROVIDER_ERROR, listener.error.kind());
        assertTrue(listener.error.getMessage(), listener.error.getMessage().contains("Modell überlastet"));
    }

    @Test
    public void aStreamWithoutTheFinishedResponseIsATransportError() throws Exception {
        server.respond(200, "text/event-stream",
                data("{\"type\":\"response.output_text.delta\",\"delta\":\"halb\"}"));
        RecordingStreamListener listener = new RecordingStreamListener();

        adapter.stream(new ChatRequest(Collections.singletonList(ChatMessage.user("Hi")), null), listener);
        listener.awaitTerminal();

        assertEquals(ChatErrorKind.TRANSPORT, listener.error.kind());
    }

    @Test
    public void aRequestWithImagesStillGoesToChatCompletions() {
        // Angelo 04.12.2026: Der Server lehnte input_image über /responses mit HTTP 400 ab, image_url über
        // /chat/completions wertete er aus.
        server.respond(200, "application/json", "{\"choices\":[{\"index\":0,\"finish_reason\":\"stop\","
                + "\"message\":{\"role\":\"assistant\",\"content\":\"Eine Collage\"}}]}");

        assertEquals("Eine Collage", adapter.complete(new ChatRequest(Collections.singletonList(
                ChatMessage.userWithImages("Was ist zu sehen?", Collections.singletonList(
                        new com.aresstack.enterpriseai.astu.chat.ChatImage("image/png", new byte[] {1, 2, 3})))),
                null)).content());
        assertEquals("/v1/chat/completions", server.lastRequest().uri.getPath());
        JsonObject body = JsonParser.parseString(server.lastRequest().bodyText()).getAsJsonObject();
        assertTrue(body.has("messages"));
        assertTrue(server.lastRequest().bodyText().contains("image_url"));
        assertFalse(body.has("input"));
    }

    @Test
    public void withTheImageSwitchImagesGoToResponsesToo() {
        OpenAiCompatibleChatAdapter images = new OpenAiCompatibleChatAdapter(OpenAiCompatibleChatConfig.builder(
                server.baseUrl(), "gpt-oss").readTimeoutMillis(10000).responsesApi(true).responsesApiImages(true)
                .build());
        server.respond(200, "application/json", "{\"status\":\"completed\",\"output\":[{\"type\":\"message\","
                + "\"content\":[{\"type\":\"output_text\",\"text\":\"Eine Collage\"}]}]}");

        assertEquals("Eine Collage", images.complete(new ChatRequest(Collections.singletonList(
                ChatMessage.userWithImages("Was ist zu sehen?", Collections.singletonList(
                        new com.aresstack.enterpriseai.astu.chat.ChatImage("image/png", new byte[] {1, 2, 3})))),
                null)).content());
        assertEquals("/v1/responses", server.lastRequest().uri.getPath());
        assertTrue(server.lastRequest().bodyText().contains("input_image"));
    }

    @Test
    public void withoutStreamingTheWholeResponseIsRead() {
        server.respond(200, "application/json", "{\"status\":\"completed\",\"output\":[{\"type\":\"message\","
                + "\"content\":[{\"type\":\"output_text\",\"text\":\"Fertig\"}]}],\"usage\":{\"input_tokens\":3,"
                + "\"output_tokens\":1,\"total_tokens\":4}}");

        assertEquals("Fertig", adapter.complete(new ChatRequest(Collections.singletonList(ChatMessage.user("x")),
                null)).content());
        assertFalse(JsonParser.parseString(server.lastRequest().bodyText()).getAsJsonObject().get("stream")
                .getAsBoolean());
    }
}
