package org.orbitmaps.app.places

import androidx.core.content.FileProvider

/**
 * A [FileProvider] of its own (authority `<applicationId>.quests`, paths in `res/xml/quests_paths.xml`)
 * so that an exported osmChange file in the cache (places/OsmChangeExport) can be read by the app the user
 * shares with, through a granted content URI and never a world-readable path. A distinct subclass (not the
 * bare `androidx.core.content.FileProvider`, and separate from tracks/TracksFileProvider) so it never
 * clashes with another provider when manifests merge.
 */
class QuestsFileProvider : FileProvider()
