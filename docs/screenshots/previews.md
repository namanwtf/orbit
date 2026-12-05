# Design previews

These pictures were made on a computer, not on a phone or the emulator. They
show parts of Orbit's look that are built and unit-tested but not yet captured
in an emulator screenshot. Map data from OpenStreetMap contributors.

## 3D buildings

Orbit's own map style with buildings standing up, rendered by a desktop map
viewer.

<table>
  <tr>
    <td align="center" valign="top" width="33%"><img src="preview/buildings-day.jpg" width="220" alt="Tilted day map of Amsterdam with pale 3D buildings and many point-of-interest icons"><br><sub><b>Day</b><br>Amsterdam, tilted</sub></td>
    <td align="center" valign="top" width="33%"><img src="preview/buildings-night.jpg" width="220" alt="Tilted night map of Amsterdam with dark 3D buildings and glowing icons"><br><sub><b>Night</b><br>the same view after dark</sub></td>
    <td align="center" valign="top" width="33%"><img src="preview/buildings-nav-night.jpg" width="220" alt="Navigation camera at 60 degrees tilt over dark 3D buildings with the route line"><br><sub><b>Navigation camera</b><br>60 degrees, route on top</sub></td>
  </tr>
</table>

## Lane view

The lane view's geometry drawn by a small test renderer. The second one is a
made-up expressway exit, not a real road.

<table>
  <tr>
    <td align="center" valign="top" width="50%"><img src="preview/lane-view-fork.jpg" width="300" alt="Lane view at a motorway fork: five lanes, the route lanes in blue, road arrows and a blue direction sign"><br><sub><b>Motorway fork</b><br>route lanes in blue, blue sign</sub></td>
    <td align="center" valign="top" width="50%"><img src="preview/lane-view-expressway-exit.jpg" width="300" alt="Lane view at an expressway exit with a green direction sign showing Chinese place names"><br><sub><b>Expressway exit</b><br>green sign, Chinese names (made up)</sub></td>
  </tr>
</table>

## The navigation car

Orbit draws its own white car with a red tail-light bar. A flat picture of a
car looks wrong when the map tilts, so the car is drawn 13 times, once for
each camera tilt from 0 (straight down) to 60 degrees, and the app shows the
one that matches the camera. This sheet shows all 13 on a light and a dark
road; on the map you only ever see one of them.

<p align="center"><img src="car-sprites.jpg" width="520" alt="The 13 drawings of Orbit's white car seen from above at camera tilts from 0 to 60 degrees, on a light and on a dark mock road"></p>
