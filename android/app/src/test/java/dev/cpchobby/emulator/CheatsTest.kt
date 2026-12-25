package dev.cpchobby.emulator

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class CheatsTest {
    private val list = CheatList(sequenceOf(
        "G\tBarbarian II\t100\t414243", "A\tBarbarian 2", "T\tUnlimited lives", "P\t10\t00\t3d", "P\t11\t00\t??",
        "O", "T\tScore\td\t0 – 999", "P\t20\t??\t??", "P\t21\t??\t??", "P\t22\t??\t??",
        "G\tThe Wall", "T\tLives\tn\t0 – 9", "P\t30\t??\t??"))
    private val memory = ByteArray(0x10000).also { "ABC".toByteArray().copyInto(it, 0x100); it[0x10] = 0x3d }

    @Test fun knowsGameByItsBytes() {
        assertEquals(listOf("Barbarian II"), list.loaded(memory).map { it.name })
        assertTrue(list.loaded(ByteArray(0x10000)).isEmpty())
    }

    @Test fun cheatFollowsTheMemory() {
        val (lives, score) = list.games[0].cheats
        assertFalse(lives.isOn(memory))
        assertFalse(lives.isForeign(memory))
        val changed = memory.copyOf()
        lives.bytes()!!.forEach { (a, v) -> changed[a] = v.toByte() }
        assertTrue(lives.isOn(changed))
        assertTrue(lives.isForeign(ByteArray(0x10000) { 1 }))
        assertTrue(score.other && !lives.other)
        assertEquals(mapOf(0x20 to 0, 0x21 to 4, 0x22 to 2), score.bytes("42"))
        assertNull(score.bytes("1000"))
        assertNull(score.bytes("4x"))
    }

    @Test fun numbersGoBothWays() {
        assertEquals(listOf(0x03, 0xe7), Kind.BINARY.bytes("999", 2))
        assertNull(Kind.BINARY.bytes("65536", 2))
        assertEquals(listOf(0x09, 0x99), Kind.BCD.bytes("999", 2))
        assertEquals(listOf(0x30, 0x37), Kind.ASCII.bytes("7", 2))
        assertEquals(listOf(5, 5), Kind.SAME.bytes("5", 2))
        assertEquals(listOf(0x5b, 0x5c), Kind.HEX.bytes("5b5c", 2))
        for (kind in listOf(Kind.BINARY, Kind.BCD, Kind.DIGITS, Kind.ASCII)) assertEquals("42", kind.text(kind.bytes("42", 3)!!))
        assertNull(Kind.BCD.text(listOf(0xff)))
        assertEquals(0xbf26L, Kind.number("&BF26"))
        assertNull(Kind.number("&-1"))
        assertNull(Kind.number(""))
    }

    @Test fun findsNames() {
        assertEquals(1, list.search("barbarian 2").size)
        assertEquals("The Wall", list.search("wall").single().name)
        assertEquals("Barbarian II", list.suggest("Barbarian II (1989)(Palace)[cr].dsk").single().name)
        assertTrue(list.suggest("Zynaps").isEmpty())
    }

    @Test fun searchNarrowsDown() {
        val search = CheatSearch()
        val one = ByteArray(100).also { it[5] = 3; it[9] = 3; it[70] = -56 }
        search.keep(one, 3)
        assertEquals(listOf(5, 9), search.found(10))
        search.keep(one.copyOf().also { it[5] = 2 }, CheatSearch.Change.LESS)
        assertEquals(listOf(5), search.found(10))
        search.start(one)
        search.keep(one.copyOf().also { it[70] = -55 }, CheatSearch.Change.MORE)
        assertEquals(listOf(70), search.found(10))
    }

    @Test fun readsTheRealList() {
        val file = File("src/main/assets/pokes.txt")
        assumeTrue(file.exists())
        val real = file.useLines { CheatList(it) }
        assertTrue(real.games.size > 800)
        assertTrue(real.games.all { g -> g.cheats.isNotEmpty() && g.cheats.all { c -> (c.kind != null) == c.pokes.any { it.value == null } } })
        assertTrue(real.search("jet set willy").isNotEmpty())
    }
}
