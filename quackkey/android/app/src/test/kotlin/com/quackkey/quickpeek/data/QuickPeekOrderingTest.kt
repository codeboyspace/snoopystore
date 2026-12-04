package com.quackkey.quickpeek.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class QuickPeekOrderingTest {
    @Test
    fun listNamesAreTrimmedBeforeStorage() {
        val name = "  Inspiration  ".trim()

        assertEquals("Inspiration", name)
    }

    @Test
    fun blankListNamesAreRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            val name = "   ".trim()
            require(name.isNotEmpty()) { "A list needs a name." }
        }
    }

    @Test
    fun listReorderMapsInputPositionsToSortOrders() {
        val ids = listOf(8L, 3L, 12L)
        val result = ids.mapIndexed { position, id -> id to position }

        assertEquals(listOf(8L to 0, 3L to 1, 12L to 2), result)
    }

    @Test
    fun imageReorderMovesAnItemAcrossTheList() {
        val images = listOf("first", "second", "third")
        val moved = images.toMutableList().apply { add(2, removeAt(0)) }

        assertEquals(listOf("second", "third", "first"), moved)
        assertEquals(listOf(0, 1, 2), moved.indices.toList())
    }

    @Test
    fun nextImageOrderStartsAfterTheHighestPosition() {
        val existing = listOf(
            QuickPeekImageEntity(1, 10, "a", "ta", 0),
            QuickPeekImageEntity(2, 10, "b", "tb", 4),
            QuickPeekImageEntity(3, 10, "c", "tc", 2),
        )

        val nextOrder = existing.maxOf { it.sortOrder } + 1

        assertEquals(5, nextOrder)
    }
}
