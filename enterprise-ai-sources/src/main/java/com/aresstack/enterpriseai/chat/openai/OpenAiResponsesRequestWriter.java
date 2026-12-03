package com.aresstack.enterpriseai.chat.openai;

import com.aresstack.enterpriseai.astu.chat.ChatImage;
import com.aresstack.enterpriseai.astu.chat.ChatMessage;
import com.aresstack.enterpriseai.astu.chat.ChatOptions;
import com.aresstack.enterpriseai.astu.chat.ChatRequest;
import com.aresstack.enterpriseai.astu.chat.ChatToolCall;
import com.aresstack.enterpriseai.astu.chat.ChatToolDefinition;
import com.aresstack.enterpriseai.chat.api.ChatCompletionException;
import com.aresstack.enterpriseai.chat.api.ChatErrorKind;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

/**
 * Baut den JSON-Body für {@code POST <baseUrl>/responses} (OpenAI-Responses-Schnittstelle) aus einem
 * {@link ChatRequest}. Paketintern; Gegenstück zu {@link OpenAiRequestWriter} für {@code /chat/completions}.
 *
 * <p>Warum es diese Schnittstelle gibt (Space Harvester, 03.12.2026): Über {@code /chat/completions} lieferte ein
 * vLLM-Dienst mit gpt-oss-120b einen erzeugten Werkzeugaufruf nicht aus (94 erzeugte Token, nur 134 Zeichen Gedanken
 * kamen an, {@code finish_reason=STOP}). vLLM baut die Antwort von {@code /responses} am Ende aus den vollständigen
 * Harmony-Nachrichten ({@code response.completed}); ein Aufruf hängt dort nicht davon ab, wie die Token im Stream
 * gebündelt waren.
 *
 * <p>Gesendet wird nur, was die Responses-Schnittstelle kennt: kein {@code top_k}, keine Penalties, kein {@code stop}.
 * {@code store=false}, damit der Dienst keinen Verlauf aufbewahrt; der Verlauf geht wie bei {@code /chat/completions}
 * jedes Mal vollständig mit.
 */
final class OpenAiResponsesRequestWriter {

    private final String defaultModel;
    private final DeveloperRolePolicy developerRolePolicy;

    OpenAiResponsesRequestWriter(String defaultModel, DeveloperRolePolicy developerRolePolicy) {
        this.defaultModel = defaultModel;
        this.developerRolePolicy = developerRolePolicy;
    }

    String write(ChatRequest request, boolean stream) {
        ChatOptions options = request.options();
        JsonObject body = new JsonObject();
        body.addProperty("model", options.model() != null ? options.model() : defaultModel);

        JsonArray input = new JsonArray();
        for (ChatMessage message : request.messages()) {
            String role = OpenAiRequestWriter.roleOf(message, developerRolePolicy);
            if ("tool".equals(role)) {
                JsonObject output = new JsonObject();
                output.addProperty("type", "function_call_output");
                output.addProperty("call_id", message.toolCallId());
                output.addProperty("output", message.content());
                input.add(output);
                continue;
            }
            if (!message.content().isEmpty() || !message.images().isEmpty() || !message.hasToolCalls()) {
                input.add(messageItem(role, message));
            }
            if (message.hasToolCalls()) {
                for (ChatToolCall call : message.toolCalls()) {
                    JsonObject item = new JsonObject();
                    item.addProperty("type", "function_call");
                    item.addProperty("call_id", call.id());
                    item.addProperty("name", call.name());
                    item.addProperty("arguments", call.argumentsJson() == null ? "" : call.argumentsJson());
                    input.add(item);
                }
            }
        }
        body.add("input", input);

        if (!request.tools().isEmpty()) {
            JsonArray tools = new JsonArray();
            for (ChatToolDefinition tool : request.tools()) {
                JsonObject entry = new JsonObject();
                entry.addProperty("type", "function");
                entry.addProperty("name", tool.name());
                entry.addProperty("description", tool.description());
                // Ohne Angabe macht OpenAI die Schemata strikt (jede Eigenschaft Pflicht); optionale Parameter wie bei
                // /chat/completions bleiben nur mit strict=false optional.
                entry.addProperty("strict", false);
                try {
                    entry.add("parameters", JsonParser.parseString(tool.parametersSchemaJson()));
                } catch (JsonParseException invalid) {
                    throw new ChatCompletionException(ChatErrorKind.INVALID_REQUEST,
                            "tool " + tool.name() + " has an invalid parameter schema");
                }
                tools.add(entry);
            }
            body.add("tools", tools);
        }

        body.addProperty("stream", stream);
        body.addProperty("store", false);
        if (options.temperature() != null) {
            body.addProperty("temperature", options.temperature());
        }
        if (options.topP() != null) {
            body.addProperty("top_p", options.topP());
        }
        if (options.maxTokens() != null) {
            body.addProperty("max_output_tokens", options.maxTokens());
        }
        if (options.endUserId() != null) {
            body.addProperty("user", options.endUserId());
        }
        if (options.reasoningEffort() != null) {
            JsonObject reasoning = new JsonObject();
            reasoning.addProperty("effort", options.reasoningEffort());
            body.add("reasoning", reasoning);
        }
        return body.toString();
    }

    /**
     * Eine Nachricht als {@code message}-Eintrag. Reiner Text geht als Zeichenkette ({@code content}); vLLM liest bei
     * einer Liste jedes Teil als Text, Bilder gehen deshalb nur dann als Liste mit {@code input_image}.
     */
    private static JsonObject messageItem(String role, ChatMessage message) {
        JsonObject item = new JsonObject();
        item.addProperty("type", "message");
        item.addProperty("role", role);
        if (message.images().isEmpty()) {
            item.addProperty("content", message.content());
            return item;
        }
        JsonArray parts = new JsonArray();
        if (!message.content().isEmpty()) {
            JsonObject text = new JsonObject();
            text.addProperty("type", "input_text");
            text.addProperty("text", message.content());
            parts.add(text);
        }
        for (ChatImage image : message.images()) {
            JsonObject part = new JsonObject();
            part.addProperty("type", "input_image");
            part.addProperty("image_url", "data:" + image.mediaType() + ";base64,"
                    + java.util.Base64.getEncoder().encodeToString(image.bytes()));
            parts.add(part);
        }
        item.add("content", parts);
        return item;
    }
}
