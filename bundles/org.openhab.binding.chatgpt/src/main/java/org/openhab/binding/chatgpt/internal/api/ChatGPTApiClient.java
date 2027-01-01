/*
 * Copyright (c) 2010-2026 Contributors to the openHAB project
 *
 * See the NOTICE file(s) distributed with this work for additional
 * information.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package org.openhab.binding.chatgpt.internal.api;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.CompletableResponseListener;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.client.StringRequestContent;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.http.HttpMethod;
import org.eclipse.jetty.http.HttpStatus;
import org.eclipse.jetty.http.MimeTypes;
import org.openhab.binding.chatgpt.internal.api.dto.ChatFunction;
import org.openhab.binding.chatgpt.internal.api.dto.ChatFunctionCall;
import org.openhab.binding.chatgpt.internal.api.dto.ChatMessage;
import org.openhab.binding.chatgpt.internal.api.dto.ChatRequestBody;
import org.openhab.binding.chatgpt.internal.api.dto.ChatResponse;
import org.openhab.binding.chatgpt.internal.api.dto.ChatToolCalls;
import org.openhab.binding.chatgpt.internal.api.dto.ChatTools;
import org.openhab.binding.chatgpt.internal.api.dto.Parameters;
import org.openhab.binding.chatgpt.internal.api.dto.ToolChoice;
import org.openhab.core.voice.text.conversation.Conversation;
import org.openhab.core.voice.text.conversation.ConversationRole;
import org.openhab.core.voice.text.interpreter.llm.LLMTool;
import org.openhab.core.voice.text.interpreter.llm.LLMToolParam;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonInclude.Include;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The {@link ChatGPTApiClient} handles JSON mapping and HTTP REST request logic for OpenAI Chat Completions API.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
public class ChatGPTApiClient {
    private static final String PATH_CHAT_COMPLETIONS = "/chat/completions";
    private static final String PATH_MODELS = "/models";
    private static final String REASONING_EFFORT_NONE = "none";

    // Services with a large model catalog exceed the 2 MiB that Jetty buffers by default
    private static final int MAX_MODELS_RESPONSE_SIZE = 16 * 1024 * 1024;

    private final Logger logger = LoggerFactory.getLogger(ChatGPTApiClient.class);
    private final HttpClient httpClient;
    private final String apiKey;
    private final String baseUrl;
    private final ObjectMapper objectMapper;
    private final Set<String> modelsNotSupportingReasoningEffort = ConcurrentHashMap.newKeySet();
    private final Set<String> modelsRejectingReasoningEffortNone = ConcurrentHashMap.newKeySet();

    public ChatGPTApiClient(HttpClient httpClient, String apiKey, String baseUrl) {
        this.httpClient = httpClient;
        this.apiKey = apiKey;
        this.baseUrl = baseUrl;
        this.objectMapper = JsonMapper.builder().configureForJackson2()
                .changeDefaultPropertyInclusion(incl -> JsonInclude.Value.construct(Include.NON_NULL, Include.ALWAYS))
                .build();
    }

    /**
     * Sends a simple message prompt to the ChatGPT completions API.
     *
     * @param model the model name
     * @param prompt the prompt message
     * @param systemMessageStr system prompt
     * @param temperature temperature
     * @param topP top_p
     * @param maxTokens max completion tokens
     * @param reasoningEffort reasoning effort level
     * @param timeoutSeconds request timeout
     * @return deserialized ChatResponse
     * @throws ChatGPTApiException if an error occurs
     */
    public ChatResponse sendPrompt(String model, String prompt, @Nullable String systemMessageStr,
            @Nullable Double temperature, @Nullable Double topP, @Nullable Integer maxTokens, String reasoningEffort,
            @Nullable Integer timeoutSeconds) throws ChatGPTApiException {
        List<ChatMessage> messages = new ArrayList<>();

        if (systemMessageStr != null && !systemMessageStr.isBlank()) {
            ChatMessage systemMessage = new ChatMessage();
            systemMessage.setRole(ChatMessage.Role.SYSTEM.value());
            systemMessage.setContent(systemMessageStr);
            messages.add(systemMessage);
        }

        ChatMessage userMessage = new ChatMessage();
        userMessage.setRole(ChatMessage.Role.USER.value());
        userMessage.setContent(prompt);
        messages.add(userMessage);

        return sendPrompt(model, messages, temperature, topP, maxTokens, null, reasoningEffort, timeoutSeconds);
    }

    /**
     * Sends conversation history and core framework tools to the ChatGPT completions API.
     *
     * @param model the model name
     * @param history conversation messages
     * @param tools available tools
     * @param systemMessageStr system prompt
     * @param temperature temperature
     * @param topP top_p
     * @param maxTokens max completion tokens
     * @param reasoningEffort reasoning effort level
     * @param timeoutSeconds request timeout
     * @return deserialized ChatResponse
     * @throws ChatGPTApiException if an error occurs
     */
    public ChatResponse sendPrompt(String model, List<Conversation.Message> history, Collection<LLMTool> tools,
            @Nullable String systemMessageStr, @Nullable Double temperature, @Nullable Double topP,
            @Nullable Integer maxTokens, String reasoningEffort, @Nullable Integer timeoutSeconds)
            throws ChatGPTApiException {
        List<ChatMessage> chatMessages = new ArrayList<>();

        if (systemMessageStr != null && !systemMessageStr.isBlank()) {
            ChatMessage systemMessage = new ChatMessage();
            systemMessage.setRole(ChatMessage.Role.SYSTEM.value());
            systemMessage.setContent(systemMessageStr);
            chatMessages.add(systemMessage);
        }

        // Convert internal conversation history into API-compliant ChatMessage objects.
        // Maintain a queue of pending tool calls so TOOL_RETURN messages can match their assistant tool_calls.
        Queue<PendingToolCall> pendingToolCalls = new LinkedList<>();

        for (int i = 0; i < history.size(); i++) {
            Conversation.Message msg = history.get(i);
            switch (msg.role()) {
                case USER: {
                    ChatMessage chatMsg = new ChatMessage();
                    chatMsg.setRole(ChatMessage.Role.USER.value());
                    chatMsg.setContent(msg.content());
                    chatMessages.add(chatMsg);
                    break;
                }
                case OPENHAB: {
                    ChatMessage chatMsg = new ChatMessage();
                    chatMsg.setRole(ChatMessage.Role.ASSISTANT.value());
                    chatMsg.setContent(msg.content());
                    chatMessages.add(chatMsg);
                    break;
                }
                case TOOL_CALL: {
                    // Aggregate contiguous TOOL_CALL messages into a single assistant message containing tool_calls.
                    List<ChatToolCalls> toolCallsList = new ArrayList<>();
                    List<PendingToolCall> groupPending = new ArrayList<>();
                    int j = i;
                    while (j < history.size() && history.get(j).role() == ConversationRole.TOOL_CALL) {
                        try {
                            ChatGPTLLMToolCall toolCall = ChatGPTLLMToolCall.fromJson(history.get(j).content());
                            String toolCallId = toolCall.id;
                            if (toolCallId == null || toolCallId.isEmpty()) {
                                // Synthesize a unique, deterministic ID if missing, so tool_calls and TOOL_RETURN share
                                // a valid ID.
                                toolCallId = "tc_" + j;
                            }
                            String name = toolCall.tool.replaceAll("[^a-zA-Z0-9_-]", "_");

                            ChatFunctionCall cfc = new ChatFunctionCall();
                            cfc.setName(name);
                            cfc.setArguments(objectMapper.writeValueAsString(toolCall.params));

                            ChatToolCalls ctc = new ChatToolCalls();
                            ctc.setId(toolCallId);
                            ctc.setType("function");
                            ctc.setFunction(cfc);

                            toolCallsList.add(ctc);
                            groupPending.add(new PendingToolCall(toolCallId, name));
                        } catch (Exception e) {
                            logger.warn("Failed to parse TOOL_CALL message content: {}", e.getMessage(), e);
                        }
                        j++;
                    }
                    i = j - 1;

                    // Count matching TOOL_RETURN messages answering this group.
                    // OpenAI-compatible APIs strictly require every tool_call in an assistant message to be answered by
                    // a tool message.
                    // If a previous turn failed mid-execution, trim any unanswered (orphaned) tool calls.
                    int answered = 0;
                    for (int k = j; k < history.size() && history.get(k).role() == ConversationRole.TOOL_RETURN; k++) {
                        answered++;
                    }
                    if (answered < toolCallsList.size()) {
                        logger.debug("Dropping {} orphaned tool call(s) without a matching TOOL_RETURN",
                                toolCallsList.size() - answered);
                        toolCallsList.subList(answered, toolCallsList.size()).clear();
                        groupPending.subList(answered, groupPending.size()).clear();
                    }

                    // If all tool calls in the group were orphaned, skip emitting an assistant message.
                    if (toolCallsList.isEmpty()) {
                        break;
                    }

                    pendingToolCalls.addAll(groupPending);

                    ChatMessage assistantMsg = new ChatMessage();
                    assistantMsg.setRole(ChatMessage.Role.ASSISTANT.value());
                    assistantMsg.setToolCalls(toolCallsList);
                    chatMessages.add(assistantMsg);
                    break;
                }
                case TOOL_RETURN: {
                    // Match each tool return with its corresponding pending tool call from the previous assistant
                    // message.
                    PendingToolCall pending = pendingToolCalls.poll();
                    if (pending == null) {
                        logger.trace("Skipping orphaned TOOL_RETURN");
                        break;
                    }
                    ChatMessage toolMsg = new ChatMessage();
                    toolMsg.setRole(ChatMessage.Role.TOOL.value());
                    toolMsg.setToolCallId(pending.id);
                    toolMsg.setName(pending.name);
                    toolMsg.setContent(msg.content());
                    chatMessages.add(toolMsg);
                    break;
                }
                case THINKING:
                    break;
            }
        }

        List<ChatTools> chatToolsList = new ArrayList<>();
        for (LLMTool tool : tools) {
            ChatFunction function = new ChatFunction();
            function.setName(tool.getUID().replaceAll("[^a-zA-Z0-9_-]", "_"));
            function.setDescription(tool.getDescription(null));

            Parameters parameters = new Parameters();
            parameters.setType("object");
            Map<String, Parameters.Property> properties = new HashMap<>();
            List<String> required = new ArrayList<>();

            for (LLMToolParam param : tool.getParamDescriptions(null)) {
                Parameters.Property prop = new Parameters.Property();
                prop.setDescription(param.description());
                prop.setType(param.type().name().toLowerCase(Locale.ROOT));
                if (!param.options().isEmpty()) {
                    prop.setEnumValues(param.options());
                }
                if ("array".equals(prop.getType())) {
                    Parameters.Property itemProp = new Parameters.Property();
                    itemProp.setType("string");
                    prop.setItems(itemProp);
                }
                properties.put(param.name(), prop);
                if (param.required()) {
                    required.add(param.name());
                }
            }

            parameters.setProperties(properties);
            if (!required.isEmpty()) {
                parameters.setRequired(required);
            }
            function.setParameters(parameters);

            ChatTools chatTool = new ChatTools();
            chatTool.setType("function");
            chatTool.setFunction(function);
            chatToolsList.add(chatTool);
        }

        return sendPrompt(model, chatMessages, temperature, topP, maxTokens, chatToolsList, reasoningEffort,
                timeoutSeconds);
    }

    private ChatResponse sendPrompt(String model, List<ChatMessage> messages, @Nullable Double temperature,
            @Nullable Double topP, @Nullable Integer maxTokens, @Nullable List<ChatTools> tools, String reasoningEffort,
            @Nullable Integer timeoutSeconds) throws ChatGPTApiException {
        ChatRequestBody chatRequestBody = new ChatRequestBody();
        chatRequestBody.setModel(model);
        chatRequestBody.setTemperature(temperature);
        chatRequestBody.setTopP(topP);
        chatRequestBody.setMaxTokens(maxTokens);
        chatRequestBody.setMessages(messages);
        // if we know the model doesn't support reasoning_effort, don't set it on the request
        if (!modelsNotSupportingReasoningEffort.contains(model) && !(REASONING_EFFORT_NONE.equals(reasoningEffort)
                && modelsRejectingReasoningEffortNone.contains(model))) {
            chatRequestBody.setReasoningEffort(reasoningEffort);
        }
        if (tools != null && !tools.isEmpty()) {
            chatRequestBody.setTools(tools);
            chatRequestBody.setToolChoice(ToolChoice.AUTO.value());
        }

        String queryJson;
        try {
            queryJson = objectMapper.writeValueAsString(chatRequestBody);
        } catch (JacksonException e) {
            throw new ChatGPTApiException("Failed to serialize request body: " + e.getMessage(), e);
        }

        return executeCompletionRequest(queryJson, model, timeoutSeconds, reasoningEffort);
    }

    private ChatResponse executeCompletionRequest(String queryJson, String model, @Nullable Integer timeoutSeconds,
            @Nullable String reasoningEffort) throws ChatGPTApiException {
        Request request = httpClient.newRequest(baseUrl + PATH_CHAT_COMPLETIONS).method(HttpMethod.POST)
                .timeout(timeoutSeconds != null ? timeoutSeconds : 10, TimeUnit.SECONDS)
                .headers(h -> h.add(HttpHeader.CONTENT_TYPE, MimeTypes.Type.APPLICATION_JSON.asString()))
                .body(new StringRequestContent(queryJson, StandardCharsets.UTF_8));
        if (!apiKey.isBlank()) {
            request.headers(h -> h.add(HttpHeader.AUTHORIZATION, "Bearer " + apiKey));
        }

        logger.debug("Request to {} (POST): payload size = {} bytes", baseUrl + PATH_CHAT_COMPLETIONS,
                queryJson.getBytes(StandardCharsets.UTF_8).length);
        if (logger.isTraceEnabled()) {
            try {
                String prettyRequest = objectMapper.writerWithDefaultPrettyPrinter()
                        .writeValueAsString(objectMapper.readTree(queryJson));
                logger.trace("Request payload to {} (POST):\n{}", baseUrl + PATH_CHAT_COMPLETIONS, prettyRequest);
            } catch (JacksonException e) {
                logger.trace("Request payload to {} (POST): {}", baseUrl + PATH_CHAT_COMPLETIONS, queryJson);
            }
        }
        try {
            ContentResponse response = request.send();
            if (response.getStatus() == HttpStatus.OK_200) {
                String body = response.getContentAsString();
                ChatResponse chatResponse = objectMapper.readValue(body, ChatResponse.class);
                ChatResponse.Usage usage = chatResponse.getUsage();
                if (usage != null) {
                    logger.debug(
                            "Response from {} (POST): payload size = {} bytes, prompt tokens = {}, completion tokens = {}, total tokens = {}",
                            baseUrl + PATH_CHAT_COMPLETIONS, body.getBytes(StandardCharsets.UTF_8).length,
                            usage.getPromptTokens(), usage.getCompletionTokens(), usage.getTotalTokens());
                } else {
                    logger.debug("Response from {} (POST): payload size = {} bytes", baseUrl + PATH_CHAT_COMPLETIONS,
                            body.getBytes(StandardCharsets.UTF_8).length);
                }
                if (logger.isTraceEnabled()) {
                    try {
                        String prettyResponse = objectMapper.writerWithDefaultPrettyPrinter()
                                .writeValueAsString(objectMapper.readTree(body));
                        logger.trace("Response payload from {} (POST):\n{}", baseUrl + PATH_CHAT_COMPLETIONS,
                                prettyResponse);
                    } catch (JacksonException e) {
                        logger.trace("Response payload from {} (POST):\n{}", baseUrl + PATH_CHAT_COMPLETIONS, body);
                    }
                }
                return chatResponse;
            } else {
                String errorBody = response.getContentAsString();
                logger.debug("Error response from {} (POST): HTTP {} {}, payload size = {} bytes",
                        baseUrl + PATH_CHAT_COMPLETIONS, response.getStatus(), response.getReason(),
                        errorBody.getBytes(StandardCharsets.UTF_8).length);
                if (logger.isTraceEnabled()) {
                    try {
                        String prettyError = objectMapper.writerWithDefaultPrettyPrinter()
                                .writeValueAsString(objectMapper.readTree(errorBody));
                        logger.trace("Error response payload from {} (POST):\n{}", baseUrl + PATH_CHAT_COMPLETIONS,
                                prettyError);
                    } catch (JacksonException e) {
                        logger.trace("Error response payload from {} (POST):\n{}", baseUrl + PATH_CHAT_COMPLETIONS,
                                errorBody);
                    }
                }

                if (reasoningEffort != null && response.getStatus() == HttpStatus.BAD_REQUEST_400
                        && errorBody.contains("reasoning_effort")) {
                    String lowerCaseErrorBody = errorBody.toLowerCase(Locale.ROOT);
                    boolean unsupportedValue = lowerCaseErrorBody.contains("unsupported value");
                    // Such a model may still accept other values, so only "none" is left out for it
                    boolean noneRejected = REASONING_EFFORT_NONE.equals(reasoningEffort) && !unsupportedValue
                            && isReasoningEffortRejected(errorBody);
                    if (lowerCaseErrorBody.contains("unrecognized request argument")
                            || lowerCaseErrorBody.contains("reasoning_effort is only supported by") || noneRejected) {
                        logger.debug("Model {} rejected reasoning_effort '{}'; caching and retrying without it", model,
                                reasoningEffort);
                        (noneRejected ? modelsRejectingReasoningEffortNone : modelsNotSupportingReasoningEffort)
                                .add(model);
                        try {
                            JsonNode jsonNode = objectMapper.readTree(queryJson);
                            ((ObjectNode) jsonNode).remove("reasoning_effort");
                            String retryJson = objectMapper.writeValueAsString(jsonNode);
                            return executeCompletionRequest(retryJson, model, timeoutSeconds, null);
                        } catch (JacksonException e) {
                            logger.debug("Failed to remove reasoning_effort from payload for retry: {}",
                                    e.getMessage());
                        }
                    } else if (unsupportedValue) {
                        logger.warn(
                                "ChatGPT API request failed due to invalid 'reasoningEffort' value, check your Thing/channel configuration: {}",
                                errorBody);
                    }
                }

                throw new ChatGPTApiException("ChatGPT API request failed with HTTP " + response.getStatus() + " "
                        + response.getReason() + formatErrorMessage(errorBody));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ChatGPTApiException("API request interrupted: " + e.getMessage(), e);
        } catch (TimeoutException | ExecutionException | JacksonException e) {
            throw new ChatGPTApiException("API request failed: " + e.getMessage(), e);
        }
    }

    /**
     * Fetches the supported models list from OpenAI API models endpoint.
     *
     * @param timeoutSeconds request timeout
     * @return list of model IDs
     * @throws ChatGPTApiException if an error occurs
     */
    public List<String> fetchModels(@Nullable Integer timeoutSeconds) throws ChatGPTApiException {
        Request request = httpClient.newRequest(baseUrl + PATH_MODELS)
                .timeout(timeoutSeconds != null ? timeoutSeconds : 10, TimeUnit.SECONDS).method(HttpMethod.GET);
        if (!apiKey.isBlank()) {
            request.headers(h -> h.add(HttpHeader.AUTHORIZATION, "Bearer " + apiKey));
        }

        logger.debug("Request to {} (GET)", baseUrl + PATH_MODELS);
        try {
            ContentResponse response = new CompletableResponseListener(request, MAX_MODELS_RESPONSE_SIZE).send().get();
            if (response.getStatus() == HttpStatus.OK_200) {
                String body = response.getContentAsString();
                logger.debug("Response from {} (GET): payload size = {} bytes", baseUrl + PATH_MODELS,
                        body.getBytes(StandardCharsets.UTF_8).length);
                if (logger.isTraceEnabled()) {
                    logger.trace("Response payload from {} (GET):\n{}", baseUrl + PATH_MODELS, body);
                }
                JsonNode modelsNode = objectMapper.readTree(body);
                JsonNode data = modelsNode.get("data");
                List<String> modelList = new ArrayList<>();
                if (data != null) {
                    data.forEach(model -> {
                        JsonNode id = model.get("id");
                        if (id != null && id.isString()) {
                            modelList.add(id.asString());
                        }
                    });
                }
                return modelList;
            } else {
                throw new ChatGPTApiException("Fetching models failed with HTTP " + response.getStatus() + " "
                        + response.getReason() + formatErrorMessage(response.getContentAsString()));
            }
        } catch (InterruptedException e) {
            // Request.send() does this itself, waiting on the listener's future does not
            request.abort(e);
            Thread.currentThread().interrupt();
            throw new ChatGPTApiException("Fetching models interrupted: " + e.getMessage(), e);
        } catch (ExecutionException | JacksonException e) {
            throw new ChatGPTApiException("Fetching models failed: " + e.getMessage(), e);
        }
    }

    private boolean isReasoningEffortRejected(String errorBody) {
        try {
            return "reasoning_effort".equals(objectMapper.readTree(errorBody).path("error").path("param").asString(""));
        } catch (JacksonException e) {
            return false;
        }
    }

    /**
     * Extracts the error message from an OpenAI API error response to append it to an exception message.
     *
     * @param errorBody the response body
     * @return the error message with a leading separator, or an empty string if the body does not contain one
     */
    private String formatErrorMessage(@Nullable String errorBody) {
        if (errorBody == null || errorBody.isBlank()) {
            return "";
        }
        try {
            JsonNode message = objectMapper.readTree(errorBody).path("error").path("message");
            return message.isString() && !message.asString().isBlank() ? ": " + message.asString().trim() : "";
        } catch (JacksonException e) {
            // not every server or proxy in between returns a JSON body on errors
            return "";
        }
    }

    private record PendingToolCall(String id, String name) {
    }
}
