"""Small geodesy helpers (WGS84 sphere approximations, plenty for 300 m)."""

from __future__ import annotations

import math
from collections import defaultdict
from typing import Iterator, Sequence

EARTH_RADIUS_M = 6_371_008.8


def haversine_m(lat1: float, lon1: float, lat2: float, lon2: float) -> float:
    p1 = math.radians(lat1)
    p2 = math.radians(lat2)
    dp = p2 - p1
    dl = math.radians(lon2 - lon1)
    a = math.sin(dp / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl / 2) ** 2
    return 2 * EARTH_RADIUS_M * math.asin(min(1.0, math.sqrt(a)))


class PointGrid:
    """Uniform grid over (lat, lon) for radius queries.

    Cells are `cell_m` tall; their width in degrees shrinks with the cosine of
    each row's latitude, so the grid works at any latitude short of the poles.
    """

    def __init__(self, points: Sequence[tuple[float, float]], cell_m: float) -> None:
        self.points = points
        self.cell_lat = cell_m / 111_320.0
        self.cells: dict[tuple[int, int], list[int]] = defaultdict(list)
        for i, (lat, lon) in enumerate(points):
            self.cells[self._key(lat, lon)].append(i)

    def _row(self, lat: float) -> int:
        return math.floor(lat / self.cell_lat)

    def _cell_lon(self, row: int) -> float:
        # Any width is correct (inserts and queries use the same one per row);
        # this one keeps cells roughly square.
        centre = abs(row + 0.5) * self.cell_lat
        c = math.cos(math.radians(min(centre, 89.0)))
        return self.cell_lat / max(c, 1e-6)

    def _key(self, lat: float, lon: float) -> tuple[int, int]:
        row = self._row(lat)
        return row, math.floor(lon / self._cell_lon(row))

    def within(self, lat: float, lon: float, radius_m: float) -> Iterator[tuple[int, float]]:
        dlat = radius_m / 111_320.0
        r0 = self._row(lat - dlat)
        r1 = self._row(lat + dlat)
        for row in range(r0, r1 + 1):
            w = self._cell_lon(row)
            c = math.cos(math.radians(min(abs(lat) + dlat, 89.0)))
            dlon = dlat / max(c, 1e-6)
            for col in range(math.floor((lon - dlon) / w), math.floor((lon + dlon) / w) + 1):
                for i in self.cells.get((row, col), ()):
                    plat, plon = self.points[i]
                    d = haversine_m(lat, lon, plat, plon)
                    if d <= radius_m:
                        yield i, d
