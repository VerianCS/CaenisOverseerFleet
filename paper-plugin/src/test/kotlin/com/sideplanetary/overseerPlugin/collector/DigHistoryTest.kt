package com.sideplanetary.overseerPlugin.collector

import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DigHistoryTest {
    private val world=UUID.randomUUID()

    /** 130 real digs recorded on Paper 26.3: ores on the front of a stone cube, then a tunnel to 12 buried diamonds. */
    @Test
    fun `replaying a recorded tunnel finds exactly the hidden diamonds`() {
        val history=DigHistory()
        val dug=HashSet<Triple<Int,Int,Int>>()
        fun solid(p: Triple<Int,Int,Int>)=p !in dug && (p.second==74 || (p.first in -10..0 && p.second in 75..81 && p.third in 26..36))
        val hidden=ArrayList<Triple<Int,Int,Int>>()
        javaClass.getResource("/live-tunnel-2026-12-24.csv")!!.readText().trim().lines().forEach { line ->
            val (block,sx,sy,sz)=line.trim().split(','); val x=sx.toInt(); val y=sy.toInt(); val z=sz.toInt()
            var open=0
            DigHistory.FACES.forEachIndexed { i,o -> if(!solid(Triple(x+o[0],y+o[1],z+o[2]))) open=open or (1 shl i) }
            assertTrue(open!=0 || Triple(x,y,z) in dug,"a player always digs from an open side")
            val natural=history.dig(world,x,y,z,open)
            if(block.endsWith("_ORE") && history.firstOfVein(block,x,y,z) && natural==0) hidden+=Triple(x,y,z)
            dug+=Triple(x,y,z)
        }
        // Two of the 12 touch the diamond ores on the front, so they belong to veins that were already in sight.
        val inSight=setOf(Triple(-9,75,30),Triple(-9,75,33))
        assertEquals(listOf(-9,-6,-3).flatMap { x -> listOf(27,30,33,35).map { z -> Triple(x,75,z) } }.toSet()-inSight,hidden.toSet())
        assertEquals(10,hidden.size)
        assertEquals(130,history.digs)
        history.reported()
        assertEquals(0,history.digs)
    }

    @Test
    fun `cave openings stay natural, veins count once and worlds are separate`() {
        val history=DigHistory()
        assertEquals(1,history.dig(world,0,0,0,1))              // +x side is a cave
        assertTrue(history.firstOfVein("DIAMOND_ORE",0,0,0))
        assertEquals(0,history.dig(world,0,1,0,8))              // only opening is the block just dug below
        assertFalse(history.firstOfVein("DEEPSLATE_DIAMOND_ORE",0,1,0))
        assertTrue(history.firstOfVein("GOLD_ORE",0,1,0))
        assertEquals(8,history.dig(UUID.randomUUID(),0,2,0,8))  // same coordinates in another world
    }

    @Test
    fun `old digs are forgotten`() {
        val history=DigHistory(2)
        for(x in listOf(0,10,20)) history.dig(world,x,0,0,0)
        assertEquals(2,history.dig(world,1,0,0,2))              // block at x=0 has been evicted
    }
}
