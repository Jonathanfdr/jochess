package br.com.jochess.analysis

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

fun interface HttpFetcher {
    fun get(url: String, accept: String): String
}

object DefaultFetcher : HttpFetcher {
    override fun get(url: String, accept: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            c.setRequestProperty("Accept", accept)
            c.setRequestProperty("User-Agent", "Jochess-Android")
            return when (val code = c.responseCode) {
                200 -> c.inputStream.bufferedReader().readText()
                404 -> throw IOException("Usuário não encontrado.")
                429 -> throw IOException("O serviço pediu uma pausa (limite de requisições). Tente mais tarde.")
                else -> throw IOException("O serviço respondeu com o código $code.")
            }
        } finally {
            c.disconnect()
        }
    }
}

/** Downloads the student's own games through the public, official APIs. No account or token is needed. */
class OnlineSources(private val http: HttpFetcher = DefaultFetcher) {
    private fun user(name: String): String {
        val n = name.trim()
        require(n.matches(Regex("[A-Za-z0-9_-]{2,30}"))) { "Nome de usuário inválido." }
        return URLEncoder.encode(n, "UTF-8")
    }

    /** https://lichess.org/api#tag/Games/operation/apiGamesUser */
    fun lichess(username: String, max: Int = 20): String =
        http.get("https://lichess.org/api/games/user/${user(username)}?max=$max&clocks=false&evals=false&opening=true", "application/x-chess-pgn")

    /** https://www.chess.com/news/view/published-data-api */
    fun chessCom(username: String, max: Int = 20): String {
        val u = user(username).lowercase()
        val archives = Json.parseToJsonElement(http.get("https://api.chess.com/pub/player/$u/games/archives", "application/json"))
            .jsonObject["archives"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
        val games = ArrayList<String>()
        for (month in archives.asReversed()) {
            require(month.startsWith("https://api.chess.com/")) { "Resposta inesperada do Chess.com." }
            val list = Json.parseToJsonElement(http.get(month, "application/json")).jsonObject["games"]?.jsonArray.orEmpty()
            for (g in list.asReversed()) {
                val o = g.jsonObject
                if (o["rules"]?.jsonPrimitive?.content != "chess") continue
                o["pgn"]?.jsonPrimitive?.content?.let { games.add(it) }
                if (games.size >= max) break
            }
            if (games.size >= max) break
        }
        return games.joinToString("\n\n")
    }
}
