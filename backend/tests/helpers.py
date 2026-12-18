"""Shared fixtures: a straight north-south expressway with two carriageways."""
from kohra.geo import Polyline
from kohra.roads import Carriageway, RoadNetwork

# Northbound carriageway on lon 77.000, southbound 40 m east of it on lon 77.00037.
NB_LON = 77.0
SB_LON = 77.00037
NORTH = [(28.0 + i * 0.01, NB_LON) for i in range(0, 21)]          # ~22 km long
SOUTH = [(28.2 - i * 0.01, SB_LON) for i in range(0, 21)]


def network(**kw):
    return RoadNetwork([
        Carriageway("nb", "Test Expressway northbound", Polyline(NORTH)),
        Carriageway("sb", "Test Expressway southbound", Polyline(SOUTH)),
    ], **kw)


def nb_lat(chainage_m: float) -> float:
    """Latitude on the northbound carriageway at a chainage (1 deg lat ~ 111_195 m)."""
    return 28.0 + chainage_m / 111_195.0
