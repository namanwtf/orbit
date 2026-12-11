package org.orbitmaps.app.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.settings.OnlineAccess
import org.orbitmaps.app.settings.OrbitSettings

class UpdatePolicyTest {
    private val day = UpdatePolicy.INTERVAL_MS
    private val t0 = 1_800_000_000_000L

    private fun auto(s: OrbitSettings, now: Long = t0 + day, last: Long = t0, built: Boolean = true, navigating: Boolean = false, firstRunDone: Boolean = true, channel: String = "") =
        UpdatePolicy.autoCheckUrl(s, OnlineAccess.of(s, updater = built, channel = channel), built, navigating, now, last, firstRunDone)

    @Test
    fun noAutomaticCheckWhileTheFirstRunScreenIsOpen() {
        // Private mode can still be turned on there: nothing goes online before it is closed.
        assertNull(auto(OrbitSettings(checkUpdates = true), last = 0, firstRunDone = false))
        assertTrue(auto(OrbitSettings(checkUpdates = true), last = 0, firstRunDone = true) != null)
    }

    @Test
    fun onlyAHigherVersionCodeIsNewer() {
        assertTrue(UpdatePolicy.isNewer(458, 457))
        assertFalse(UpdatePolicy.isNewer(457, 457))
        assertFalse(UpdatePolicy.isNewer(400, 457))
    }

    @Test
    fun atMostOneCheckADay() {
        assertTrue(UpdatePolicy.due(t0, 0))
        assertFalse(UpdatePolicy.due(t0 + 1, t0))
        assertFalse(UpdatePolicy.due(t0 + day - 1, t0))
        assertTrue(UpdatePolicy.due(t0 + day, t0))
        assertTrue(UpdatePolicy.due(t0 + 3 * day, t0))
        // The clock was set back: a "future" last check does not block checks for good.
        assertTrue(UpdatePolicy.due(t0 - 60_000, t0))
    }

    @Test
    fun theDailyCheckGoesToTheDefaultChannelFile() {
        // Unit tests build with no channel, so the default feed is the official releases one.
        assertEquals(
            "https://github.com/namanwtf/orbit/releases/latest/download/update.json",
            auto(OrbitSettings(checkUpdates = true)),
        )
        // Off by default (offline first): with no tap and the switch untouched, no check.
        assertFalse(OrbitSettings().checkUpdates)
        assertNull(UpdatePolicy.autoCheckUrl(OrbitSettings(), OnlineAccess.of(OrbitSettings(), updater = true, channel = ""), true, false, t0 + day, t0, true))
        assertNull(auto(OrbitSettings(checkUpdates = true), now = t0 + day - 1))
        assertEquals(OrbitSettings.DEFAULT_UPDATES_URL, auto(OrbitSettings(checkUpdates = true), last = 0))
    }

    @Test
    fun theDefaultFeedFollowsTheBuildChannel() {
        // No channel (the official build): the latest non-prerelease release's update.json.
        assertEquals(
            "https://github.com/namanwtf/orbit/releases/latest/download/update.json",
            OrbitSettings.defaultUpdatesUrl(""),
        )
        // The beta / test-signed channel keeps checking the rolling android-test-latest pre-release.
        assertEquals(
            "https://github.com/namanwtf/orbit/releases/download/android-test-latest/update.json",
            OrbitSettings.defaultUpdatesUrl("beta"),
        )
        assertEquals(OrbitSettings.defaultUpdatesUrl("beta"), OrbitSettings.defaultUpdatesUrl("test-signed"))
    }

