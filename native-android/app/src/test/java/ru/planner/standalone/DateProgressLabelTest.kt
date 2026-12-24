package ru.planner.standalone
import org.junit.Test
import org.junit.Assert.assertEquals
import java.time.LocalDate
class DateProgressLabelTest {
    @Test fun russianDateAndCount() {
        assertEquals(DateProgressLabel("ЧЕТВЕРГ","24","декабря","2 из 5"), DateProgressLabel.from(LocalDate.of(2026,12,24),2,5))
        assertEquals("0 из 0",DateProgressLabel.from(LocalDate.of(2026,12,25),0,0).progress)
        assertEquals("января",DateProgressLabel.from(LocalDate.of(2027,1,1),5,5).month)
    }
}