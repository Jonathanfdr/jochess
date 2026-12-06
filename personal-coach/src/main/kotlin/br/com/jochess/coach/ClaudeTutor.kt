package br.com.jochess.coach

import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.core.JsonValue
import com.anthropic.errors.AnthropicServiceException
import com.anthropic.errors.RateLimitException
import com.anthropic.errors.UnauthorizedException
import com.anthropic.models.beta.messages.BetaStopReason
import com.anthropic.models.beta.messages.MessageCreateParams
import java.time.Duration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible

data class ChatTurn(val fromStudent: Boolean, val text: String)

class TutorException(message: String) : Exception(message)

/**
 * Optional AI layer using the student's own Anthropic API key. The model receives only material retrieved
 * from the installed library and facts computed by the app, and is told to cite nothing else.
 */
class ClaudeTutor(
    private val apiKey: String,
    private val local: LocalTutor,
    private val model: String = DEFAULT_MODEL,
) {
    suspend fun answer(question: String, history: List<ChatTurn>, studentFacts: String, boardContext: String = ""): Answer {
        val retrieval = local.retrieve(question + " " + boardContext, maxSections = 4)
        val material = buildString {
            retrieval.concepts.forEach { append("[Conceito do aplicativo: ${it.name}]\n${it.explanation}\n\n") }
            retrieval.sections.forEach { s ->
                append("[Fonte: ${local.reference(s).label}]\n${s.text.take(3000)}\n\n")
            }
        }.ifEmpty { "(nenhum trecho da biblioteca corresponde à pergunta)" }
        val prompt = buildString {
            append("<material_da_biblioteca>\n").append(material).append("</material_da_biblioteca>\n\n")
            append("<dados_do_estudante>\n").append(studentFacts).append("\n</dados_do_estudante>\n\n")
            if (boardContext.isNotBlank()) append("<posicao>\n").append(boardContext).append("\n</posicao>\n\n")
            append(question)
        }
        val builder = MessageCreateParams.builder()
            .model(model)
            .maxTokens(8000L)
            .system(SYSTEM)
            // Requests declined by safety classifiers are retried on a fallback model by the API.
            .addBeta("server-side-fallback-2026-07-01")
            .putAdditionalBodyProperty("fallbacks", JsonValue.from("default"))
            .putAdditionalBodyProperty("output_config", JsonValue.from(mapOf("effort" to "medium")))
        // The conversation must start with a student turn.
        history.takeLast(8).dropWhile { !it.fromStudent }.forEach {
            if (it.fromStudent) builder.addUserMessage(it.text) else builder.addAssistantMessage(it.text)
        }
        builder.addUserMessage(prompt)
        val text = try {
            runInterruptible(Dispatchers.IO) {
                val client = AnthropicOkHttpClient.builder().apiKey(apiKey).timeout(Duration.ofSeconds(120)).build()
                try {
                    val message = client.beta().messages().create(builder.build())
                    if (message.stopReason().orElse(null) == BetaStopReason.REFUSAL) {
                        throw TutorException("O serviço de IA recusou responder a essa pergunta.")
                    }
                    message.content().mapNotNull { block -> block.text().map { it.text() }.orElse(null) }.joinToString("")
                } finally {
                    client.close()
                }
            }
        } catch (e: UnauthorizedException) {
            throw TutorException("A chave de API foi recusada. Confira-a em Ajustes.")
        } catch (e: RateLimitException) {
            throw TutorException("Limite de uso da API atingido. Tente novamente em instantes.")
        } catch (e: AnthropicServiceException) {
            throw TutorException("O serviço de IA respondeu com erro ${e.statusCode()}.")
        } catch (e: com.anthropic.errors.AnthropicException) {
            throw TutorException("Não foi possível falar com o serviço de IA. Verifique a conexão.")
        }
        if (text.isBlank()) throw TutorException("A resposta veio vazia.")
        return Answer(text.trim(), retrieval.sections.map { local.reference(it) }, fromAi = true)
    }

    companion object {
        const val DEFAULT_MODEL = "claude-opus-5-5"
        private const val SYSTEM =
            "Você é um treinador de xadrez que responde em português brasileiro a um jogador amador em desenvolvimento. " +
                "Explique a lógica humana das posições, de forma direta. Referências bibliográficas: cite somente as fontes " +
                "presentes em <material_da_biblioteca>, com o rótulo exato. Não invente livros, capítulos, exercícios nem " +
                "comentários atribuídos a autores. Quando algo vier do seu conhecimento geral e não do material, diga isso. " +
                "Avaliações de posição só são confiáveis quando vierem do Stockfish em <posicao>; não afirme variantes que não estejam lá " +
                "como se fossem verificadas. Os dados em <dados_do_estudante> são os únicos fatos sobre o desempenho dele."
    }
}
