package ir.pestoo.myket.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NewDisguiseScreensTest {

    @Test
    fun `basic precedence is respected`() {
        assertEquals(7.0, evaluateExpression("1+2*3")!!, 1e-9)
        assertEquals(9.0, evaluateExpression("10-5+4")!!, 1e-9)
    }

    @Test
    fun `parentheses are not supported and return null`() {
        assertNull(evaluateExpression("(1+2)"))
    }

    @Test
    fun `multiplication and division with unicode symbols`() {
        assertEquals(6.0, evaluateExpression("2×3")!!, 1e-9)
        assertEquals(4.0, evaluateExpression("8÷2")!!, 1e-9)
        assertEquals(4.0, evaluateExpression("8/2")!!, 1e-9)
    }

    @Test
    fun `power is right associative`() {
        assertEquals(512.0, evaluateExpression("2^3^2")!!, 1e-9)
    }

    @Test
    fun `negative numbers are supported`() {
        assertEquals(-5.0, evaluateExpression("-5")!!, 1e-9)
        assertEquals(1.0, evaluateExpression("3+-2")!!, 1e-9)
    }

    @Test
    fun `invalid input returns null`() {
        assertNull(evaluateExpression(""))
        assertNull(evaluateExpression("1+"))
        assertNull(evaluateExpression("abc"))
        assertNull(evaluateExpression("1/0"))
    }

    @Test
    fun `countdown formatting rounds up to whole seconds`() {
        assertEquals("00:00", formatCountdown(0))
        assertEquals("00:01", formatCountdown(1))
        assertEquals("01:00", formatCountdown(60_000))
        assertEquals("01:01", formatCountdown(60_001))
        assertEquals("10:00", formatCountdown(600_000))
    }
}
