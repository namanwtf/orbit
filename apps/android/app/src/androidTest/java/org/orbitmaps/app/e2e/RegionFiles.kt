package org.orbitmaps.app.e2e

import org.orbitmaps.app.packs.InstalledRegion
import org.orbitmaps.app.packs.PackKind

/**
 * The default files a test region must hold to count as installed. The binary search index
 * ([PackKind.SEARCH_INDEX]) is left out: a region offers it only once it was built with the new
 * pipeline, and without it the app reads the search file instead. Whether the phone holds it is
 * recorded as a metric by the tests, not required.
 */
internal val REQUIRED_KINDS: Set<PackKind> = PackKind.DEFAULT - PackKind.SEARCH_INDEX

/** [region] is complete and holds every [REQUIRED_KINDS] file. */
internal fun hasRequiredFiles(region: InstalledRegion): Boolean =
    region.complete && REQUIRED_KINDS.all { region.file(it) != null }