    @Test
    fun neverInPrivateModeWithNoServerOffOrWhileNavigating() {
        // Private mode closes it through OnlineAccess, whatever the other settings say.
        assertNull(auto(OrbitSettings(checkUpdates = true, privateMode = true)))
        assertNull(OnlineAccess.of(OrbitSettings(privateMode = true), updater = true).updates)
        // On a test channel build, a blank server address closes just the updater.
        assertNull(auto(OrbitSettings(checkUpdates = true, updatesUrl = "  "), channel = "beta"))
        assertEquals("https://tiles.openfreemap.org/planet", OnlineAccess.of(OrbitSettings(updatesUrl = "", onlineMap = true), updater = true, channel = "beta").tiles)
        // "Check for updates" off.
        assertNull(auto(OrbitSettings(checkUpdates = false)))
        // Not during a trip.
        assertNull(auto(OrbitSettings(checkUpdates = true), navigating = true))
        // A build without the updater (debug, a real release, a store build) never checks.
        assertNull(auto(OrbitSettings(checkUpdates = true), built = false))
        assertNull(OnlineAccess.of(OrbitSettings(), updater = false).updates)
        // On a test channel build, a self-hosted address is used as it is, trimmed.
        assertEquals("https://mirror.example/update.json", auto(OrbitSettings(checkUpdates = true, updatesUrl = " https://mirror.example/update.json "), channel = "beta"))
    }

    @Test
    fun theOfficialBuildOnlyEverChecksTheOfficialFeed() {
        // Whatever is in the settings for the session (a typed feed, blank, the test feed), the
        // official build (no channel) checks the official feed; "Check for updates" off stops it.
        for (saved in listOf("https://mirror.example/update.json", "", "  ", OrbitSettings.BETA_UPDATES_URL)) {
            assertEquals(OrbitSettings.OFFICIAL_UPDATES_URL, auto(OrbitSettings(checkUpdates = true, updatesUrl = saved), channel = ""))
            assertEquals(OrbitSettings.OFFICIAL_UPDATES_URL, OnlineAccess.of(OrbitSettings(updatesUrl = saved), updater = true, channel = "").updates)
            assertNull(auto(OrbitSettings(updatesUrl = saved, checkUpdates = false), channel = ""))
            assertNull(auto(OrbitSettings(checkUpdates = true, updatesUrl = saved, privateMode = true), channel = ""))
        }
    }

    @Test
    fun aSavedNoneOnTheOfficialBuildBecomesCheckForUpdatesOff() {
        // "None" saved a blank feed: once the feed is pinned, checks stay off.
        assertFalse(OrbitSettings.checkUpdatesAfterPin("", checkUpdates = true, channel = ""))
        assertFalse(OrbitSettings.checkUpdatesAfterPin("   ", checkUpdates = true, channel = ""))
        // Nothing saved (a new install), the official feed, or another feed: the user's choice stands.
        assertTrue(OrbitSettings.checkUpdatesAfterPin(null, checkUpdates = true, channel = ""))
        assertTrue(OrbitSettings.checkUpdatesAfterPin(OrbitSettings.OFFICIAL_UPDATES_URL, checkUpdates = true, channel = ""))
        assertTrue(OrbitSettings.checkUpdatesAfterPin("https://mirror.example/update.json", checkUpdates = true, channel = ""))
        assertFalse(OrbitSettings.checkUpdatesAfterPin(OrbitSettings.OFFICIAL_UPDATES_URL, checkUpdates = false, channel = ""))
        // A test channel build keeps a blank feed as its own "no checks" and its switch as it is.
        assertTrue(OrbitSettings.checkUpdatesAfterPin("", checkUpdates = true, channel = "beta"))
        assertEquals("", OrbitSettings.effectiveUpdatesUrl("", "beta"))
    }

    @Test
    fun checkNowWorksWithTheDailyCheckOffButNotInPrivateMode() {
        fun manual(s: OrbitSettings, built: Boolean = true, channel: String = "") = UpdatePolicy.manualCheck(s, OnlineAccess.of(s, updater = built, channel = channel), built)
        assertEquals(ManualCheck.Go(OrbitSettings.DEFAULT_UPDATES_URL), manual(OrbitSettings(checkUpdates = false)))
        assertEquals(ManualCheck.Go(OrbitSettings.DEFAULT_UPDATES_URL), manual(OrbitSettings()))
        assertEquals(ManualCheck.PrivateMode, manual(OrbitSettings(privateMode = true)))
        assertEquals(ManualCheck.PrivateMode, manual(OrbitSettings(privateMode = true, updatesUrl = "")))
        assertEquals(ManualCheck.NoServer, manual(OrbitSettings(updatesUrl = ""), channel = "beta"))
        // The official build has no "no server": it always checks the official feed.
        assertEquals(ManualCheck.Go(OrbitSettings.OFFICIAL_UPDATES_URL), manual(OrbitSettings(updatesUrl = ""), channel = ""))
        assertEquals(ManualCheck.NotThisBuild, manual(OrbitSettings(), built = false))
    }

