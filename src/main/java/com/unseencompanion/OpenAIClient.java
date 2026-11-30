package com.unseencompanion;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Minimal client for the OpenAI Responses API with a function-calling loop.
 * Runs entirely off the server thread; tool calls are handed to a {@link ToolCaller} that hops onto it.
 * Stateless (store=false): all output items, including encrypted reasoning, are fed back as input.
 */
public final class OpenAIClient {
    public interface ToolCaller {
        String call(String name, JsonObject args) throws Exception;
    }

    public record Result(String text, String model, int toolCalls) {}

    public static final class ApiException extends Exception {
        public final int status;
        public final String body;

        ApiException(int status, String message, String body) {
            super(message);
            this.status = status;
            this.body = body == null ? "" : body;
        }
    }

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(20))
            .version(HttpClient.Version.HTTP_1_1)
            .build();

    /** Set when the API rejects our reasoning parameters, so we stop sending them this session. */
    private volatile boolean reasoningRejected = false;

    public Result run(String instructions, JsonArray input, JsonArray tools, ToolCaller caller) throws Exception {
        String apiKey = CompanionConfig.apiKey();
        if (apiKey.isEmpty()) throw new ApiException(0, "No OpenAI API key configured", "");
        String model = CompanionConfig.MODEL.get().trim();
        String effort = CompanionConfig.REASONING_EFFORT.get().trim().toLowerCase(Locale.ROOT);
        int maxRounds = CompanionConfig.MAX_TOOL_ROUNDS.get();
        int toolCalls = 0;
        String servedModel = model;

        for (int round = 0; round <= maxRounds; round++) {
            boolean finalRound = round == maxRounds;
            boolean useReasoning = !effort.isEmpty() && !effort.equals("off") && !reasoningRejected;

            JsonObject body = new JsonObject();
            body.addProperty("model", model);
            body.addProperty("instructions", instructions);
            body.add("input", input);
            body.addProperty("store", false);
            body.addProperty("max_output_tokens", CompanionConfig.MAX_OUTPUT_TOKENS.get());
            if (tools.size() > 0) {
                body.add("tools", tools);
                body.addProperty("tool_choice", finalRound ? "none" : "auto");
            }
            if (useReasoning) {
                JsonObject reasoning = new JsonObject();
                reasoning.addProperty("effort", effort);
                body.add("reasoning", reasoning);
                JsonArray include = new JsonArray();
                include.add("reasoning.encrypted_content");
                body.add("include", include);
            }

            UnseenCompanion.LOGGER.info("[UnseenCompanion] API request: model={}, reasoning={}, round={}, inputItems={}",
                    model, useReasoning ? effort : "(not sent)", round, input.size());

            JsonObject resp;
            try {
                resp = post(apiKey, body);
            } catch (ApiException e) {
                String lower = e.body.toLowerCase(Locale.ROOT);
                if (useReasoning && e.status == 400 && (lower.contains("reasoning") || lower.contains("include"))) {
                    reasoningRejected = true;
                    UnseenCompanion.LOGGER.warn("[UnseenCompanion] Model {} rejected reasoning settings ({}); retrying without them for this session.",
                            model, e.getMessage());
                    round--;
                    continue;
                }
                throw e;
            }

            if (resp.has("model")) servedModel = resp.get("model").getAsString();
            StringBuilder text = new StringBuilder();
            List<JsonObject> calls = new ArrayList<>();
            JsonArray output = resp.has("output") && resp.get("output").isJsonArray() ? resp.getAsJsonArray("output") : new JsonArray();
            for (JsonElement el : output) {
                if (!el.isJsonObject()) continue;
                JsonObject item = el.getAsJsonObject();
                input.add(item);
                String type = str(item, "type");
                if ("function_call".equals(type)) {
                    calls.add(item);
                } else if ("message".equals(type) && item.has("content")) {
                    for (JsonElement c : item.getAsJsonArray("content")) {
                        JsonObject co = c.getAsJsonObject();
                        String ct = str(co, "type");
                        if ("output_text".equals(ct)) text.append(str(co, "text"));
                        else if ("refusal".equals(ct)) text.append(str(co, "refusal"));
                    }
                }
            }

            UnseenCompanion.LOGGER.info("[UnseenCompanion] API response: model={}, status={}, toolCalls={}, usage={}",
                    servedModel, str(resp, "status"), calls.size(), resp.has("usage") ? resp.get("usage").toString() : "?");

            if (calls.isEmpty() || finalRound) {
                if (text.length() == 0 && "incomplete".equals(str(resp, "status"))) {
                    String reason = resp.has("incomplete_details") && resp.get("incomplete_details").isJsonObject()
                            ? str(resp.getAsJsonObject("incomplete_details"), "reason") : "unknown";
                    throw new ApiException(0, "The model ran out of room before replying (" + reason
                            + "). Try raising maxOutputTokens or lowering reasoningEffort.", "");
                }
                return new Result(text.toString().trim(), servedModel, toolCalls);
            }

            for (JsonObject call : calls) {
                String name = str(call, "name");
                String argStr = str(call, "arguments");
                JsonObject args;
                try {
                    JsonElement parsed = JsonParser.parseString(argStr.isEmpty() ? "{}" : argStr);
                    args = parsed.isJsonObject() ? parsed.getAsJsonObject() : new JsonObject();
                } catch (Exception e) {
                    args = new JsonObject();
                }
                String result;
                try {
                    result = caller.call(name, args);
                } catch (Exception e) {
                    UnseenCompanion.LOGGER.warn("[UnseenCompanion] Tool {} threw", name, e);
                    result = "Error: " + e;
                }
                toolCalls++;
                UnseenCompanion.LOGGER.info("[UnseenCompanion] Tool call {} {} -> {}", name, args, abbreviate(result, 600));
                JsonObject out = new JsonObject();
                out.addProperty("type", "function_call_output");
                out.addProperty("call_id", str(call, "call_id"));
                out.addProperty("output", result);
                input.add(out);
            }
        }
        return new Result("", servedModel, toolCalls);
    }

    private JsonObject post(String apiKey, JsonObject body) throws Exception {
        String base = CompanionConfig.API_BASE_URL.get().trim();
        if (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        HttpRequest req = HttpRequest.newBuilder(URI.create(base + "/responses"))
                .timeout(Duration.ofSeconds(CompanionConfig.REQUEST_TIMEOUT_SECONDS.get()))
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8))
                .build();

        long[] backoff = {2000, 6000};
        for (int attempt = 0; ; attempt++) {
            HttpResponse<String> r;
            try {
                r = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            } catch (HttpTimeoutException e) {
                throw new ApiException(0, "Request timed out after " + CompanionConfig.REQUEST_TIMEOUT_SECONDS.get() + "s", "");
            } catch (IOException e) {
                if (attempt < backoff.length) {
                    Thread.sleep(backoff[attempt]);
                    continue;
                }
                throw new ApiException(0, "Network error: " + e.getMessage(), "");
            }
            int code = r.statusCode();
            if (code / 100 == 2) return JsonParser.parseString(r.body()).getAsJsonObject();
            boolean retryable = code == 429 || code >= 500;
            if (retryable && attempt < backoff.length) {
                UnseenCompanion.LOGGER.warn("[UnseenCompanion] API returned {}, retrying", code);
                Thread.sleep(backoff[attempt]);
                continue;
            }
            throw new ApiException(code, "HTTP " + code + ": " + extractError(r.body()), r.body());
        }
    }

    private static String extractError(String body) {
        try {
            JsonObject o = JsonParser.parseString(body).getAsJsonObject();
            if (o.has("error") && o.get("error").isJsonObject()) return str(o.getAsJsonObject("error"), "message");
        } catch (Exception ignored) {
        }
        return abbreviate(body, 300);
    }

    static String str(JsonObject o, String key) {
        if (o == null || !o.has(key) || o.get(key).isJsonNull()) return "";
        JsonElement e = o.get(key);
        return e.isJsonPrimitive() ? e.getAsString() : e.toString();
    }

    static String abbreviate(String s, int max) {
        if (s == null) return "";
        s = s.replace('\n', ' ');
        return s.length() <= max ? s : s.substring(0, max) + "...";
    }
}
