package com.aresstack.enterpriseai.chat.openai;

import com.aresstack.enterpriseai.astu.chat.ChatFinishReason;
import com.aresstack.enterpriseai.astu.chat.ChatMessage;
import com.aresstack.enterpriseai.astu.chat.ChatResponse;
import com.aresstack.enterpriseai.astu.chat.ChatToolCall;
import com.aresstack.enterpriseai.astu.chat.ChatUsage;
import com.aresstack.enterpriseai.chat.api.ChatCompletionException;
import com.aresstack.enterpriseai.chat.api.ChatErrorKind;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Liest Antworten und Stream-Ereignisse der Responses-Schnittstelle ({@code POST <baseUrl>/responses}). Paketintern;
 * Gegenstück zu {@link OpenAiResponseParser}.
 *
 * <p>Text und Gedanken kommen als Deltas ({@code response.output_text.delta} bzw. {@code response.refusal.delta},
 * {@code response.reasoning_text.delta}
 * bzw. {@code response.reasoning_summary_text.delta}). Werkzeugaufrufe, Tokenzahlen und Abschlussgrund stammen allein
 * aus der fertigen Antwort ({@code response.completed}/{@code response.incomplete}): Dort stehen die vollständigen
 * {@code function_call}-Einträge, unabhängig davon, wie der Dienst die Token im Stream gebündelt hat.
 */
final class OpenAiResponsesParser {

    /** Ein Ereignis des Streams; höchstens eines der Felder ist gesetzt. */
    static final class Event {
        final String text;
        final String reasoning;
        final ChatResponse completed;

        Event(String text, String reasoning, ChatResponse completed) {
            this.text = text;
            this.reasoning = reasoning;
            this.completed = completed;
        }
    }

    private static final Event NOTHING = new Event(null, null, null);

    /** Liest die JSON-Daten eines SSE-Ereignisses; Fehlerereignisse werden zur Ausnahme. */
    Event parseEvent(String json) {
        JsonObject root = OpenAiResponseParser.parseObject(json);
        String type = OpenAiResponseParser.string(root, "type");
        if (type == null) {
            return NOTHING;
        }
        if ("response.output_text.delta".equals(type) || "response.refusal.delta".equals(type)) {
            return new Event(OpenAiResponseParser.string(root, "delta"), null, null);
        }
        if ("response.reasoning_text.delta".equals(type) || "response.reasoning_summary_text.delta".equals(type)
                || "response.reasoning.delta".equals(type)) {
            return new Event(null, OpenAiResponseParser.string(root, "delta"), null);
        }
        if ("response.completed".equals(type) || "response.incomplete".equals(type)) {
            JsonObject response = OpenAiResponseParser.object(root, "response");
            if (response == null) {
                throw new ChatCompletionException(ChatErrorKind.PROTOCOL, type + " without response");
            }
            return new Event(null, null, parseResponse(response));
        }
        if ("response.failed".equals(type)) {
            JsonObject response = OpenAiResponseParser.object(root, "response");
            throw providerError(response == null ? null : errorOf(response));
        }
        if ("error".equals(type)) {
            String message = OpenAiResponseParser.string(root, "message");
            throw providerError(message != null ? message : errorOf(root));
        }
        return NOTHING;
    }

