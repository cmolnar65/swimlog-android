package com.cmolnar65.swimlog.account

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkoutDetailParserTest {
    @Test fun lengthsAndRestParseAsExpandableIntervalsWithReadableSummaries() {
        val sections = WorkoutDetailParser.parse(
            """{"workout":{"workout_type":"pool","elapsed_time_ms":90000},"lengths":[
              {"sequence_no":1,"distance_m":25,"elapsed_time_ms":30000,"stroke":"FR","stroke_count":18,"length_type":"active"},
              {"sequence_no":2,"elapsed_time_ms":20000,"length_type":"rest"}
            ]}""",
        )
        val lengths = sections.single { it.title == "Lengths, sets & rest" }

        assertEquals(2, lengths.tiles.size)
        assertEquals("Length 1", lengths.tiles[0].title)
        assertEquals("25 m · Freestyle · 0:30", lengths.tiles[0].summary)
        assertEquals(listOf("Stroke count: 18", "Type: Active"), lengths.tiles[0].details)
        assertEquals("Rest 2", lengths.tiles[1].title)
        assertTrue(lengths.tiles[1].isRest)
    }
}
