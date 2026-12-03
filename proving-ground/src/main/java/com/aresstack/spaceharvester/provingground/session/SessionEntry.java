package com.aresstack.spaceharvester.provingground.session;

import com.aresstack.spaceharvester.provingground.model.TestStep;
import com.google.gson.JsonObject;

/**
 * One line of a session log (ADR 0050 section 8, task 3): every entry carries times of the session's one clock, in
 * milliseconds since 1970 ({@code at}, a remark {@code start} and {@code end}).
 *
 * <ul>
 *   <li>{@link Started}: website and role of the session.</li>
 *   <li>{@link Action}: one recorded step as Playwright reported it (its {@code ActionInContext} with code and page
 *       state) and the address its page showed then; a step reported again (a popup attached to it) comes again with
 *       the same {@code stepId}.</li>
 *   <li>{@link Feedback}: passed or failed, with the reason as text.</li>
 *   <li>{@link Remark}: text with start and end (typed, or spoken and recognized; no sound is kept).</li>
 *   <li>{@link Ended}: the tester ended the session.</li>
 * </ul>
 * Raw material, not a source of tests: it is never played.
 */
public sealed interface SessionEntry {

    /** When the entry happened (a remark: when it began). */
    long at();

    JsonObject toJson();

    record Started(long at, String website, String role) implements SessionEntry {
        @Override
        public JsonObject toJson() {
            JsonObject json = typed("start", at);
            put(json, "website", website);
            put(json, "role", role);
            return json;
        }
    }

    record Action(long at, TestStep step, String url) implements SessionEntry {

        public Action(long at, TestStep step) {
            this(at, step, null);
        }

        @Override
        public JsonObject toJson() {
            JsonObject json = typed("action", at);
            put(json, "url", url);
            json.add("step", step.toJson());
            return json;
        }
    }

    record Feedback(long at, boolean passed, String reason) implements SessionEntry {
        @Override
        public JsonObject toJson() {
            JsonObject json = typed("feedback", at);
            json.addProperty("passed", passed);
            put(json, "reason", reason);
            return json;
        }
    }

    record Remark(long at, long end, String text, boolean spoken) implements SessionEntry {
        @Override
        public JsonObject toJson() {
            JsonObject json = typed("remark", at);
            json.addProperty("end", end);
            put(json, "text", text);
            json.addProperty("spoken", spoken);
            return json;
        }
    }

    record Ended(long at) implements SessionEntry {
        @Override
        public JsonObject toJson() {
            return typed("end", at);
        }
    }

    /** The entry of one line; throws on a line that is no entry. */
    static SessionEntry of(JsonObject json) {
        String type = string(json, "type");
        long at = json.has("at") ? json.get("at").getAsLong() : 0;
        return switch (type == null ? "" : type) {
            case "start" -> new Started(at, string(json, "website"), string(json, "role"));
            case "action" -> new Action(at, TestStep.of(json.getAsJsonObject("step")), string(json, "url"));
            case "feedback" -> new Feedback(at, json.has("passed") && json.get("passed").getAsBoolean(),
                    string(json, "reason"));
            case "remark" -> new Remark(at, json.has("end") ? json.get("end").getAsLong() : at,
                    string(json, "text"), json.has("spoken") && json.get("spoken").getAsBoolean());
            case "end" -> new Ended(at);
            default -> throw new IllegalArgumentException("Kein Eintrag eines Sitzungsprotokolls: " + type);
        };
    }

    private static JsonObject typed(String type, long at) {
        JsonObject json = new JsonObject();
        json.addProperty("type", type);
        json.addProperty("at", at);
        return json;
    }

    private static void put(JsonObject json, String name, String value) {
        if (value != null) {
            json.addProperty(name, value);
        }
    }

    private static String string(JsonObject json, String name) {
        return json.has(name) && json.get(name).isJsonPrimitive() ? json.get(name).getAsString() : null;
    }
}
