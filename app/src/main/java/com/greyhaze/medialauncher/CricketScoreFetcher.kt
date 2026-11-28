package com.greyhaze.medialauncher

import android.text.Html
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class CricketMatchScore(
    val leagueId: String,
    val eventId: String,
    val scoreLine: String,
    val statusLine: String,
    val isLive: Boolean,
    val recentBalls: List<String> = emptyList(),
    val battersLine: String = "",
    val bowlerLine: String = ""
)

data class CricketCommentaryItem(
    val overText: String,
    val badgeText: String,
    val isBoundaryOrWicket: Boolean,
    val headerText: String,
    val bodyText: String
)

data class CricketMatchDetails(
    val matchTitle: String,
    val scoreLine: String,
    val statusLine: String,
    val battersLine: String,
    val bowlerLine: String,
    val activePlayersSummary: String,
    val recentBalls: List<String>,
    val commentaries: List<CricketCommentaryItem>
)

object CricketScoreFetcher {
    private const val ESPN_HEADER_URL = "https://site.api.espn.com/apis/v2/scoreboard/header?sport=cricket"

    fun fetchIndiaLiveMatch(): CricketMatchScore? {
        return try {
            val baseMatch = fetchFromEspnApi() ?: return null
            val details = fetchMatchDetails(baseMatch)
            if (details != null) {
                baseMatch.copy(
                    recentBalls = details.recentBalls,
                    battersLine = details.battersLine,
                    bowlerLine = details.bowlerLine
                )
            } else {
                baseMatch
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun isActiveBallByBallPlay(event: JSONObject, fullStatus: JSONObject?): Boolean {
        val status = event.optString("status", "")
        val typeObj = fullStatus?.optJSONObject("type")
        val state = typeObj?.optString("state", status) ?: status

        // Must be in-progress ("in"), never pre-match ("pre") or finished ("post")
        if (state != "in" && status != "in") return false

        val eventSummary = event.optString("summary", "").trim()
        val typeDescription = typeObj?.optString("description", "")?.trim() ?: ""
        val typeDetail = typeObj?.optString("detail", "")?.trim() ?: ""
        val session = fullStatus?.optString("session", "")?.trim() ?: ""

        // Only show when ESPN marks active play ("Live") and NOT during Stumps, Innings Break, Lunch, Tea, Dinner, Rain/Bad Light Delays, etc.
        if (!eventSummary.equals("Live", ignoreCase = true)) return false
        if (!typeDescription.equals("Live", ignoreCase = true)) return false

        val inactiveKeywords = listOf(
            "stumps",
            "innings break",
            "lunch",
            "tea",
            "dinner",
            "delayed",
            "rain",
            "bad light",
            "wet outfield",
            "abandoned",
            "drawn",
            "result",
            "complete",
            "postponed",
            "cancelled"
        )

        val combinedStatus = "$eventSummary $typeDescription $typeDetail $session".lowercase()
        if (inactiveKeywords.any { combinedStatus.contains(it) }) {
            return false
        }

        return true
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
                val leagueId = league.optString("id", "")
                val events = league.optJSONArray("events") ?: continue
                for (k in 0 until events.length()) {
                    val event = events.optJSONObject(k) ?: continue
                    val eventId = event.optString("id", "")
                    val fullStatus = event.optJSONObject("fullStatus")

                    if (!isActiveBallByBallPlay(event, fullStatus)) continue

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
                        leagueId = leagueId,
                        eventId = eventId,
                        scoreLine = scoreLine,
                        statusLine = statusLine,
                        isLive = true
                    )
                }
            }
        }
        return null
    }

