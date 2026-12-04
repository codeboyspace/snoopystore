package com.quackkey.quickpeek.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SnoopyGifCollectionTest {
    @Test
    fun gifIndexCyclesAndWrapsAfterTheLastItem() {
        assertEquals(0, SnoopyGifCollection.gifIndex(0, 3))
        assertEquals(1, SnoopyGifCollection.gifIndex(1, 3))
        assertEquals(2, SnoopyGifCollection.gifIndex(2, 3))
        assertEquals(0, SnoopyGifCollection.gifIndex(3, 3))
    }

    @Test
    fun gifIndexRecoversFromAStaleNegativeValue() {
        assertEquals(2, SnoopyGifCollection.gifIndex(-1, 3))
    }

    @Test
    fun gifIndexRejectsAnEmptyCollection() {
        assertThrows(IllegalArgumentException::class.java) {
            SnoopyGifCollection.gifIndex(0, 0)
        }
    }
}
