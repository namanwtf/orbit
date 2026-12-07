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

    private fun auto(s: OrbitSettings, now: Long = t0 + day, last: Long = t0, built: Boolean = true, navigating: Boolean = false, firstRunDone: Boolean = true) =
        UpdatePolicy.autoCheckUrl(s, OnlineAccess.of(s, updater = built), built, navigating, now, last, firstRunDone)

    @Test
    fun noAutomaticCheckWhileTheFirstRunScreenIsOpen() {
        // Private mode can still be turned on there: nothing goes online before it is closed.
        assertNull(auto(OrbitSettings(), last = 0, firstRunDone = false))
        assertTrue(auto(OrbitSettings(), last = 0, firstRunDone = true) != null)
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
            auto(OrbitSettings()),
        )
        // On by default, so a user gets updates without opening Settings.
        assertTrue(OrbitSettings().checkUpdates)
        assertNull(auto(OrbitSettings(), now = t0 + day - 1))
        assertEquals(OrbitSettings.DEFAULT_UPDATES_URL, auto(OrbitSettings(), last = 0))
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
        assertNull(auto(OrbitSettings(privateMode = true)))
        assertNull(OnlineAccess.of(OrbitSettings(privateMode = true), updater = true).updates)
        // A blank server address closes just the updater.
        assertNull(auto(OrbitSettings(updatesUrl = "  ")))
        assertEquals("https://tiles.openfreemap.org/planet", OnlineAccess.of(OrbitSettings(updatesUrl = ""), updater = true).tiles)
        // "Check for updates" off.
        assertNull(auto(OrbitSettings(checkUpdates = false)))
        // Not during a trip.
        assertNull(auto(OrbitSettings(), navigating = true))
        // A build without the updater (debug, a real release, a store build) never checks.
        assertNull(auto(OrbitSettings(), built = false))
        assertNull(OnlineAccess.of(OrbitSettings(), updater = false).updates)
        // A self-hosted address is used as it is, trimmed.
        assertEquals("https://mirror.example/update.json", auto(OrbitSettings(updatesUrl = " https://mirror.example/update.json ")))
    }

    @Test
    fun checkNowWorksWithTheDailyCheckOffButNotInPrivateMode() {
        fun manual(s: OrbitSettings, built: Boolean = true) = UpdatePolicy.manualCheck(s, OnlineAccess.of(s, updater = built), built)
        assertEquals(ManualCheck.Go(OrbitSettings.DEFAULT_UPDATES_URL), manual(OrbitSettings(checkUpdates = false)))
        assertEquals(ManualCheck.Go(OrbitSettings.DEFAULT_UPDATES_URL), manual(OrbitSettings()))
        assertEquals(ManualCheck.PrivateMode, manual(OrbitSettings(privateMode = true)))
        assertEquals(ManualCheck.PrivateMode, manual(OrbitSettings(privateMode = true, updatesUrl = "")))
        assertEquals(ManualCheck.NoServer, manual(OrbitSettings(updatesUrl = "")))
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
    fun oldDownloadsAreDeletedAtStartExceptThePartOfTheVersionOnOffer() {
        val keep = UpdatePolicy.apkFileName(460, "arm64-v8a") + UpdateClient.PART
        assertEquals("orbit-460-arm64-v8a.apk.part", keep)
        val names = listOf("orbit-459-arm64-v8a.apk", "orbit-460-arm64-v8a.apk", keep, "orbit-458-arm64-v8a.apk.part")
        assertEquals(listOf("orbit-458-arm64-v8a.apk.part", "orbit-459-arm64-v8a.apk", "orbit-460-arm64-v8a.apk"), UpdatePolicy.staleFiles(names, keep))
        assertEquals(names.sorted(), UpdatePolicy.staleFiles(names, null))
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

    private fun manifest(code: Int, pkg: String?) =
        UpdateManifest(code, "v", "beta", "abc1234", "2026-12-01T00:00:00Z", "", emptyMap(), pkg)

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
