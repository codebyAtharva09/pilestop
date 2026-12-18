# Data notice

`corridors/*.geojson` and `corridors/*.exclusions.geojson` contain road geometry derived from **OpenStreetMap**
(© OpenStreetMap contributors). That part is made available under the **Open Database Licence (ODbL) 1.0**:
https://opendatacommons.org/licenses/odbl/1-0/ and https://www.openstreetmap.org/copyright. If you reuse or redistribute these
files, keep this credit and keep the data under the same licence.

What is derived from OpenStreetMap: the two one-way carriageways of each stretch (the Delhi-Mumbai Expressway, which
OpenStreetMap calls "Delhi - Vadodara Expressway" ref NE-4, and the Yamuna Expressway), cut to about 10.7 and 11.0 km and resampled
every 10 m by `replay/build_corridors_osm.py`.

What is NOT from OpenStreetMap and is synthetic: the service-road line, and the toll, fuel and rest-area points (placeholders).
`traces/*.csv` are synthetic drives along these roads, not recordings.

The rest of this repository is under the MIT licence (see the LICENSE file in the repository root).
