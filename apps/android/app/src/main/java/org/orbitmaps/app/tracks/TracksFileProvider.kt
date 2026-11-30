package org.orbitmaps.app.tracks

import androidx.core.content.FileProvider

/**
 * A [FileProvider] of its own (authority `<applicationId>.tracks`, paths in
 * `res/xml/tracks_paths.xml`) so that a shared GPX file in the cache can be
 * read by the app the user shares with, through a granted content URI and
 * never a world-readable path. A distinct subclass (not the bare
 * `androidx.core.content.FileProvider`) so it never clashes with the test
 * channel's updater provider when both manifests merge.
 */
class TracksFileProvider : FileProvider()