    @Test
    fun laterHidesTheBannerForThatVersionOnly() {
        val installed = 457
        // Nothing found, or nothing newer.
        assertFalse(UpdatePolicy.showBanner(null, installed, 0))
        assertFalse(UpdatePolicy.showBanner(457, installed, 0))
        // A newer build.
        assertTrue(UpdatePolicy.showBanner(460, installed, 0))
        // Later on 460: hidden for 460.
        assertFalse(UpdatePolicy.showBanner(460, installed, 460))
        // The next newer build shows it again.
        assertTrue(UpdatePolicy.showBanner(461, installed, 460))
        // Later on an older version does not hide a newer one; installing it does.
        assertTrue(UpdatePolicy.showBanner(461, installed, 459))
        assertFalse(UpdatePolicy.showBanner(461, 461, 0))
    }

    @Test
    fun theFinishedAndPartialDownloadOfTheOfferAreKeptAndEverythingElseDeleted() {
        val installed = 457
        val keep = UpdatePolicy.keptFiles(460, "arm64-v8a", installed)
        assertEquals(setOf("orbit-460-arm64-v8a.apk", "orbit-460-arm64-v8a.apk.part"), keep)
        val names = listOf("orbit-459-arm64-v8a.apk", "orbit-460-arm64-v8a.apk", "orbit-460-arm64-v8a.apk.part", "orbit-458-arm64-v8a.apk.part")
        // A finished download of the version on offer survives a restart; older ones go.
        assertEquals(listOf("orbit-458-arm64-v8a.apk.part", "orbit-459-arm64-v8a.apk"), UpdatePolicy.staleFiles(names, keep))
        // The offer changed to 461: the 460 download goes too.
        assertEquals(names.sorted(), UpdatePolicy.staleFiles(names, UpdatePolicy.keptFiles(461, "arm64-v8a", installed)))
        // No offer, no APK for this phone, or the installed build is as new (it was installed): everything goes.
        assertEquals(emptySet<String>(), UpdatePolicy.keptFiles(null, "arm64-v8a", installed))
        assertEquals(emptySet<String>(), UpdatePolicy.keptFiles(460, null, installed))
        assertEquals(emptySet<String>(), UpdatePolicy.keptFiles(460, "arm64-v8a", 460))
        assertEquals(emptySet<String>(), UpdatePolicy.keptFiles(460, "arm64-v8a", 461))
        assertEquals(names.sorted(), UpdatePolicy.staleFiles(names, emptySet()))
    }

    @Test
    fun installingEndsWhenTheFallbackInstallerCannotReportBack() {
        // The fallback installer opened (no session): back to READY, so Install works again.
        assertEquals(UpdatePhase.READY, UpdatePolicy.settleInstalling(UpdatePhase.INSTALLING, sessionLive = false, fileReady = true))
        // The file is gone meanwhile: IDLE (Update downloads it again).
        assertEquals(UpdatePhase.IDLE, UpdatePolicy.settleInstalling(UpdatePhase.INSTALLING, sessionLive = false, fileReady = false))
        // A session still reports its result: it stays INSTALLING until then.
        assertEquals(UpdatePhase.INSTALLING, UpdatePolicy.settleInstalling(UpdatePhase.INSTALLING, sessionLive = true, fileReady = true))
        // Any other phase is left alone.
        for (p in listOf(UpdatePhase.IDLE, UpdatePhase.CHECKING, UpdatePhase.DOWNLOADING, UpdatePhase.READY)) {
            assertEquals(p, UpdatePolicy.settleInstalling(p, sessionLive = false, fileReady = true))
        }
    }

    @Test
    fun bannerText() {
        assertEquals("Orbit update available · 39 MB", UpdatePolicy.bannerText(39_400_000))
        assertEquals("Orbit update available · 40 MB", UpdatePolicy.bannerText(39_600_000))
        assertEquals("Orbit update available · 1 MB", UpdatePolicy.bannerText(10_000))
        assertEquals("Orbit update available", UpdatePolicy.bannerText(null))
    }

