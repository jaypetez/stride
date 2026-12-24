package stride

import org.junit.Assert.assertEquals
import org.junit.Test

class ReleaseModulesTest {
    @Test
    fun `finds the debug module and nothing else`() {
        assertEquals(emptyList<String>(), CheckReleaseModulesTask.debugModulesIn(setOf(":core:data", ":feature:settings")))
        assertEquals(listOf(":feature:debug"), CheckReleaseModulesTask.debugModulesIn(setOf(":core:data", ":feature:debug")))
    }
}
