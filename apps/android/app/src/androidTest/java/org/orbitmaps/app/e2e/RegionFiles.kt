package org.orbitmaps.app.e2e

import org.orbitmaps.app.packs.InstalledRegion
import org.orbitmaps.app.packs.PackKind
import org.orbitmaps.app.packs.RegionPack

/**
 * The default files a test region must hold to count as installed. Place search is one file: the binary search
 * index ([PackKind.SEARCH_INDEX]) when the region's pack offers one, else the search file ([PackKind.SEARCH]), as
 * [RegionPack.serving] picks it. [offered] is the region as the pack server lists it; without it (not known) the
 * region's own files decide, so a pack built before the binary index still passes.
 */
internal fun requiredKinds(region: InstalledRegion, offered: RegionPack? = null): Set<PackKind> =
    (offered ?: region.pack).serving(PackKind.DEFAULT, region.unreadableIndex)

/** [region] is complete and holds every [requiredKinds] file. */
internal fun hasRequiredFiles(region: InstalledRegion, offered: RegionPack? = null): Boolean =
    region.complete && requiredKinds(region, offered).all { region.file(it) != null }
