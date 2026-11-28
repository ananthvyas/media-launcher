package com.greyhaze.medialauncher

import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.StringReader
import java.net.HttpURLConnection
import java.net.URL

data class CricketMatchScore(
    val scoreLine: String,
    val statusLine: String,
    val isLive: Boolean
)

object CricketScoreFetcher {
    private const val ESPN_HEADER_URL = "https://site.api.espn.com/apis/v2/scoreboard/header?sport=cricket"
    private const val CRICINFO_RSS_URL = "https://static.cricinfo.com/rss/livescores.xml"

    fun fetchIndiaLiveMatch(): CricketMatchScore? {
        return try {
            fetchFromEspnApi() ?: fetchFromCricinfoRss()
        } catch (_: Exception) {
            try {
                fetchFromCricinfoRss()
            } catch (_: Exception) {
                null
            }
        }
    }

    private fun fetchFromEspnApi(): CricketMatchScore? {
        val jsonStr = httpGet(ESPN_HEADER_URL) ?: return null
        val root = JSONObject(jsonStr)
        val sports = root.optJSONArray("sports") ?: return null

        for (i in 0 until sports.length()) {
            val sport = sports.optJSONObject(i) ?: continue
            val leagues = sport.optJSONArray("leagues") ?: continue
            for (j in 0 until leagues.length()) {
                val league = leagues.optJSONObject(j) ?: continue
                val events = league.optJSONArray("events") ?: continue
                for (k in 0 until events.length()) {
                    val event = events.optJSONObject(k) ?: continue
                    val status = event.optString("status", "")
                    val fullStatus = event.optJSONObject("fullStatus")
                    val state = fullStatus?.optJSONObject("type")?.optString("state", status) ?: status

                    // Only show live / in-progress matches (including Lunch, Tea, Stumps, Innings break)
                    if (state != "in" && status != "in") continue

                    val competitors = event.optJSONArray("competitors") ?: continue
                    var hasIndiaNational = false
                    val teamScores = mutableListOf<String>()
                    val battingTeamId = fullStatus?.optInt("battingTeamId", -1)?.toString()

                    for (c in 0 until competitors.length()) {
                        val comp = competitors.optJSONObject(c) ?: continue
                        val id = comp.optString("id", "")
                        val abbr = comp.optString("abbreviation", comp.optString("name", ""))
                        val displayName = comp.optString("displayName", "")
                        val isNational = comp.optBoolean("isNational", false)
                        val score = comp.optString("score", "").trim()

                        // Team ID 6 is India Men's National Team; also support India Women National Team
                        if (id == "6" || (isNational && (abbr == "IND" || abbr == "IND-W" || displayName.equals("India", ignoreCase = true) || displayName.equals("India Women", ignoreCase = true)))) {
                            hasIndiaNational = true
                        }

                        val marker = if (id == battingTeamId && score.isNotEmpty()) "*" else ""
                        if (score.isNotEmpty()) {
                            teamScores.add("$abbr $score$marker")
                        } else {
                            teamScores.add(abbr)
                        }
                    }

                    if (!hasIndiaNational) continue

                    val scoreLine = teamScores.joinToString("  vs  ")
                    val title = event.optString("title", "").trim()
                    val session = fullStatus?.optString("session", "")?.trim() ?: ""
                    val summary = fullStatus?.optString("longSummary", "")?.takeIf { it.isNotEmpty() }
                        ?: fullStatus?.optString("summary", "")?.takeIf { it.isNotEmpty() }
                        ?: event.optString("summary", "Live")

                    val statusParts = mutableListOf<String>()
                    if (title.isNotEmpty()) statusParts.add(title)
                    if (session.isNotEmpty()) statusParts.add(session)
                    if (summary.isNotEmpty() && !summary.equals("Live", ignoreCase = true)) {
                        statusParts.add(summary)
                    }

                    val statusLine = if (statusParts.isNotEmpty()) {
                        statusParts.joinToString(" • ")
                    } else {
                        "LIVE"
                    }

                    return CricketMatchScore(
                        scoreLine = scoreLine,
                        statusLine = statusLine,
                        isLive = true
                    )
                }
            }
        }
        return null
    }

    private fun fetchFromCricinfoRss(): CricketMatchScore? {
        val xmlStr = httpGet(CRICINFO_RSS_URL) ?: return null
        val factory = XmlPullParserFactory.newInstance()
        val parser = factory.newPullParser()
        parser.setInput(StringReader(xmlStr))

        var eventType = parser.eventType
        var insideItem = false
        var currentTitle: String? = null

        val indiaWordRegex = Regex("\\bIndia\\b", RegexOption.IGNORE_CASE)
        val excludeYouthRegex = Regex("Under-19|India A|India B|India C|India D|Emerging", RegexOption.IGNORE_CASE)

        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    if (parser.name.equals("item", ignoreCase = true)) {
                        insideItem = true
                        currentTitle = null
                    } else if (insideItem && parser.name.equals("title", ignoreCase = true)) {
                        currentTitle = parser.nextText()?.trim()
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name.equals("item", ignoreCase = true)) {
                        insideItem = false
                        val title = currentTitle
                        if (title != null && indiaWordRegex.containsMatchIn(title) && !excludeYouthRegex.containsMatchIn(title)) {
                            // Ensure the match actually has numbers/scores or '*' indicating live play
                            if (title.any { it.isDigit() } || title.contains("*")) {
                                return CricketMatchScore(
                                    scoreLine = title,
                                    statusLine = "LIVE • Tap to open Willow TV",
                                    isLive = true
                                )
                            }
                        }
                    }
                }
            }
            eventType = parser.next()
        }
        return null
    }

    private fun httpGet(urlString: String): String? {
        val url = URL(urlString)
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 7000
            readTimeout = 7000
            setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14; Pixel 8 Pro)")
        }
        return try {
            if (conn.responseCode in 200..299) {
                conn.inputStream.bufferedReader().use { it.readText() }
            } else {
                null
            }
        } finally {
            conn.disconnect()
        }
    }
}
