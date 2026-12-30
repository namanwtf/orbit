package org.orbitmaps.app.map

/**
 * The raised 3D car (the sprite at the follow camera's focal point and the standing
 * car puck while looking around): the user's "3D car" setting, turned off while
 * battery saver is on (Orbit's switch or the system's power-save mode), exactly as
 * 3D buildings are ([Buildings.shown]) and the 3D map is ([Map3d.shown]).
 *
 * Off, the car is drawn flat (the top-down arrow, [org.orbitmaps.app.ui.CarArrow]),
 * which costs no per-frame sprite raster and no contact shadow — the drive stays
 * fully guided, only the vehicle's look changes. Pure and JVM-tested; the view model
 * exposes the result ([org.orbitmaps.app.AppViewModel.car3dEffective]).
 */
object Car3d {
    /** The 3D car is drawn: the user's setting, unless battery saver (Orbit's or the system's) is on. */
    fun shown(setting: Boolean, batterySaver: Boolean): Boolean = setting && !batterySaver
}
