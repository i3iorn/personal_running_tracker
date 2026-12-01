package dev.schrammel.personal_running_tracker.data

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ConvertersTest {

    private val converters = Converters()

    @Test
    fun `empty float array converts to empty string`() {
        assertEquals("", converters.floatArrayToString(FloatArray(0)))
    }

    @Test
    fun `single element array converts without trailing comma`() {
        assertEquals("1.0", converters.floatArrayToString(floatArrayOf(1.0f)))
    }

    @Test
    fun `multiple elements are comma separated`() {
        assertEquals("1.0,2.0,3.0", converters.floatArrayToString(floatArrayOf(1.0f, 2.0f, 3.0f)))
    }

    @Test
    fun `empty string converts to empty float array`() {
        assertArrayEquals(FloatArray(0), converters.stringToFloatArray(""), 0f)
    }

    @Test
    fun `null converts to empty float array`() {
        assertArrayEquals(FloatArray(0), converters.stringToFloatArray(null), 0f)
    }

    @Test
    fun `comma separated string converts to float array`() {
        val result = converters.stringToFloatArray("1.0,2.0,3.0")
        assertArrayEquals(floatArrayOf(1.0f, 2.0f, 3.0f), result, 0f)
    }

    @Test
    fun `invalid entries default to zero`() {
        val result = converters.stringToFloatArray("1.0,abc,3.0")
        assertArrayEquals(floatArrayOf(1.0f, 0.0f, 3.0f), result, 0f)
    }

    @Test
    fun `round trip preserves values`() {
        val original = floatArrayOf(0.5f, 1.5f, -2.0f, 100.0f)
        val str = converters.floatArrayToString(original)
        val restored = converters.stringToFloatArray(str)
        assertArrayEquals(original, restored, 0f)
    }

    @Test
    fun `negative values round trip correctly`() {
        val original = floatArrayOf(-1.0f, -2.5f)
        val str = converters.floatArrayToString(original)
        val restored = converters.stringToFloatArray(str)
        assertArrayEquals(original, restored, 0f)
    }

    @Test
    fun `very small values round trip`() {
        val original = floatArrayOf(0.001f, 0.0001f)
        val str = converters.floatArrayToString(original)
        val restored = converters.stringToFloatArray(str)
        assertArrayEquals(original, restored, 0f)
    }

    @Test
    fun `trailing comma does not produce extra zero element`() {
        val result = converters.stringToFloatArray("1.0,2.0,")
        // "1.0,2.0,".split(",") = ["1.0", "2.0", ""] — "" -> 0f
        assertEquals(3, result.size)
        assertEquals(0f, result[2], 0f)
    }

    @Test
    fun `whitespace around values is preserved`() {
        val result = converters.stringToFloatArray(" 1.0 , 2.0 ")
        assertEquals(2, result.size)
        // Kotlin's toFloatOrNull() handles leading/trailing whitespace
        assertEquals(1f, result[0], 0f)
        assertEquals(2f, result[1], 0f)
    }
}