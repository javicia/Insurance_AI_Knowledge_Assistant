package com.rag.springai.insuranceai.adapters.outbound.llm;

import com.rag.springai.insuranceai.adapters.shared.llm.ChatResponseMapper;
import com.rag.springai.insuranceai.adapters.shared.llm.LlmMessageFormatter;
import com.rag.springai.insuranceai.domain.rag.LlmCompletion;
import com.rag.springai.insuranceai.domain.rag.LlmPrompt;
import com.rag.springai.insuranceai.domain.shared.exception.TransientProcessingException;
import com.rag.springai.insuranceai.ports.outbound.LlmProvider;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.ollama.OllamaChatModel;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Objects;

/**
 * Chat completion from a model served locally by Ollama (FASE 34) - no API cost, no network
 * egress beyond {@code localhost}, no commercial credentials.
 *
 * <p><b>Why this exists.</b> Until now the only non-paid chat provider was {@code FakeLlmAdapter},
 * whose output is a fixed stub beginning {@code [FAKE PROVIDER - not a real LLM call]} followed by
 * raw chunk text. The FASE 33 functional audit found that this is what users were actually seeing
 * at {@code localhost:8000/assistant} (F33-001): the product returned retrieved fragments, not
 * answers. A local generative model is the only way to close that without a paid API.
 *
 * <p><b>Structural separation is preserved.</b> {@link LlmPrompt} keeps the trusted system
 * instructions apart from the untrusted retrieved passages, and this adapter hands them to the
 * model as a {@link SystemMessage} and a {@link UserMessage} respectively - exactly as the OpenAI
 * and Anthropic adapters do. Retrieved document text never becomes a system instruction, which is
 * what stops a document from redefining the assistant's behaviour.
 *
 * <p><b>Token usage is deliberately not reported.</b> {@link LlmCompletion} is constructed without
 * counts, so {@code AskInsuranceKnowledgeUseCase} emits no {@code rag.llm.tokens.*} and
 * {@code LlmCostCalculator} returns "not available" rather than a confident zero. A local model
 * has no billable cost, and recording 0 would be indistinguishable from a real measurement of a
 * free call - the same reasoning that record already applies to any provider that omits usage.
 * {@code GeneralAiBudgetLedger} therefore keeps its worst-case reservation on this path, which is
 * the safe direction.
 *
 * <p><b>Every failure is transient.</b> Unlike a remote API there is no 4xx/5xx distinction worth
 * preserving here: a local model is either reachable or not. Ollama being stopped, the model not
 * being pulled, and a cold-load timeout are all conditions that a retry can resolve, so they map
 * to {@link TransientProcessingException} - which the REST layer surfaces as 503, not 500, and
 * which leaves the caller a meaningful action.
 */
@Component
@ConditionalOnProperty(prefix = "insurance-ai.ai", name = "provider", havingValue = "ollama")
public class OllamaLlmAdapter implements LlmProvider {

    private final OllamaChatModel chatModel;

    public OllamaLlmAdapter(OllamaChatModel chatModel) {
        this.chatModel = Objects.requireNonNull(chatModel, "chatModel must not be null");
    }

    @Override
    public LlmCompletion complete(LlmPrompt prompt) {
        String userMessage = LlmMessageFormatter.userMessage(prompt.userQuestion(),
                prompt.retrievedContextPassages());
        try {
            return ChatResponseMapper.toCompletion(chatModel.call(new Prompt(
                    List.of(new SystemMessage(prompt.systemInstructions()), new UserMessage(userMessage)))));
        }
        catch (RuntimeException e) {
            throw new TransientProcessingException("OLLAMA_CHAT_COMPLETION_FAILED",
                    "The local Ollama chat model did not return a completion. Check that Ollama is running, "
                            + "that the chat model has been pulled, and that the HTTP read timeout exceeds the "
                            + "model's cold-load time.", e);
        }
    }
}
