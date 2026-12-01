package com.cmolnar65.swimlog.account

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkoutDetailParserTest {
    @Test fun intervalWithOnlyRestLengthsHasRestHeading() {
        val sections = WorkoutDetailParser.parse(
            """{"workout_type":"pool","laps":[
              {"sequence_no":1,"start_offset_ms":0,"elapsed_time_ms":10000},
              {"sequence_no":2,"start_offset_ms":10000,"elapsed_time_ms":20000,"distance_m":25}
            ],"lengths":[
              {"start_offset_ms":0,"elapsed_time_ms":10000,"length_type":"rest"},
              {"start_offset_ms":10000,"elapsed_time_ms":20000,"length_type":"active","distance_m":25}
            ]}""",
        )
        val intervals = sections.single { it.title == "Intervals & lengths" }.tiles
        assertEquals(listOf("REST", "Interval 2"), intervals.map { it.title })
        assertEquals(listOf("Rest"), intervals.first().children.map { it.title })
        assertTrue(intervals.first().isRest)
    }

    @Test fun lapsAndLengthsAreCombinedWithLengthsExpandedUnderTheirOwningInterval() {
        val sections = WorkoutDetailParser.parse(
            """{"workout_type":"pool","elapsed_time_ms":90000,"laps":[
              {"sequence_no":1,"start_offset_ms":0,"distance_m":50,"elapsed_time_ms":40000},
              {"sequence_no":2,"start_offset_ms":50000,"distance_m":25,"elapsed_time_ms":20000}
            ],"lengths":[
              {"sequence_no":1,"start_offset_ms":0,"distance_m":25,"elapsed_time_ms":15000,"length_type":"active"},
              {"sequence_no":2,"start_offset_ms":15000,"distance_m":25,"elapsed_time_ms":15000,"length_type":"active"},
              {"sequence_no":3,"start_offset_ms":30000,"elapsed_time_ms":10000,"length_type":"rest"},
              {"sequence_no":4,"start_offset_ms":50000,"distance_m":25,"elapsed_time_ms":20000,"length_type":"active"}
            ]}""",
        )

        assertEquals(1, sections.count { it.title == "Intervals & lengths" })
        val intervalSection = sections.single { it.title == "Intervals & lengths" }
        assertFalse(intervalSection.collapsedByDefault)
        val intervals = intervalSection.tiles
        assertEquals(2, intervals.size)
        assertEquals("Interval 1", intervals[0].title)
        assertEquals("50 m · 0:40", intervals[0].summary)
        assertFalse(intervals[0].expandedByDefault)
        assertEquals(listOf("Length 1", "Length 2", "Rest"), intervals[0].children.map { it.title })
        assertEquals("0:10", intervals[0].children.last().summary)
        assertEquals(100, intervals[0].graphProgress)
        assertEquals(50, intervals[1].graphProgress)
    }

    @Test fun missingStartOffsetsUseDurationsToKeepLengthsInsideCollapsedIntervals() {
        val sections = WorkoutDetailParser.parse(
            """{"workout_type":"pool","laps":[
              {"sequence_no":1,"distance_m":50,"elapsed_time_ms":40000},
              {"sequence_no":2,"distance_m":25,"elapsed_time_ms":20000}
            ],"lengths":[
              {"sequence_no":1,"distance_m":25,"elapsed_time_ms":15000,"length_type":"active"},
              {"sequence_no":2,"distance_m":25,"elapsed_time_ms":15000,"length_type":"active"},
              {"sequence_no":3,"elapsed_time_ms":10000,"length_type":"rest"},
              {"sequence_no":4,"distance_m":25,"elapsed_time_ms":20000,"length_type":"active"}
            ]}""",
        )
        val intervals = sections.single { it.title == "Intervals & lengths" }.tiles

        assertEquals(listOf("Interval 1", "Interval 2"), intervals.map { it.title })
        assertEquals(listOf("Length 1", "Length 2", "Rest"), intervals[0].children.map { it.title })
        assertEquals(listOf("Length 4"), intervals[1].children.map { it.title })
        assertTrue(intervals.all { !it.expandedByDefault })
    }

    @Test fun lengthsWithoutAnyGroupingTimesStayBehindOneCollapsedCard() {
        val sections = WorkoutDetailParser.parse(
            """{"workout_type":"pool","laps":[
              {"sequence_no":1,"start_offset_ms":0,"distance_m":50},
              {"sequence_no":2,"start_offset_ms":60000,"distance_m":50}
            ],"lengths":[
              {"sequence_no":1,"distance_m":25},
              {"sequence_no":2,"distance_m":25}
            ]}""",
        )
        val intervals = sections.single { it.title == "Intervals & lengths" }.tiles

        assertEquals(listOf("Interval 1", "Interval 2", "Other lengths"), intervals.map { it.title })
        assertEquals(2, intervals.last().children.size)
        assertFalse(intervals.last().expandedByDefault)
    }

    @Test fun performancesUseVisualPaceBarsAndPreservePersonalBestLabels() {
        val sections = WorkoutDetailParser.parse(
            """{"workout_type":"pool","performances":[
              {"course_unit":"m","distance_value":100,"stroke":"FR","duration_ms":80000,"is_personal_best":true},
              {"course_unit":"m","distance_value":200,"stroke":"BR","duration_ms":200000,"is_personal_best":false}
            ]}""",
        )
        val performances = sections.single { it.title == "Performance" }.performances

        assertEquals(2, performances.size)
        assertTrue(sections.single { it.title == "Performance" }.tiles.isEmpty())
        assertFalse(sections.single { it.title == "Performance" }.collapsedByDefault)
        assertEquals("1:20", performances[0].durationLabel)
        assertEquals("1:20 / 100 m", performances[0].paceLabel)
        assertTrue(performances[0].isPersonalBest)
        assertEquals(100, performances[0].relativePace)
        assertEquals(80, performances[1].relativePace)
    }

    @Test fun lengthsAndRestParseAsExpandableIntervalsWithReadableSummaries() {
        val sections = WorkoutDetailParser.parse(
            """{"workout_type":"pool","elapsed_time_ms":90000,"lengths":[
              {"sequence_no":1,"distance_m":25,"elapsed_time_ms":30000,"stroke":"FR","stroke_count":18,"length_type":"active"},
              {"sequence_no":2,"elapsed_time_ms":20000,"length_type":"rest"}
            ]}""",
        )
        val lengths = sections.single { it.title == "Intervals & lengths" }.tiles.single()

        assertEquals("Lengths", lengths.title)
        assertEquals("2 lengths", lengths.summary)
        assertFalse(lengths.expandedByDefault)
        assertEquals(2, lengths.children.size)
        assertEquals("Length 1", lengths.children[0].title)
        assertEquals("25 m · Freestyle · 0:30", lengths.children[0].summary)
        assertEquals(listOf("Stroke count: 18", "Type: Active"), lengths.children[0].details)
        assertEquals("Rest", lengths.children[1].title)
        assertEquals("0:20", lengths.children[1].summary)
        assertTrue(lengths.children[1].isRest)
    }

    @Test fun repeatedSummaryFieldsAndLongDetailListsStartCollapsed() {
        val sections = WorkoutDetailParser.parse(
            """{"workout_type":"pool","workout_start":"2026-11-01T09:00:00-06:00",
              "workout_end":"2026-11-01T09:01:30-06:00","elapsed_time_ms":90000,
              "average_heart_rate":120,"pool_length_m":25,"device_model":"Watch"}""",
        )

        assertEquals(listOf("More workout details"), sections.map { it.title })
        val extra = sections.first()
        assertTrue(extra.collapsedByDefault)
        assertEquals(
            listOf("Finished: 2026-11-01T09:01:30-06:00", "Pool length: 25 m", "Device Model: Watch"),
            extra.rows,
        )
    }

    @Test fun analyticsAndHeartRateZoneRowsAreCollapsed() {
        val sections = WorkoutDetailParser.parse(
            """{"analytics":{"active_percent":80,"non_moving_time_ms":18000},
              "heart_rate_zones":[{"zone":"Z2","duration_ms":40000}]}""",
        )

        assertEquals(2, sections.size)
        assertTrue(sections.all { it.collapsedByDefault })
    }
}
