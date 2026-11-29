package org.orbitmaps.app.e2e

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SmallTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetAddress

/** The /proc/net and dumpsys parsing the end-to-end checks rely on, on recorded samples. */
@RunWith(AndroidJUnit4::class)
@SmallTest
class ParsersTest {
    /** The inverse of ProcNet.decodeAddress: kernel order, 32-bit little-endian words. */
    private fun enc(ip: String): String {
        val b = InetAddress.getByName(ip).address
        val sb = StringBuilder()
        for (w in 0 until b.size / 4) for (i in 3 downTo 0) sb.append("%02X".format(b[w * 4 + i]))
        return sb.toString()
    }

    @Test
    fun decodesKernelAddresses() {
        assertEquals("10.0.2.2", ProcNet.decodeAddress("0202000A")!!.hostAddress)
        assertEquals("127.0.0.1", ProcNet.decodeAddress("0100007F")!!.hostAddress)
        assertEquals("10.0.2.2", ProcNet.decodeAddress("0000000000000000FFFF00000202000A")!!.hostAddress)
        assertTrue(ProcNet.decodeAddress("00000000000000000000000001000000")!!.isLoopbackAddress)
        assertEquals(InetAddress.getByName("2a00:1450:4001:82a::200e"), ProcNet.decodeAddress(enc("2a00:1450:4001:82a::200e")))
        assertNull(ProcNet.decodeAddress("123"))
    }

    @Test
    fun parsesSocketTablesAndFlagsForeignPeers() {
        val text = """
  sl  local_address rem_address   st tx_queue rx_queue tr tm->when retrnsmt   uid  timeout inode
   0: 0100007F:1F90 00000000:0000 0A 00000000:00000000 00:00000000 00000000 10123        0 12345 1 0000000000000000 100 0 0 10 0
   1: 0F02000A:A1B2 0202000A:1F40 01 00000000:00000000 00:00000000 00000000 10123        0 12346 1 0000000000000000 20 4 30 10 -1
   2: 0F02000A:A1B3 ${enc("142.250.1.1")}:01BB 01 00000000:00000000 00:00000000 00000000  1000        0 12347 1 0000000000000000 20 4 30 10 -1
  sl  local_address                         remote_address                        st tx_queue rx_queue tr tm->when retrnsmt   uid  timeout inode
   0: 0000000000000000FFFF00000F02000A:C350 0000000000000000FFFF00000202000A:1F40 01 00000000:00000000 00:00000000 00000000 10123        0 1 1 0000000000000000 20 4 30 10 -1
   1: 00000000000000000000000001000000:C351 00000000000000000000000001000000:1F41 01 00000000:00000000 00:00000000 00000000 10123        0 2 1 0000000000000000 20 4 30 10 -1
   2: 00000000000000000000000000000000:C352 ${enc("2a00:1450:4001:82a::200e")}:01BB 01 00000000:00000000 00:00000000 00000000 10123        0 3 1 0000000000000000 20 4 30 10 -1
  sl  local_address rem_address   st tx_queue rx_queue tr tm->when retrnsmt   uid  timeout inode ref pointer drops
 1234: 00000000:0044 00000000:0000 07 00000000:00000000 00:00000000 00000000 10123        0 4 2 0000000000000000 0
        """.trimIndent()
        val sockets = ProcNet.parse(text)!!
        assertEquals(7, sockets.size)
        val app = sockets.filter { it.uid == 10123 && it.connected }
        // IPv6 text differs between runtimes (Android prints "::1", the desktop JVM
        // "0:0:0:0:0:0:0:1"), so compare addresses, not strings.
        assertEquals(listOf("10.0.2.2:8000", "10.0.2.2:8000"), app.take(2).map { it.endpoint })
        assertEquals(
            listOf(InetAddress.getByName("::1") to 8001, InetAddress.getByName("2a00:1450:4001:82a::200e") to 443),
            app.drop(2).map { it.remote to it.remotePort },
        )
        assertEquals("41394>10.0.2.2:8000", app[0].key)
        assertEquals("50000>10.0.2.2:8000", app[1].key)
        val allowed = setOf("10.0.2.2", "127.0.0.1")
        assertEquals(listOf(true, true, true, false), app.map { ProcNet.allowed(it.remote, allowed) })
        assertNull(ProcNet.parse("cat: /proc/net/tcp: Permission denied"))
    }

    @Test
    fun readsWakeLocksAlarmsAndServices() {
        val power = """
POWER MANAGER (dumpsys power)
Wake Locks: size=2
  PARTIAL_WAKE_LOCK              'AudioMix' ACQ=-6s123ms (uid=1041 ws=WorkSource{10123})
  PARTIAL_WAKE_LOCK              '*alarm*' ACQ=-1s (uid=1000 ws=WorkSource{10050 com.foo})

Suspend Blockers: size=4
  PowerManagerService.Display: ref count=1 10123
        """.trimIndent()
        assertTrue(SystemState.hasWakeLockSection(power))
        assertEquals(1, SystemState.wakeLocks(power, 10123).size)
        assertEquals(0, SystemState.wakeLocks(power, 10124).size)
        val alarm = """
  Pending alarms: 3
    RTC_WAKEUP #2: Alarm{1a2b3c type 0 origWhen 1700000000000 whenElapsed 12345 org.orbitmaps.app.debug}
    ELAPSED #1: Alarm{4d5e6f type 3 origWhen 123 whenElapsed 123 android}
  u0a123:org.orbitmaps.app.debug +12ms running, 0 wakeups
        """.trimIndent()
        assertEquals(1, SystemState.pendingAlarms(alarm, "org.orbitmaps.app.debug").size)
        assertEquals(0, SystemState.pendingAlarms(alarm, "org.orbitmaps.app").size)
        assertFalse(SystemState.serviceRunning("ACTIVITY MANAGER SERVICES (dumpsys activity services)\n  (nothing)"))
        assertTrue(SystemState.serviceRunning("  * ServiceRecord{abc u0 org.orbitmaps.app.debug/org.orbitmaps.app.service.NavigationService}"))
    }
}