    fun fetchMatchDetails(match: CricketMatchScore): CricketMatchDetails? {
        if (match.leagueId.isEmpty() || match.eventId.isEmpty()) return null
        val summaryUrl = "https://site.api.espn.com/apis/site/v2/sports/cricket/${match.leagueId}/summary?event=${match.eventId}"
        val jsonStr = httpGet(summaryUrl) ?: return null

        return try {
            val root = JSONObject(jsonStr)
            val header = root.optJSONObject("header")
            val matchTitle = header?.optString("description", "")?.takeIf { it.isNotEmpty() }
                ?: header?.optString("name", "India Live Match")
                ?: "India Live Match"

            val comp = header?.optJSONArray("competitions")?.optJSONObject(0)
            val commsObj = comp?.optJSONObject("commentaries")

            val commList = mutableListOf<JSONObject>()
            if (commsObj != null) {
                val keys = commsObj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val item = commsObj.optJSONObject(key)
                    if (item != null) {
                        commList.add(item)
                    }
                }
            }

            // Sort reverse chronologically by sequence / id
            commList.sortWith { a, b ->
                val seqA = a.optLong("sequence", a.optString("id", "0").toLongOrNull() ?: 0L)
                val seqB = b.optLong("sequence", b.optString("id", "0").toLongOrNull() ?: 0L)
                seqB.compareTo(seqA)
            }

            var activePlayersSummary = ""
            var battersLine = ""
            var bowlerLine = ""
            val recentBalls = mutableListOf<String>()
            val parsedCommentaries = mutableListOf<CricketCommentaryItem>()

            for (item in commList) {
                val overObj = item.optJSONObject("over")
                val actualOver = overObj?.optString("overs", "")?.takeIf { it.isNotEmpty() && it != "0" && it != "0.0" }
                    ?: overObj?.optDouble("actual", 0.0)?.takeIf { it > 0.0 }?.toString()
                    ?: ""

                val shortText = cleanHtml(item.optString("shortText", ""))
                val mainText = cleanHtml(item.optString("text", ""))
                val preText = cleanHtml(item.optString("preText", ""))
                val postText = cleanHtml(item.optString("postText", ""))
                val dismissalObj = item.optJSONObject("dismissal")
                val isDismissal = dismissalObj?.optBoolean("dismissal", false) == true
                val dismissalText = cleanHtml(dismissalObj?.optString("text", "") ?: "")
                val playDesc = item.optJSONObject("playType")?.optString("description", "")?.lowercase() ?: ""
                val scoreVal = item.optInt("scoreValue", 0)

                // Extract active batters & bowler from the most recent ball that has them
                if (activePlayersSummary.isEmpty() && actualOver.isNotEmpty()) {
                    val b1Full = formatBatter(item.optJSONObject("batsman"), !isDismissal, compact = false)
                    val b2Full = formatBatter(item.optJSONObject("otherBatsman"), false, compact = false)
                    val bwFull = formatBowler(item.optJSONObject("bowler"), compact = false)

                    val b1Compact = formatBatter(item.optJSONObject("batsman"), !isDismissal, compact = true)
                    val b2Compact = formatBatter(item.optJSONObject("otherBatsman"), false, compact = true)
                    val bwCompact = formatBowler(item.optJSONObject("bowler"), compact = true)

                    val lines = mutableListOf<String>()
                    val battersFullList = listOfNotNull(b1Full, b2Full)
                    if (battersFullList.isNotEmpty()) {
                        lines.add("🏏 " + battersFullList.joinToString("  •  "))
                    }
                    if (bwFull != null) {
                        lines.add("⚾ $bwFull")
                    }
                    activePlayersSummary = lines.joinToString("\n")

                    val battersCompactList = listOfNotNull(b1Compact, b2Compact)
                    if (battersCompactList.isNotEmpty()) {
                        battersLine = battersCompactList.joinToString("\n") { "🏏 $it" }
                    }
                    if (bwCompact != null) {
                        bowlerLine = "⚾ $bwCompact"
                    }
                }

                // Collect last 6 balls badge summary
                if (actualOver.isNotEmpty() && recentBalls.size < 6) {
                    val ballBadge = when {
                        isDismissal || playDesc.contains("out") -> "W"
                        playDesc.contains("wide") -> if (scoreVal > 1) "${scoreVal}wd" else "wd"
                        playDesc.contains("no ball") -> if (scoreVal > 1) "${scoreVal}nb" else "nb"
                        playDesc.contains("four") || scoreVal == 4 -> "4"
                        playDesc.contains("six") || scoreVal == 6 -> "6"
                        scoreVal == 0 -> "•"
                        else -> scoreVal.toString()
                    }
                    recentBalls.add(ballBadge)
                }

                val badge = when {
                    isDismissal || playDesc.contains("out") -> "W"
                    playDesc.contains("four") || scoreVal == 4 -> "4"
                    playDesc.contains("six") || scoreVal == 6 -> "6"
                    actualOver.isNotEmpty() -> scoreVal.toString()
                    else -> "NOTE"
                }

                val isHighlight = badge == "W" || badge == "4" || badge == "6"

                val bodyParts = mutableListOf<String>()
                if (isDismissal && dismissalText.isNotEmpty()) {
                    bodyParts.add("OUT! $dismissalText")
                }
                if (mainText.isNotEmpty()) bodyParts.add(mainText)
                if (preText.isNotEmpty()) bodyParts.add(preText)
                if (postText.isNotEmpty()) bodyParts.add(postText)

                val fullBody = bodyParts.joinToString("\n\n").trim()
                if (shortText.isEmpty() && fullBody.isEmpty()) continue

                parsedCommentaries.add(
                    CricketCommentaryItem(
                        overText = if (actualOver.isNotEmpty()) "$actualOver ov" else "",
                        badgeText = badge,
                        isBoundaryOrWicket = isHighlight,
                        headerText = if (shortText.isNotEmpty()) shortText else "Match Update",
                        bodyText = fullBody
                    )
                )
            }

            // Fallback to match notes if ball-by-ball commentary list is empty
            if (parsedCommentaries.isEmpty()) {
                val notes = root.optJSONArray("notes")
                if (notes != null) {
                    for (idx in notes.length() - 1 downTo 0) {
                        val note = notes.optJSONObject(idx) ?: continue
                        val noteText = cleanHtml(note.optString("text", ""))
                        if (noteText.isNotEmpty()) {
                            parsedCommentaries.add(
                                CricketCommentaryItem(
                                    overText = "",
                                    badgeText = "•",
                                    isBoundaryOrWicket = false,
                                    headerText = "Match Note",
                                    bodyText = noteText
                                )
                            )
                        }
                    }
                }
            }

            CricketMatchDetails(
                matchTitle = matchTitle,
                scoreLine = match.scoreLine,
                statusLine = match.statusLine,
                battersLine = battersLine,
                bowlerLine = bowlerLine,
                activePlayersSummary = activePlayersSummary,
                recentBalls = recentBalls.reversed(),
                commentaries = parsedCommentaries
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun compactPlayerName(rawName: String): String {
        val parts = rawName.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (parts.isEmpty()) return ""
        if (parts.size == 1) return parts[0]
        val firstInitial = parts.first().first().uppercaseChar()
        val lastName = parts.last()
        return "$firstInitial. $lastName"
    }

    private fun formatBatter(obj: JSONObject?, onStrike: Boolean, compact: Boolean = false): String? {
        if (obj == null) return null
        val athlete = obj.optJSONObject("athlete") ?: return null
        val fullDisplayName = athlete.optString("displayName", athlete.optString("name", athlete.optString("shortName", ""))).trim()
        if (fullDisplayName.isEmpty()) return null
        val name = if (compact) compactPlayerName(fullDisplayName) else fullDisplayName
        val runs = obj.optInt("totalRuns", obj.optInt("runs", 0))
        val balls = obj.optInt("faced", 0)
        val star = if (onStrike) "*" else ""
        return if (compact) {
            "$name$star $runs($balls)"
        } else {
            "$name$star $runs ($balls)"
        }
    }

    private fun formatBowler(obj: JSONObject?, compact: Boolean = false): String? {
        if (obj == null) return null
        val athlete = obj.optJSONObject("athlete") ?: return null
        val fullDisplayName = athlete.optString("displayName", athlete.optString("name", athlete.optString("shortName", ""))).trim()
        if (fullDisplayName.isEmpty()) return null
        val name = if (compact) compactPlayerName(fullDisplayName) else fullDisplayName
        val overs = obj.optString("overs", "0")
        val wickets = obj.optInt("wickets", 0)
        val conceded = obj.optInt("conceded", 0)
        return if (compact) {
            "$name $wickets/$conceded ($overs)"
        } else {
            "$name $wickets/$conceded ($overs ov)"
        }
    }

    private fun cleanHtml(raw: String): String {
        if (raw.isEmpty()) return ""
        return Html.fromHtml(raw, Html.FROM_HTML_MODE_LEGACY).toString().trim()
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
