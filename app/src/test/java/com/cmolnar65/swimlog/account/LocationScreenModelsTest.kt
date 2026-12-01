package com.cmolnar65.swimlog.account

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocationScreenModelsTest {
    @Test fun locationListParsesOnlyAppVisibleNameAndPoolFields() {
        val locations = LocationResponseParser.parse(
            """{"locations":[{"id":7,"name":"Travel pool","pool_length":25,"pool_unit":"yd","latitude":12.4,"longitude":30.1,"notes":"private"}]}""",
        )
        assertEquals(1, locations.size)
        assertEquals("Travel pool", locations.single().name)
        assertEquals(25.0, locations.single().poolLength!!, 0.0)
        assertEquals("yd", locations.single().poolUnit)
    }

    @Test fun newLocationPayloadContainsOnlyNameAndOptionalPoolMeasurement() {
        val payload = LocationResponseParser.createPayload("Travel pool", "25", "yd")
        assertTrue(payload.contains("\"name\":\"Travel pool\""))
        assertTrue(payload.contains("\"pool_length\":\"25\""))
        assertTrue(payload.contains("\"pool_unit\":\"yd\""))
        assertFalse(payload.contains("latitude"))
        assertFalse(LocationResponseParser.createPayload("Park", null, "m").contains("pool_unit"))
    }

    @Test fun createdLocationResponseProvidesTheOwnerLocationIdForQueueAssignment() {
        val location = LocationResponseParser.parseCreated("""{"id":88,"name":"Travel pool","pool_length":25,"pool_unit":"m"}""")
        assertEquals(88L, location?.id)
        assertEquals("Travel pool", location?.name)
    }
}
