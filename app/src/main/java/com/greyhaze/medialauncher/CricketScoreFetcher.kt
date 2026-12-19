package com.greyhaze.medialauncher

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class CricketBall(
    val label: String,
    val overNumber: Int
)

data class ScorecardBatter(
    val name: String,
    val dismissal: String,
    val runs: String,
    val balls: String,
    val fours: String,
    val sixes: String,
    val strikeRate: String,
    val isActive: Boolean,
    val isNotOut: Boolean
)

data class ScorecardBowler(
    val name: String,
    val overs: String,
    val maidens: String,
    val runs: String,
    val wickets: String,
    val economy: String
)

data class ScorecardFallOfWicket(
    val wicketNumber: Int,
    val runs: Int,
    val batterName: String,
    val over: String
)

data class ScorecardInnings(
    val period: Int,
    val teamName: String,
    val teamAbbr: String,
    val scoreHeader: String,
    val extrasLine: String,
    val batters: List<ScorecardBatter>,
    val bowlers: List<ScorecardBowler>,
    val isCurrent: Boolean,
    val fallOfWickets: List<ScorecardFallOfWicket> = emptyList()
)

data class CricketMatchScore(
    val leagueId: String,
    val eventId: String,
    val scoreLine: String,
    val statusLine: String,
    val isLive: Boolean,
    val isFinished: Boolean = false,
    val recentBalls: List<CricketBall> = emptyList(),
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
    val recentBalls: List<CricketBall>,
    val commentaries: List<CricketCommentaryItem>,
    val lastBallTimestampMs: Long = 0L,
    val inningsList: List<ScorecardInnings> = emptyList()
)

object CricketScoreFetcher {
    private const val ESPN_HEADER_URL = "https://site.api.espn.com/apis/v2/scoreboard/header?sport=cricket"
    internal const val POST_MATCH_RETENTION_MS = 60L * 60L * 1000L // 1 hour

    private val postMatchFirstSeenMs = mutableMapOf<String, Long>()
    private val seenLiveEventIds = mutableSetOf<String>()

    fun fetchIndiaLiveMatch(): CricketMatchScore? {
        return fetchIndiaMatchWithDetails()?.first
    }

    internal fun fetchIndiaMatchWithDetails(): Pair<CricketMatchScore, CricketMatchDetails?>? {
        return try {
            val jsonStr = httpGet(ESPN_HEADER_URL) ?: return null
            val candidates = parseIndiaCandidates(jsonStr)
            if (candidates.isEmpty()) return null

            val nowMs = System.currentTimeMillis()

            // Prefer any in-progress match (including Stumps, Lunch, Tea, Innings Break, Delays)
            val liveCandidate = candidates.firstOrNull { !it.isFinished }
            if (liveCandidate != null) {
                seenLiveEventIds.add(liveCandidate.eventId)
                val details = fetchMatchDetails(liveCandidate)
                val enriched = enrichMatchWithDetails(liveCandidate, details)
                return enriched to details
            }

            // Otherwise check recently finished matches (keep visible for 1 hour after conclusion)
            for (finishedCandidate in candidates.filter { it.isFinished }) {
                val details = fetchMatchDetails(finishedCandidate)
                val lastBallTs = details?.lastBallTimestampMs ?: 0L
                val isWithinRetention = isFinishedMatchEligible(
                    eventId = finishedCandidate.eventId,
                    lastBallTimestampMs = lastBallTs,
                    nowMs = nowMs
                )
                if (isWithinRetention) {
                    val enriched = enrichMatchWithDetails(finishedCandidate, details)
                    return enriched to details
                }
            }
            null
        } catch (_: Exception) {
            null
        }
    }