    private val official = OrbitSettings.OFFICIAL_UPDATES_URL
    private val beta = OrbitSettings.BETA_UPDATES_URL

    @Test
    fun officialBuildAlwaysUsesTheOfficialFeed() {
        for (saved in listOf(beta, official, "https://mirror.example/update.json", "https://github.com/x/y/update.json", null, "", "   ")) {
            assertEquals(official, OrbitSettings.effectiveUpdatesUrl(saved, ""))
        }
    }

    @Test
    fun betaBuildKeepsItsOverrideAndDefault() {
        for (ch in listOf("beta", "test-signed")) {
            assertEquals(beta, OrbitSettings.effectiveUpdatesUrl(official, ch))
            assertEquals(beta, OrbitSettings.effectiveUpdatesUrl(beta, ch))
            assertEquals(beta, OrbitSettings.effectiveUpdatesUrl(null, ch))
            assertEquals("https://mirror.example/update.json", OrbitSettings.effectiveUpdatesUrl("https://mirror.example/update.json", ch))
            assertEquals("", OrbitSettings.effectiveUpdatesUrl("", ch))
        }
    }

    private fun manifest(code: Int, pkg: String?, signer: String? = null) =
        UpdateManifest(code, "v", "beta", "abc1234", "2026-12-01T00:00:00Z", "", emptyMap(), pkg, signer)

    @Test
    fun anOfferSignedWithAnotherKeyIsDropped() {
        val ours = "a".repeat(64)
        val theirs = "b".repeat(64)
        val app = "org.orbitmaps.app"
        assertTrue(UpdatePolicy.offerable(manifest(458, app, ours), 457, app, setOf(ours)))
        // Upper-case hex is the same key.
        assertTrue(UpdatePolicy.offerable(manifest(458, app, ours.uppercase()), 457, app, setOf(ours)))
        // A copy of Orbit signed with another key: never offered the official APKs.
        assertFalse(UpdatePolicy.offerable(manifest(458, app, ours), 457, app, setOf(theirs)))
        // Key rotation: any of the app's certificates counts.
        assertTrue(UpdatePolicy.offerable(manifest(458, app, ours), 457, app, setOf(theirs, ours)))
        // An older file without a signer, or a phone that did not say: today's behaviour.
        assertTrue(UpdatePolicy.offerable(manifest(458, app, null), 457, app, setOf(theirs)))
        assertTrue(UpdatePolicy.offerable(manifest(458, app, ours), 457, app, emptySet()))
        assertTrue(UpdatePolicy.offerable(manifest(458, app, ours), 457, app))
        // Still never an older build.
        assertFalse(UpdatePolicy.offerable(manifest(457, app, ours), 457, app, setOf(ours)))
    }

    @Test
    fun anOfferForAnotherPackageIsDropped() {
        assertFalse(UpdatePolicy.offerable(manifest(458, "org.orbitmaps.app.beta"), 457, "org.orbitmaps.app"))
        assertFalse(UpdatePolicy.offerable(manifest(458, "org.orbitmaps.app"), 457, "org.orbitmaps.app.beta"))
        assertTrue(UpdatePolicy.offerable(manifest(458, "org.orbitmaps.app"), 457, "org.orbitmaps.app"))
        // An older file with no package: today's behaviour (the install-time check still applies).
        assertTrue(UpdatePolicy.offerable(manifest(458, null), 457, "org.orbitmaps.app"))
        // Not newer: never offered, whatever the package.
        assertFalse(UpdatePolicy.offerable(manifest(457, "org.orbitmaps.app"), 457, "org.orbitmaps.app"))
    }

    @Test
    fun aDownloadIsSaidAtTheStartAndEachQuarterNotEachMegabyte() {
        val total = 40_000_000L
        val said = (0L..total step 1_000_000L).map { UpdatePolicy.progressSaid(it, total) }.distinct()
        assertEquals(
            listOf(
                "Downloading the update",
                "Downloading the update, 25 percent",
                "Downloading the update, 50 percent",
                "Downloading the update, 75 percent",
                "Downloading the update, 100 percent",
            ),
            said,
        )
        assertEquals("Downloading the update", UpdatePolicy.progressSaid(5, 0))
    }
}
