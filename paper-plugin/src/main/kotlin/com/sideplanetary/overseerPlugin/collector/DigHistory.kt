package com.sideplanetary.overseerPlugin.collector

import java.util.UUID

/**
 * One player's recent digs. A block can only be broken from an open side, so a tunnel always "exposes" the ore it
 * reaches; remembering the player's own digs tells those openings apart from caves that were already there.
 */
class DigHistory(private val capacity: Int=512) {
    private val dug=object: LinkedHashMap<Long,String>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long,String>)=size>capacity
    }
    private var world: UUID?=null
    /** Blocks dug since the last event that reached the queue, including the current one. */
    var digs=0
        private set

    fun reported() { digs=0 }

    /** Records a dig and returns the faces of [openFaces] (bits in [FACES] order) that the player did not open. */
    fun dig(world: UUID,x: Int,y: Int,z: Int,openFaces: Int): Int {
        if(this.world!=world) { this.world=world; dug.clear() }
        digs++
        var natural=openFaces
        FACES.forEachIndexed { index,o -> if(dug.containsKey(key(x+o[0],y+o[1],z+o[2]))) natural=natural and (1 shl index).inv() }
        dug[key(x,y,z)]=""
        return natural
    }
    /** Marks the block just dug as ore; true unless it touches the same ore this player already dug, so a vein counts once. */
    fun firstOfVein(ore: String,x: Int,y: Int,z: Int): Boolean {
        val kind=ore.removePrefix("DEEPSLATE_")
        var first=true
        for(a in -1..1) for(b in -1..1) for(c in -1..1) if(dug[key(x+a,y+b,z+c)]==kind) first=false
        dug[key(x,y,z)]=kind
        return first
    }
    private fun key(x: Int,y: Int,z: Int)=((x.toLong() and 0x3FFFFFF) shl 38) or ((z.toLong() and 0x3FFFFFF) shl 12) or (y.toLong() and 0xFFF)

    companion object {
        val FACES=arrayOf(intArrayOf(1,0,0),intArrayOf(-1,0,0),intArrayOf(0,1,0),intArrayOf(0,-1,0),intArrayOf(0,0,1),intArrayOf(0,0,-1))
    }
}