    /** Liest eine vollständige Antwort (Body ohne Streaming oder {@code response} des Abschlussereignisses). */
    ChatResponse parseResponse(JsonObject response) {
        if ("failed".equals(OpenAiResponseParser.string(response, "status"))) {
            throw providerError(errorOf(response));
        }
        StringBuilder text = new StringBuilder();
        List<ChatToolCall> calls = new ArrayList<ChatToolCall>();
        JsonElement output = response.get("output");
        if (output != null && output.isJsonArray()) {
            JsonArray items = output.getAsJsonArray();
            for (int i = 0; i < items.size(); i++) {
                if (!items.get(i).isJsonObject()) {
                    continue;
                }
                JsonObject item = items.get(i).getAsJsonObject();
                String type = OpenAiResponseParser.string(item, "type");
                if ("function_call".equals(type)) {
                    String name = OpenAiResponseParser.string(item, "name");
                    if (name == null || name.isEmpty()) {
                        continue;
                    }
                    String id = OpenAiResponseParser.string(item, "call_id");
                    if (id == null) {
                        id = OpenAiResponseParser.string(item, "id");
                    }
                    String arguments = OpenAiResponseParser.string(item, "arguments");
                    calls.add(new ChatToolCall(id, name, arguments == null ? "" : arguments));
                } else if ("message".equals(type)) {
                    appendText(item, text);
                }
            }
        }
        ChatMessage message = calls.isEmpty() ? ChatMessage.assistant(text.toString())
                : ChatMessage.assistantToolCalls(text.toString(), calls);
        return new ChatResponse(message, finishReason(response, !calls.isEmpty()), usage(response),
                OpenAiResponseParser.string(response, "model"));
    }

    private static void appendText(JsonObject item, StringBuilder text) {
        JsonElement content = item.get("content");
        if (content == null || !content.isJsonArray()) {
            return;
        }
        JsonArray parts = content.getAsJsonArray();
        for (int i = 0; i < parts.size(); i++) {
            if (!parts.get(i).isJsonObject()) {
                continue;
            }
            JsonObject part = parts.get(i).getAsJsonObject();
            String partType = OpenAiResponseParser.string(part, "type");
            // Eine Ablehnung des Dienstes ist sichtbarer Antworttext, keine leere Antwort.
            if ("output_text".equals(partType) || "refusal".equals(partType)) {
                String value = OpenAiResponseParser.string(part, "output_text".equals(partType) ? "text" : "refusal");
                if (value != null) {
                    text.append(value);
                }
            }
        }
    }

    private static ChatFinishReason finishReason(JsonObject response, boolean calls) {
        if ("incomplete".equals(OpenAiResponseParser.string(response, "status"))) {
            JsonObject details = OpenAiResponseParser.object(response, "incomplete_details");
            String reason = details == null ? null : OpenAiResponseParser.string(details, "reason");
            if ("max_output_tokens".equals(reason)) {
                return ChatFinishReason.LENGTH;
            }
            if ("content_filter".equals(reason)) {
                return ChatFinishReason.CONTENT_FILTER;
            }
            return ChatFinishReason.UNKNOWN;
        }
        return calls ? ChatFinishReason.TOOL_CALLS : ChatFinishReason.STOP;
    }

    private static ChatUsage usage(JsonObject response) {
        JsonObject usage = OpenAiResponseParser.object(response, "usage");
        if (usage == null) {
            return ChatUsage.notReported();
        }
        int input = OpenAiResponseParser.integer(usage, "input_tokens");
        int output = OpenAiResponseParser.integer(usage, "output_tokens");
        int total = OpenAiResponseParser.integer(usage, "total_tokens");
        if (input <= 0 && output <= 0 && total <= 0) {
            return ChatUsage.notReported();
        }
        return ChatUsage.of(Math.max(input, 0), Math.max(output, 0), Math.max(total, 0));
    }

    /** Meldung aus {@code error} ({@code {"message":…,"code":…}} oder Text) eines Objekts, sonst {@code null}. */
    private static String errorOf(JsonObject parent) {
        JsonElement error = parent.get("error");
        if (error == null || error.isJsonNull()) {
            return null;
        }
        JsonObject wrapper = new JsonObject();
        wrapper.add("error", error);
        return OpenAiResponseParser.errorMessage(wrapper.toString());
    }

    private static ChatCompletionException providerError(String message) {
        return new ChatCompletionException(ChatErrorKind.PROVIDER_ERROR,
                "provider reported an error: " + OpenAiErrors.shorten(message == null ? "unknown" : message));
    }
}
