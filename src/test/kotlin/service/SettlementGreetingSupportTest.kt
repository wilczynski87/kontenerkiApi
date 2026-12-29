package service

import com.kontenery.service.impl.femaleFromPesel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SettlementGreetingSupportTest {

    @Test
    fun `pesel tenth digit marks female when even and male when odd`() {
        assertEquals(true, femaleFromPesel("00000000020"))
        assertEquals(false, femaleFromPesel("00000000015"))
        assertNull(femaleFromPesel(null))
        assertNull(femaleFromPesel("123"))
    }
}
