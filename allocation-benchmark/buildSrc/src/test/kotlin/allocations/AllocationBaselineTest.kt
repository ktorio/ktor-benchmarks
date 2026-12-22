package allocations

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class AllocationBaselineTest {
    @Test
    fun `selects release baseline for local patch version`() {
        assertEquals(
            "release-3.x",
            deriveAllocationBaseline("3.5.2"),
        )
        assertEquals(
            "release-3.x",
            deriveAllocationBaseline("3.5.3-SNAPSHOT"),
        )
        assertEquals(
            "release-4.x",
            deriveAllocationBaseline("4.1.1"),
        )
    }

    @Test
    fun `requires explicit baseline for local zero patch version`() {
        assertFailsWith<IllegalStateException> {
            deriveAllocationBaseline("3.6.0-SNAPSHOT")
        }
    }

    @Test
    fun `normalizes explicit release branch`() {
        assertEquals(
            "main",
            normalizeAllocationBaseline("main"),
        )
        assertEquals(
            "release-3.x",
            normalizeAllocationBaseline("release/3.x"),
        )
        assertEquals(
            "release-4.x",
            normalizeAllocationBaseline("refs/heads/release/4.x"),
        )
    }

    @Test
    fun `rejects unsupported baseline`() {
        assertFailsWith<IllegalArgumentException> {
            normalizeAllocationBaseline("unknown")
        }
    }
}
