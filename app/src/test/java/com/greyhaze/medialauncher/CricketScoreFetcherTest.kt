package com.greyhaze.medialauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CricketScoreFetcherTest {

    @Before
    fun setUp() {
        CricketScoreFetcher.clearRetentionStateForTest()
    }

    @Test
    fun parseIndiaCandidates_keepsTestMatchDuringStumpsAndLunch() {
        val json = """
            {
              "sports": [{
                "leagues": [{
                  "id": "24469",
                  "events": [{
                    "id": "1539443",
                    "title": "2nd Test",
                    "status": "in",
                    "summary": "Stumps",
                    "fullStatus": {
                      "session": "Day 2",
                      "battingTeamId": 6,
                      "summary": "India trail by 240 runs",
                      "longSummary": "India trail by 240 runs with 4 wickets remaining",
                      "type": { "state": "in", "description": "Stumps" }
                    },
                    "competitors": [
                      { "id": "5", "abbreviation": "NZ", "displayName": "New Zealand", "isNational": true, "score": "356" },
                      { "id": "6", "abbreviation": "IND", "displayName": "India", "isNational": true, "score": "116/6 (46 ov)" }
                    ]
                  }]
                }]
              }]
            }
        """.trimIndent()

        val candidates = CricketScoreFetcher.parseIndiaCandidates(json)
        assertEquals(1, candidates.size)
        val match = candidates[0]
        assertTrue(match.isLive)
        assertFalse(match.isFinished)
        assertTrue(match.statusLine.contains("Stumps"))
        assertTrue(match.scoreLine.contains("IND 116/6 (46 ov)*"))
    }

    @Test
    fun parseIndiaCandidates_keepsOdiDuringInningsBreakAndIncludesFinished() {
        val json = """
            {
              "sports": [{
                "leagues": [{
                  "id": "24286",
                  "events": [
                    {
                      "id": "1529237",
                      "title": "3rd ODI",
                      "status": "in",
                      "summary": "Innings break",
                      "fullStatus": {
                        "summary": "Innings break",
                        "type": { "state": "in", "description": "Innings break" }
                      },
                      "competitors": [
                        { "id": "6", "abbreviation": "IND", "displayName": "India", "isNational": true, "score": "311/5" },
                        { "id": "8", "abbreviation": "SL", "displayName": "Sri Lanka", "isNational": true, "score": "" }
                      ]
                    },
                    {
                      "id": "1529238",
                      "title": "2nd ODI",
                      "status": "post",
                      "summary": "Result",
                      "fullStatus": {
                        "longSummary": "India won by 9 wkts (16b rem)",
                        "type": { "state": "post", "description": "Result" }
                      },
                      "competitors": [
                        { "id": "6", "abbreviation": "IND", "displayName": "India", "isNational": true, "score": "314/1" },
                        { "id": "8", "abbreviation": "SL", "displayName": "Sri Lanka", "isNational": true, "score": "311/5" }
                      ]
                    },
                    {
                      "id": "1529239",
                      "title": "4th ODI",
                      "status": "pre",
                      "summary": "Scheduled",
                      "fullStatus": {
                        "type": { "state": "pre", "description": "Scheduled" }
                      },
                      "competitors": [
                        { "id": "6", "abbreviation": "IND", "displayName": "India", "isNational": true, "score": "" },
                        { "id": "8", "abbreviation": "SL", "displayName": "Sri Lanka", "isNational": true, "score": "" }
                      ]
                    }
                  ]
                }]
              }]
            }
        """.trimIndent()

        val candidates = CricketScoreFetcher.parseIndiaCandidates(json)
        assertEquals(2, candidates.size)
        assertFalse(candidates[0].isFinished)
        assertTrue(candidates[0].statusLine.contains("Innings break"))
        assertTrue(candidates[1].isFinished)
        assertTrue(candidates[1].statusLine.contains("India won by 9 wkts"))
    }

    @Test
    fun isFinishedMatchEligible_respectsOneHourRetention() {
        val nowMs = 1_800_000_000_000L
        val thirtyMinAgo = nowMs - (30L * 60L * 1000L)
        val sixtyOneMinAgo = nowMs - (61L * 60L * 1000L)

        assertTrue(CricketScoreFetcher.isFinishedMatchEligible("e1", thirtyMinAgo, nowMs))
        assertFalse(CricketScoreFetcher.isFinishedMatchEligible("e2", sixtyOneMinAgo, nowMs))

        // Without timestamp: unseen finished match is hidden
        assertFalse(CricketScoreFetcher.isFinishedMatchEligible("e3", 0L, nowMs))

        // Without timestamp: previously seen live match stays visible for 1 hour after first seen post
        CricketScoreFetcher.markSeenLiveForTest("e4")
        assertTrue(CricketScoreFetcher.isFinishedMatchEligible("e4", 0L, nowMs))
        assertTrue(CricketScoreFetcher.isFinishedMatchEligible("e4", 0L, nowMs + 59L * 60L * 1000L))
        assertFalse(CricketScoreFetcher.isFinishedMatchEligible("e4", 0L, nowMs + 61L * 60L * 1000L))
    }

    @Test
    fun parseMatchDetails_parsesOverDelimitedBallsAndRosterScorecard() {
        val nowTs = 1_800_000_000_000L
        val summaryJson = """
            {
              "header": {
                "description": "2nd Test, India vs New Zealand",
                "competitions": [{
                  "competitors": [
                    {
                      "team": { "id": "5", "displayName": "New Zealand", "abbreviation": "NZ" },
                      "linescores": [{
                        "period": 1,
                        "isBatting": true,
                        "isCurrent": 0,
                        "score": "356",
                        "overs": 116.3,
                        "statistics": {
                          "categories": [{
                            "stats": [
                              { "name": "extras", "displayValue": "14" },
                              { "name": "byes", "displayValue": "4" },
                              { "name": "legbyes", "displayValue": "2" },
                              { "name": "wides", "displayValue": "5" },
                              { "name": "noballs", "displayValue": "3" }
                            ]
                          }]
                        },
                        "fow": [
                          { "wicketNumber": 1, "runs": 82, "wicketOver": 38.4, "athlete": { "displayName": "Tom Latham" } }
                        ]
                      }]
                    },
                    {
                      "team": { "id": "6", "displayName": "India", "abbreviation": "IND" },
                      "linescores": [{
                        "period": 2,
                        "isBatting": true,
                        "isCurrent": 1,
                        "score": "116/6",
                        "overs": 46.0,
                        "statistics": {
                          "categories": [{
                            "stats": [
                              { "name": "extras", "displayValue": "6" },
                              { "name": "wides", "displayValue": "6" }
                            ]
                          }]
                        },
                        "fow": [
                          { "wicketNumber": 1, "runs": 41, "wicketOver": 4.1, "athlete": { "displayName": "Rohit Sharma" } },
                          { "wicketNumber": 2, "runs": 96, "wicketOver": 26.6, "athlete": { "displayName": "Rishabh Pant" } }
                        ]
                      }]
                    }
                  ],
                  "commentaries": {
                    "b1": { "id": "1", "sequence": 100, "bbbTimestamp": ${nowTs - 120000}, "scoreValue": 0, "shortText": "Smith to Jurel, no run", "text": "Defended", "playType": {"description": "no run"}, "over": { "overs": "46.5", "number": 47 }, "batsman": {"athlete": {"displayName": "Dhruv Jurel"}, "totalRuns": 7, "faced": 44}, "otherBatsman": {"athlete": {"displayName": "Washington Sundar"}, "totalRuns": 10, "faced": 60}, "bowler": {"athlete": {"displayName": "Nathan Smith"}, "overs": "11.5", "wickets": 1, "conceded": 29} },
                    "b2": { "id": "2", "sequence": 101, "bbbTimestamp": ${nowTs - 90000}, "scoreValue": 4, "shortText": "Smith to Jurel, FOUR", "text": "Driven", "playType": {"description": "four"}, "over": { "overs": "46.6", "number": 47 } },
                    "b3": { "id": "3", "sequence": 102, "bbbTimestamp": ${nowTs - 60000}, "scoreValue": 1, "shortText": "Henry to Sundar, 1 run", "text": "Single", "playType": {"description": "1 run"}, "over": { "overs": "47.1", "number": 48 } },
                    "b4": { "id": "4", "sequence": 103, "bbbTimestamp": $nowTs, "scoreValue": 0, "shortText": "Henry to Jurel, OUT", "text": "Edged", "playType": {"description": "out"}, "dismissal": {"dismissal": true, "text": "c &dagger;Blundell b Henry"}, "over": { "overs": "47.2", "number": 48 }, "batsman": {"athlete": {"displayName": "Dhruv Jurel"}, "totalRuns": 11, "faced": 46}, "otherBatsman": {"athlete": {"displayName": "Washington Sundar"}, "totalRuns": 11, "faced": 61}, "bowler": {"athlete": {"displayName": "Matt Henry"}, "overs": "13.2", "wickets": 2, "conceded": 30} }
                  }
                }]
              },
              "rosters": [
                {
                  "team": { "id": "5", "displayName": "New Zealand", "abbreviation": "NZ" },
                  "roster": [
                    {
                      "athlete": { "displayName": "Tom Latham" },
                      "linescores": [{
                        "period": 1,
                        "linescores": [{
                          "statistics": {
                            "categories": [{
                              "stats": [
                                { "name": "batted", "displayValue": "1" },
                                { "name": "battingPosition", "displayValue": "1" },
                                { "name": "runs", "displayValue": "82" },
                                { "name": "ballsFaced", "displayValue": "183" },
                                { "name": "fours", "displayValue": "11" },
                                { "name": "sixes", "displayValue": "0" },
                                { "name": "strikeRate", "displayValue": "44.8" },
                                { "name": "notouts", "displayValue": "0" }
                              ]
                            }],
                            "batting": {
                              "active": false,
                              "outDetails": { "shortText": "c &dagger;Pant b Bumrah" }
                            }
                          }
                        }]
                      }]
                    },
                    {
                      "athlete": { "displayName": "Matt Henry" },
                      "linescores": [{
                        "period": 2,
                        "linescores": [{
                          "statistics": {
                            "categories": [{
                              "stats": [
                                { "name": "inningsBowled", "displayValue": "1" },
                                { "name": "bowlingPosition", "displayValue": "1" },
                                { "name": "overs", "displayValue": "13.2" },
                                { "name": "maidens", "displayValue": "4" },
                                { "name": "conceded", "displayValue": "30" },
                                { "name": "wickets", "displayValue": "2" },
                                { "name": "economyRate", "displayValue": "2.25" }
                              ]
                            }]
                          }
                        }]
                      }]
                    }
                  ]
                },
                {
                  "team": { "id": "6", "displayName": "India", "abbreviation": "IND" },
                  "roster": [
                    {
                      "athlete": { "displayName": "Washington Sundar" },
                      "linescores": [{
                        "period": 2,
                        "linescores": [{
                          "statistics": {
                            "categories": [{
                              "stats": [
                                { "name": "batted", "displayValue": "1" },
                                { "name": "battingPosition", "displayValue": "6" },
                                { "name": "runs", "displayValue": "11" },
                                { "name": "ballsFaced", "displayValue": "61" },
                                { "name": "fours", "displayValue": "0" },
                                { "name": "sixes", "displayValue": "0" },
                                { "name": "strikeRate", "displayValue": "18.0" },
                                { "name": "notouts", "displayValue": "1" }
                              ]
                            }],
                            "batting": { "active": true }
                          }
                        }]
                      }]
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        val match = CricketMatchScore("24469", "1539443", "NZ 356  vs  IND 116/6*", "2nd Test", true)
        val details = CricketScoreFetcher.parseMatchDetails(summaryJson, match)
        assertNotNull(details)
        details!!

        assertEquals(nowTs, details.lastBallTimestampMs)
        assertEquals(4, details.recentBalls.size)
        // Newest-first order with over change from 48 to 47
        assertEquals(listOf("W", "1", "4", "•"), details.recentBalls.map { it.label })
        assertEquals(listOf(48, 48, 47, 47), details.recentBalls.map { it.overNumber })

        assertEquals(2, details.inningsList.size)
        val nzInn = details.inningsList[0]
        assertEquals("NZ", nzInn.teamAbbr)
        assertEquals("356 (116.3 ov)", nzInn.scoreHeader)
        assertEquals("Extras: 14 (b 4, lb 2, w 5, nb 3)", nzInn.extrasLine)
        assertEquals(1, nzInn.batters.size)
        assertEquals("c †Pant b Bumrah", nzInn.batters[0].dismissal)
        assertEquals(1, nzInn.fallOfWickets.size)
        assertEquals(1, nzInn.fallOfWickets[0].wicketNumber)
        assertEquals(82, nzInn.fallOfWickets[0].runs)
        assertEquals("Tom Latham", nzInn.fallOfWickets[0].batterName)
        assertEquals("38.4", nzInn.fallOfWickets[0].over)

        val indInn = details.inningsList[1]
        assertTrue(indInn.isCurrent)
        assertEquals("IND", indInn.teamAbbr)
        assertEquals("116/6 (46 ov)", indInn.scoreHeader)
        assertEquals("Extras: 6 (w 6)", indInn.extrasLine)
        assertEquals(1, indInn.batters.size)
        assertTrue(indInn.batters[0].isActive)
        assertTrue(indInn.batters[0].isNotOut)
        assertEquals("not out", indInn.batters[0].dismissal)
        assertEquals(2, indInn.fallOfWickets.size)
        assertEquals("Rohit Sharma", indInn.fallOfWickets[0].batterName)
        assertEquals(41, indInn.fallOfWickets[0].runs)
        assertEquals("4.1", indInn.fallOfWickets[0].over)
        assertEquals("Rishabh Pant", indInn.fallOfWickets[1].batterName)
        assertEquals(1, indInn.bowlers.size)
        assertEquals("Matt Henry", indInn.bowlers[0].name)
        assertEquals("2", indInn.bowlers[0].wickets)
    }
}