    internal fun isFinishedMatchEligible(
        eventId: String,
        lastBallTimestampMs: Long,
        nowMs: Long
    ): Boolean {
        if (lastBallTimestampMs > 0L) {
            return (nowMs - lastBallTimestampMs) <= POST_MATCH_RETENTION_MS
        }
        if (seenLiveEventIds.contains(eventId)) {
            val firstSeen = postMatchFirstSeenMs.getOrPut(eventId) { nowMs }
            return (nowMs - firstSeen) <= POST_MATCH_RETENTION_MS
        }
        return false
    }

    internal fun markSeenLiveForTest(eventId: String) {
        seenLiveEventIds.add(eventId)
    }

    internal fun clearRetentionStateForTest() {
        seenLiveEventIds.clear()
        postMatchFirstSeenMs.clear()
    }

    private fun enrichMatchWithDetails(
        baseMatch: CricketMatchScore,
        details: CricketMatchDetails?
    ): CricketMatchScore {
        return if (details != null) {
            baseMatch.copy(
                recentBalls = details.recentBalls,
                battersLine = details.battersLine,
                bowlerLine = details.bowlerLine
            )
        } else {
            baseMatch
        }
    }

    internal fun parseIndiaCandidates(jsonStr: String): List<CricketMatchScore> {
        val results = mutableListOf<CricketMatchScore>()
        val root = JSONObject(jsonStr)
        val sports = root.optJSONArray("sports") ?: return results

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
                    val status = event.optString("status", "")
                    val typeObj = fullStatus?.optJSONObject("type")
                    val state = typeObj?.optString("state", status) ?: status

                    // Include both in-progress ("in", including breaks/stumps) and concluded ("post") matches
                    val isInProgress = state == "in" || status == "in"
                    val isFinished = !isInProgress && (state == "post" || status == "post")
                    if (!isInProgress && !isFinished) continue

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

                        val marker = if (!isFinished && id == battingTeamId && score.isNotEmpty()) "*" else ""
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
                    val typeDescription = typeObj?.optString("description", "")?.trim() ?: ""
                    val summary = fullStatus?.optString("longSummary", "")?.takeIf { it.isNotEmpty() }
                        ?: fullStatus?.optString("summary", "")?.takeIf { it.isNotEmpty() }
                        ?: event.optString("summary", "").trim()

                    val statusParts = mutableListOf<String>()
                    fun addPart(part: String) {
                        if (part.isNotEmpty() && statusParts.none { it.equals(part, ignoreCase = true) }) {
                            statusParts.add(part)
                        }
                    }

                    addPart(title)
                    addPart(session)
                    if (typeDescription.isNotEmpty() &&
                        !typeDescription.equals("Live", ignoreCase = true) &&
                        !typeDescription.equals("Result", ignoreCase = true)
                    ) {
                        addPart(typeDescription)
                    }
                    if (summary.isNotEmpty() && !summary.equals("Live", ignoreCase = true)) {
                        addPart(summary)
                    }

                    val statusLine = if (statusParts.isNotEmpty()) {
                        statusParts.joinToString(" • ")
                    } else if (isFinished) {
                        "Final"
                    } else {
                        "LIVE"
                    }

                    results.add(
                        CricketMatchScore(
                            leagueId = leagueId,
                            eventId = eventId,
                            scoreLine = scoreLine,
                            statusLine = statusLine,
                            isLive = true,
                            isFinished = isFinished
                        )
                    )
                }
            }
        }
        return results
    }

    fun fetchMatchDetails(match: CricketMatchScore): CricketMatchDetails? {
        if (match.leagueId.isEmpty() || match.eventId.isEmpty()) return null
        val summaryUrl = "https://site.api.espn.com/apis/site/v2/sports/cricket/${match.leagueId}/summary?event=${match.eventId}"
        val jsonStr = httpGet(summaryUrl) ?: return null
        return parseMatchDetails(jsonStr, match)
    }

    internal fun parseMatchDetails(jsonStr: String, match: CricketMatchScore): CricketMatchDetails? {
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
            var lastBallTimestampMs = 0L
            val recentBalls = mutableListOf<CricketBall>()
            val parsedCommentaries = mutableListOf<CricketCommentaryItem>()

            for (item in commList) {
                val ts = item.optLong("bbbTimestamp", 0L)
                if (ts > lastBallTimestampMs) {
                    lastBallTimestampMs = ts
                }

                val overObj = item.optJSONObject("over")
                val actualOver = overObj?.optString("overs", "")?.takeIf { it.isNotEmpty() && it != "0" && it != "0.0" }
                    ?: overObj?.optDouble("actual", 0.0)?.takeIf { it > 0.0 }?.toString()
                    ?: ""
                val overNum = overObj?.optInt("number", 0)?.takeIf { it > 0 }
                    ?: actualOver.substringBefore(".").toIntOrNull()?.plus(1)
                    ?: -1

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

                // Collect up to 18 recent deliveries with over numbers for full-width display
                if (actualOver.isNotEmpty() && recentBalls.size < 18) {
                    val ballBadge = when {
                        isDismissal || playDesc.contains("out") -> "W"
                        playDesc.contains("wide") -> if (scoreVal > 1) "${scoreVal}wd" else "wd"
                        playDesc.contains("no ball") -> if (scoreVal > 1) "${scoreVal}nb" else "nb"
                        playDesc.contains("four") || scoreVal == 4 -> "4"
                        playDesc.contains("six") || scoreVal == 6 -> "6"
                        scoreVal == 0 -> "•"
                        else -> scoreVal.toString()
                    }
                    recentBalls.add(CricketBall(label = ballBadge, overNumber = overNum))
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

            val inningsList = parseScorecardInnings(root, comp)

            CricketMatchDetails(
                matchTitle = matchTitle,
                scoreLine = match.scoreLine,
                statusLine = match.statusLine,
                battersLine = battersLine,
                bowlerLine = bowlerLine,
                activePlayersSummary = activePlayersSummary,
                recentBalls = recentBalls,
                commentaries = parsedCommentaries,
                lastBallTimestampMs = lastBallTimestampMs,
                inningsList = inningsList
            )
        } catch (_: Exception) {
            null
        }
    }

    private data class InningsMeta(
        val period: Int,
        val teamName: String,
        val teamAbbr: String,
        val scoreHeader: String,
        val extrasLine: String,
        val isCurrent: Boolean,
        val fallOfWickets: List<ScorecardFallOfWicket>
    )

    private fun extractStatMap(statsObj: JSONObject?): Map<String, String> {
        val result = mutableMapOf<String, String>()
        val statsArr = statsObj?.optJSONArray("categories")?.optJSONObject(0)?.optJSONArray("stats")
            ?: return result
        for (i in 0 until statsArr.length()) {
            val s = statsArr.optJSONObject(i) ?: continue
            val name = s.optString("name", "")
            if (name.isNotEmpty()) {
                result[name] = s.optString("displayValue", "")
            }
        }
        return result
    }

    internal fun parseScorecardInnings(root: JSONObject, comp: JSONObject?): List<ScorecardInnings> {
        val metaByPeriod = mutableMapOf<Int, InningsMeta>()

        val competitors = comp?.optJSONArray("competitors")
        if (competitors != null) {
            for (c in 0 until competitors.length()) {
                val competitor = competitors.optJSONObject(c) ?: continue
                val team = competitor.optJSONObject("team")
                val teamName = team?.optString("displayName", team.optString("name", "")) ?: ""
                val teamAbbr = team?.optString("abbreviation", teamName) ?: teamName
                val linescores = competitor.optJSONArray("linescores") ?: continue

                for (l in 0 until linescores.length()) {
                    val ls = linescores.optJSONObject(l) ?: continue
                    if (!ls.optBoolean("isBatting", false)) continue
                    val period = ls.optInt("period", 0)
                    if (period <= 0) continue

                    val rawScore = ls.optString("score", "").trim()
                    val oversVal = ls.optDouble("overs", 0.0)
                    val scoreBase = if (rawScore.isNotEmpty()) {
                        rawScore
                    } else {
                        val runs = ls.optInt("runs", 0)
                        val wickets = ls.optInt("wickets", 0)
                        if (wickets >= 10) "$runs" else "$runs/$wickets"
                    }
                    val scoreHeader = if (oversVal > 0.0 && !scoreBase.contains("ov", ignoreCase = true)) {
                        val oversText = if (oversVal % 1.0 == 0.0) oversVal.toInt().toString() else oversVal.toString()
                        "$scoreBase ($oversText ov)"
                    } else {
                        scoreBase
                    }

                    val statMap = extractStatMap(ls.optJSONObject("statistics"))
                    val totalExtras = statMap["extras"]?.toIntOrNull() ?: 0
                    val extrasParts = mutableListOf<String>()
                    fun addExtra(key: String, label: String) {
                        val v = statMap[key]?.toIntOrNull() ?: 0
                        if (v > 0) extrasParts.add("$label $v")
                    }
                    addExtra("byes", "b")
                    addExtra("legbyes", "lb")
                    addExtra("wides", "w")
                    addExtra("noballs", "nb")
                    val extrasLine = when {
                        totalExtras > 0 && extrasParts.isNotEmpty() ->
                            "Extras: $totalExtras (${extrasParts.joinToString(", ")})"
                        totalExtras > 0 -> "Extras: $totalExtras"
                        else -> ""
                    }

                    val fowList = mutableListOf<ScorecardFallOfWicket>()
                    val fowArr = ls.optJSONArray("fow")
                    if (fowArr != null) {
                        for (f in 0 until fowArr.length()) {
                            val fowObj = fowArr.optJSONObject(f) ?: continue
                            val wicketNumber = fowObj.optInt("wicketNumber", f + 1)
                            val runs = fowObj.optInt("runs", 0)
                            val wicketOverRaw = fowObj.optString("wicketOver", "").trim()
                            val athlete = fowObj.optJSONObject("athlete")
                            val batterName = athlete?.optString(
                                "displayName",
                                athlete.optString("shortName", athlete.optString("name", ""))
                            )?.trim() ?: ""
                            if (batterName.isNotEmpty() || wicketOverRaw.isNotEmpty()) {
                                fowList.add(
                                    ScorecardFallOfWicket(
                                        wicketNumber = wicketNumber,
                                        runs = runs,
                                        batterName = batterName,
                                        over = wicketOverRaw
                                    )
                                )
                            }
                        }
                        fowList.sortBy { it.wicketNumber }
                    }

                    metaByPeriod[period] = InningsMeta(
                        period = period,
                        teamName = teamName,
                        teamAbbr = teamAbbr,
                        scoreHeader = scoreHeader,
                        extrasLine = extrasLine,
                        isCurrent = ls.optInt("isCurrent", 0) == 1,
                        fallOfWickets = fowList
                    )
                }
            }
        }

        val battersByPeriod = mutableMapOf<Int, MutableList<Pair<Int, ScorecardBatter>>>()
        val bowlersByPeriod = mutableMapOf<Int, MutableList<Pair<Int, ScorecardBowler>>>()

        val rosters = root.optJSONArray("rosters") ?: return emptyList()
        for (r in 0 until rosters.length()) {
            val rosterObj = rosters.optJSONObject(r) ?: continue
            val rosterArr = rosterObj.optJSONArray("roster") ?: continue
            for (p in 0 until rosterArr.length()) {
                val player = rosterArr.optJSONObject(p) ?: continue
                val athlete = player.optJSONObject("athlete") ?: continue
                val playerName = athlete.optString(
                    "displayName",
                    athlete.optString("name", athlete.optString("shortName", ""))
                ).trim()
                if (playerName.isEmpty()) continue

                val linescores = player.optJSONArray("linescores") ?: continue
                for (l in 0 until linescores.length()) {
                    val periodLs = linescores.optJSONObject(l) ?: continue
                    val period = periodLs.optInt("period", 0)
                    if (period <= 0) continue

                    val sub = periodLs.optJSONArray("linescores")?.optJSONObject(0) ?: periodLs
                    val statsObj = sub.optJSONObject("statistics") ?: periodLs.optJSONObject("statistics")
                    val statMap = extractStatMap(statsObj)

                    if (statMap["batted"] == "1") {
                        val pos = statMap["battingPosition"]?.toIntOrNull() ?: 99
                        val battingObj = statsObj?.optJSONObject("batting")
                        val isActive = battingObj?.optBoolean("active", false) == true
                        val outShortText = cleanHtml(
                            battingObj?.optJSONObject("outDetails")?.optString("shortText", "") ?: ""
                        )
                        val isNotOut = statMap["notouts"] == "1" ||
                            statMap["outs"] == "0" ||
                            outShortText.equals("not out", ignoreCase = true) ||
                            isActive
                        val dismissal = when {
                            outShortText.isNotEmpty() -> outShortText
                            isNotOut -> "not out"
                            else -> ""
                        }

                        val batter = ScorecardBatter(
                            name = playerName,
                            dismissal = dismissal,
                            runs = statMap["runs"] ?: "0",
                            balls = statMap["ballsFaced"] ?: "0",
                            fours = statMap["fours"] ?: "0",
                            sixes = statMap["sixes"] ?: "0",
                            strikeRate = statMap["strikeRate"] ?: "-",
                            isActive = isActive,
                            isNotOut = isNotOut
                        )
                        battersByPeriod.getOrPut(period) { mutableListOf() }.add(pos to batter)
                    }

                    if (statMap["inningsBowled"] == "1") {
                        val pos = statMap["bowlingPosition"]?.toIntOrNull() ?: 99
                        val bowler = ScorecardBowler(
                            name = playerName,
                            overs = statMap["overs"] ?: "0",
                            maidens = statMap["maidens"] ?: "0",
                            runs = statMap["conceded"] ?: "0",
                            wickets = statMap["wickets"] ?: "0",
                            economy = statMap["economyRate"] ?: "-"
                        )
                        bowlersByPeriod.getOrPut(period) { mutableListOf() }.add(pos to bowler)
                    }
                }
            }
        }

        val allPeriods = (metaByPeriod.keys + battersByPeriod.keys + bowlersByPeriod.keys).toSortedSet()
        val inningsList = mutableListOf<ScorecardInnings>()
        for (period in allPeriods) {
            val batters = battersByPeriod[period]?.sortedBy { it.first }?.map { it.second } ?: emptyList()
            val bowlers = bowlersByPeriod[period]?.sortedBy { it.first }?.map { it.second } ?: emptyList()
            if (batters.isEmpty() && bowlers.isEmpty()) continue

            val meta = metaByPeriod[period]
            inningsList.add(
                ScorecardInnings(
                    period = period,
                    teamName = meta?.teamName ?: "Innings $period",
                    teamAbbr = meta?.teamAbbr ?: "INN $period",
                    scoreHeader = meta?.scoreHeader ?: "",
                    extrasLine = meta?.extrasLine ?: "",
                    batters = batters,
                    bowlers = bowlers,
                    isCurrent = meta?.isCurrent ?: false,
                    fallOfWickets = meta?.fallOfWickets ?: emptyList()
                )
            )
        }
        return inningsList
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

    internal fun cleanHtml(raw: String): String {
        if (raw.isEmpty()) return ""
        return raw
            .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("<[^>]+>"), "")
            .replace("&amp;", "&")
            .replace("&dagger;", "†")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&nbsp;", " ")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace(Regex("\\s{2,}"), " ")
            .trim()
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
