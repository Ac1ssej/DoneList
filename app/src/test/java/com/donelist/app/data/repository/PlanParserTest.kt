package com.donelist.app.data.repository

import org.junit.Assert.*
import org.junit.Test

class PlanParserTest {
    @Test fun statusWinsOverLegacyFieldAndDefaultsToPending() {
        val raw = requireNotNull(javaClass.getResource("/finals.donelist.json")).readText()
        fun status(fields: String) = PlanJsonParser.parse(raw.replace(""""externalStatus": "PENDING",""", fields))
            .items.single().externalStatus.name
        assertEquals("PENDING", status(""))
        assertEquals("DONE", status(""""status":"DONE","""))
        assertEquals("DONE", status(""""externalStatus":"PENDING","status":"DONE","""))
        assertTrue(runCatching { status(""""status":true,""") }.isFailure)
    }

    @Test fun parsesWrappedExamplesAndRejectsInvalidRootsAndTypes() {
        val raw = requireNotNull(javaClass.getResource("/finals.donelist.json")).readText()
        val doc = PlanJsonParser.parse("\uFEFF说明\n```json\n$raw\n```\n以上")
        assertEquals("CS-4", doc.items.single().code)
        assertEquals("计算机系统III", doc.items.single().groupName)
        assertEquals(3, doc.items.single().substeps.size)
        val algorithm = raw.replace("CS-4","ALGO-P3379").replace("期末五科","算法·轻量版")
            .replace("PENDING","DONE").replace("finals-2026-fall","algo-training")
        assertEquals("DONE", PlanJsonParser.parse(algorithm).items.single().externalStatus.name)
        val long = raw.replace("CS-4","🌱".repeat(48))
        PlanJsonParser.parse(long)
        for (bad in listOf("[$raw]",raw+raw,raw.trimEnd().dropLast(1),raw.replace("2550","0.5"),
            raw.replace("1.45","0.59"),raw.replace("1.45","\"1.45\""),raw.replace("60,","0,"),
            raw.replace("2026-12-20","2027-01-01"),raw.replace("HIGH","high"),raw.replace("1,","\"1\","),
            long.replace("🌱","🌱x"),raw.replace("2550,","2550, //err"),raw.replace("2550,","2550,,"))) {
            assertTrue(bad, runCatching { PlanJsonParser.parse(bad) }.isFailure)
        }
    }
}
