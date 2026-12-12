#!/usr/bin/env python3
"""Tests for hang_threads.py on a synthetic ART stack dump (no emulator needed).

    python3 -I apps/android/tools/e2e/test_hang_threads.py
"""
import contextlib
import io
import os
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import hang_threads  # noqa: E402

DUMP = """
----- pid 2656 at 2026-12-12 00:58:00.123456789+0000 -----
Cmd line: org.orbitmaps.app.debug

DALVIK THREADS (4):
"main" prio=5 tid=1 Waiting
  | group="main" sCount=1 ucsCount=0 flags=1 obj=0x72a5e0b8 self=0x7b8c4a0c00
  | sysTid=2656 nice=-10 cgrp=top-app sched=0/0 handle=0x7b8d9e4500
  at jdk.internal.misc.Unsafe.park(Native method)
  - parking to wait for <0x0c7b2e1f> (a java.util.concurrent.locks.ReentrantLock$NonfairSync)
  at java.util.concurrent.locks.LockSupport.park(LockSupport.java:211)
  at java.util.concurrent.locks.ReentrantLock.lock(ReentrantLock.java:322)
  at org.orbitmaps.app.nav.SessionGate.close(SessionGate.kt:79)
  at org.orbitmaps.app.nav.NavigationEngine.end(NavigationEngine.kt:493)
  at android.os.Looper.loop(Looper.java:317)

"DefaultDispatcher-worker-2" daemon prio=5 tid=23 Runnable
  | group="main" sCount=0 ucsCount=0 flags=0 obj=0x13a40000 self=0x7b8c4b0000
  at uniffi.ferrostar.NavigationSession.updateUserLocation(ferrostar.kt:9000)
  at com.stadiamaps.ferrostar.core.FerrostarCore.onLocationUpdated(FerrostarCore.kt:500)
  at org.orbitmaps.app.nav.SessionGate.ifOpenSuspending(SessionGate.kt:64)

"DefaultDispatcher-worker-3" daemon prio=5 tid=24 TimedWaiting
  | group="main" sCount=1 ucsCount=0 flags=1 obj=0x13a80000 self=0x7b8c4b4000
  at jdk.internal.misc.Unsafe.park(Native method)
  at java.util.concurrent.locks.LockSupport.parkNanos(LockSupport.java:252)
  at kotlinx.coroutines.scheduling.CoroutineScheduler$Worker.park(CoroutineScheduler.kt:838)

"voice" prio=5 tid=30 Blocked
  | group="main" sCount=1 ucsCount=0 flags=1 obj=0x13ac0000 self=0x7b8c4b8000
  at org.example.Speech.say(Speech.kt:10)
  - waiting to lock <0x0a1b2c3d> (a java.lang.Object) held by thread 31

"engine" prio=5 tid=31 Native
  | group="main" sCount=1 ucsCount=0 flags=1 obj=0x13ac8000 self=0x7b8c4bc000
  at android.speech.tts.TextToSpeech.speak(Native method)
  - locked <0x0a1b2c3d> (a java.lang.Object)

----- end 2656 -----
"""


class HangThreadsTest(unittest.TestCase):
    def test_threads_are_read_with_their_stacks(self):
        ts = hang_threads.threads(DUMP)
        self.assertEqual([t["name"] for t in ts], ["main", "DefaultDispatcher-worker-2", "DefaultDispatcher-worker-3", "voice", "engine"])
        self.assertEqual([t["state"] for t in ts], ["Waiting", "Runnable", "TimedWaiting", "Blocked", "Native"])
        self.assertEqual(ts[0]["tid"], 1)
        self.assertIn("SessionGate.close", "\n".join(ts[0]["lines"]))
        # A thread ends at the blank line after it.
        self.assertNotIn("DALVIK", "\n".join(t["lines"][0] for t in ts))

    def test_the_main_thread_and_the_threads_in_the_apps_code_or_on_a_lock(self):
        out = "\n".join(hang_threads.report(DUMP))
        self.assertTrue(out.startswith("main thread:\n\"main\" prio=5 tid=1 Waiting"))
        self.assertIn("ReentrantLock.lock", out)
        # The fix inside Ferrostar, the blocked thread and the one holding its lock.
        self.assertIn('"DefaultDispatcher-worker-2"', out)
        self.assertIn('"voice"', out)
        self.assertIn('"engine"', out)
        # An idle pool thread is left out.
        self.assertNotIn('"DefaultDispatcher-worker-3"', out)
        self.assertIn("5 threads: ", out)
        self.assertIn("Waiting 1", out)

    def test_main_only(self):
        out = hang_threads.report(DUMP, main_only=True)
        self.assertEqual(out[0], "main thread:")
        self.assertNotIn('"voice"', "\n".join(out))

    def test_long_stacks_are_cut(self):
        frames = "\n".join(f"  at org.orbitmaps.app.F.f{i}(F.kt:{i})" for i in range(200))
        out = hang_threads.report(f'"main" prio=5 tid=1 Runnable\n{frames}\n')
        self.assertEqual(len(out), 1 + hang_threads.MAIN_LINES + 1 + 1 + 1 + 1)
        self.assertIn("more lines", out[hang_threads.MAIN_LINES + 1])

    def test_nothing_for_a_file_without_threads(self):
        self.assertEqual(hang_threads.report("debuggerd: failed to send signal to pid 2656: Operation not permitted\n"), [])
        with tempfile.NamedTemporaryFile("w", suffix=".txt", delete=False) as f:
            f.write("no threads here\n")
        try:
            buf = io.StringIO()
            with contextlib.redirect_stdout(buf):
                self.assertEqual(hang_threads.main([f.name]), 0)
            self.assertEqual(buf.getvalue(), "")
        finally:
            os.unlink(f.name)

    def test_the_command_line(self):
        with tempfile.NamedTemporaryFile("w", suffix=".txt", delete=False) as f:
            f.write(DUMP)
        try:
            buf = io.StringIO()
            with contextlib.redirect_stdout(buf):
                self.assertEqual(hang_threads.main([f.name, "--main-only"]), 0)
            self.assertTrue(buf.getvalue().startswith("main thread:"))
            with contextlib.redirect_stderr(io.StringIO()):
                self.assertEqual(hang_threads.main([]), 2)
        finally:
            os.unlink(f.name)


if __name__ == "__main__":
    unittest.main()
