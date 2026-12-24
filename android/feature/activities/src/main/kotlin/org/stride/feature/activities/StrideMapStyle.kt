package org.stride.feature.activities

/**
 * The colours of one [StrideMapStyle], as CSS hex. Land stays close to the page so the route is the brightest thing on
 * the map; water leans to the brand's teal; roads are only a step above land.
 */
internal class MapPalette(
    val land: String,
    val built: String,
    val green: String,
    val water: String,
    val building: String,
    val path: String,
    val road: String,
    val roadEdge: String,
    val rail: String,
    val border: String,
    val label: String,
    val quietLabel: String,
    val waterLabel: String,
    val halo: String
) {
    companion object {
        val Dark = MapPalette(
            land = "#0a1120",
            built = "#0d1628",
            green = "#0d2729",
            water = "#0a3040",
            building = "#121d33",
            path = "#2c3d5e",
            road = "#22304d",
            roadEdge = "#0a1120",
            rail = "#1c2740",
            border = "#33456b",
            label = "#b4c2d8",
            quietLabel = "#8093b3",
            waterLabel = "#5fa3b5",
            halo = "#0a1120"
        )
        val Light = MapPalette(
            land = "#eef1f6",
            built = "#e7ebf2",
            green = "#dcebdf",
            water = "#b9dfe9",
            building = "#dfe4ed",
            path = "#c3ccda",
            road = "#ffffff",
            roadEdge = "#d5dbe6",
            rail = "#ccd3df",
            border = "#a9b4c6",
            label = "#334155",
            quietLabel = "#5b6a80",
            waterLabel = "#1f6f83",
            halo = "#f6f8fb"
        )
    }
}

/**
 * Stride's own look for the route map, dark and light (RVP-040): OpenFreeMap's public, keyless vector tiles, with the
 * layers of its `dark` and `positron` styles cut to what a runner reads (land, water, parks, paths, roads, names; no
 * points of interest, shields or icons) and coloured from the brand. The tiles, fonts and terms are OpenFreeMap's: only
 * the tiles on screen are fetched, and a shown map always carries the credit in `run_route_attribution`.
 */
internal object StrideMapStyle {
    fun json(dark: Boolean): String = json(if (dark) MapPalette.Dark else MapPalette.Light)

    fun json(palette: MapPalette): String = with(palette) {
        listOf(
            "@land" to land,
            "@built" to built,
            "@green" to green,
            "@waterLabel" to waterLabel,
            "@water" to water,
            "@building" to building,
            "@path" to path,
            "@roadEdge" to roadEdge,
            "@road" to road,
            "@rail" to rail,
            "@border" to border,
            "@label" to label,
            "@quietLabel" to quietLabel,
            "@halo" to halo
        ).fold(TEMPLATE) { json, (key, colour) -> json.replace("\"$key\"", "\"$colour\"") }.replace("\"@name\"", NAME)
    }

    /** The name to print: Latin script first with the local one after it, as OpenFreeMap's styles do. */
    private const val NAME =
        """["case",["has","name:nonlatin"],["concat",["get","name:latin"]," ",["get","name:nonlatin"]],["coalesce",["get","name_en"],["get","name"]]]"""

    private const val TEMPLATE = """{
"version": 8,
"name": "Stride",
"sources": {"openmaptiles": {"type": "vector", "url": "https://tiles.openfreemap.org/planet"}},
"glyphs": "https://tiles.openfreemap.org/fonts/{fontstack}/{range}.pbf",
"layers": [
{"id": "land", "type": "background", "paint": {"background-color": "@land"}},
{"id": "built", "type": "fill", "source": "openmaptiles", "source-layer": "landuse",
 "filter": ["match", ["get", "class"], ["residential", "commercial", "industrial", "retail"], true, false],
 "paint": {"fill-color": "@built"}},
{"id": "green-cover", "type": "fill", "source": "openmaptiles", "source-layer": "landcover",
 "filter": ["match", ["get", "class"], ["wood", "grass", "wetland"], true, false],
 "paint": {"fill-color": "@green", "fill-opacity": 0.7}},
{"id": "green-park", "type": "fill", "source": "openmaptiles", "source-layer": "park",
 "filter": ["match", ["geometry-type"], ["MultiPolygon", "Polygon"], true, false],
 "paint": {"fill-color": "@green"}},
{"id": "green-track", "type": "fill", "source": "openmaptiles", "source-layer": "landuse",
 "filter": ["match", ["get", "class"], ["pitch", "track", "stadium", "cemetery"], true, false],
 "paint": {"fill-color": "@green"}},
{"id": "water", "type": "fill", "source": "openmaptiles", "source-layer": "water",
 "filter": ["!=", ["get", "brunnel"], "tunnel"],
 "paint": {"fill-color": "@water"}},
{"id": "waterway", "type": "line", "source": "openmaptiles", "source-layer": "waterway",
 "filter": ["!=", ["get", "brunnel"], "tunnel"],
 "layout": {"line-cap": "round", "line-join": "round"},
 "paint": {"line-color": "@water", "line-width": ["interpolate", ["exponential", 1.3], ["zoom"], 10, 0.8, 14, 2, 20, 10]}},
{"id": "building", "type": "fill", "source": "openmaptiles", "source-layer": "building", "minzoom": 14,
 "paint": {"fill-color": "@building", "fill-opacity": ["interpolate", ["linear"], ["zoom"], 14, 0, 15, 1]}},
{"id": "rail", "type": "line", "source": "openmaptiles", "source-layer": "transportation", "minzoom": 12,
 "filter": ["match", ["get", "class"], ["rail", "transit"], true, false],
 "paint": {"line-color": "@rail", "line-width": ["interpolate", ["linear"], ["zoom"], 12, 0.8, 18, 3]}},
{"id": "path", "type": "line", "source": "openmaptiles", "source-layer": "transportation", "minzoom": 12.5,
 "filter": ["match", ["get", "class"], ["path", "track"], true, false],
 "layout": {"line-cap": "butt", "line-join": "round"},
 "paint": {"line-color": "@path", "line-dasharray": [2, 1.2],
  "line-width": ["interpolate", ["exponential", 1.2], ["zoom"], 13, 1, 16, 2, 20, 6]}},
{"id": "road-minor-edge", "type": "line", "source": "openmaptiles", "source-layer": "transportation", "minzoom": 13,
 "filter": ["match", ["get", "class"], ["minor", "service"], true, false],
 "layout": {"line-cap": "round", "line-join": "round"},
 "paint": {"line-color": "@roadEdge", "line-width": ["interpolate", ["exponential", 1.5], ["zoom"], 13, 2, 20, 20]}},
{"id": "road-minor", "type": "line", "source": "openmaptiles", "source-layer": "transportation", "minzoom": 11,
 "filter": ["match", ["get", "class"], ["minor", "service"], true, false],
 "layout": {"line-cap": "round", "line-join": "round"},
 "paint": {"line-color": "@road", "line-opacity": 0.8,
  "line-width": ["interpolate", ["exponential", 1.5], ["zoom"], 11, 0.4, 13, 1.2, 20, 17]}},
{"id": "road-major-edge", "type": "line", "source": "openmaptiles", "source-layer": "transportation", "minzoom": 10,
 "filter": ["match", ["get", "class"], ["motorway", "trunk", "primary", "secondary", "tertiary"], true, false],
 "layout": {"line-cap": "round", "line-join": "round"},
 "paint": {"line-color": "@roadEdge", "line-width": ["interpolate", ["exponential", 1.4], ["zoom"], 10, 1.8, 13, 4.4, 20, 30]}},
{"id": "road-major", "type": "line", "source": "openmaptiles", "source-layer": "transportation", "minzoom": 6,
 "filter": ["match", ["get", "class"], ["motorway", "trunk", "primary", "secondary", "tertiary"], true, false],
 "layout": {"line-cap": "round", "line-join": "round"},
 "paint": {"line-color": "@road", "line-width": ["interpolate", ["exponential", 1.4], ["zoom"], 6, 0.5, 10, 1.1, 13, 3, 20, 26]}},
{"id": "border", "type": "line", "source": "openmaptiles", "source-layer": "boundary",
 "filter": ["all", ["<=", ["get", "admin_level"], 4], ["!=", ["get", "maritime"], 1]],
 "paint": {"line-color": "@border", "line-dasharray": [3, 2], "line-width": 1}},
{"id": "name-water-line", "type": "symbol", "source": "openmaptiles", "source-layer": "waterway", "minzoom": 13,
 "layout": {"symbol-placement": "line", "symbol-spacing": 400, "text-field": "@name", "text-font": ["Noto Sans Italic"],
  "text-size": 12, "text-letter-spacing": 0.08},
 "paint": {"text-color": "@waterLabel", "text-halo-color": "@halo", "text-halo-width": 1.2}},
{"id": "name-water", "type": "symbol", "source": "openmaptiles", "source-layer": "water_name",
 "layout": {"text-field": "@name", "text-font": ["Noto Sans Italic"], "text-size": 13, "text-max-width": 6,
  "text-letter-spacing": 0.08},
 "paint": {"text-color": "@waterLabel", "text-halo-color": "@halo", "text-halo-width": 1.2}},
{"id": "name-road", "type": "symbol", "source": "openmaptiles", "source-layer": "transportation_name", "minzoom": 13.5,
 "filter": ["match", ["get", "class"], ["trunk", "primary", "secondary", "tertiary", "minor", "path"], true, false],
 "layout": {"symbol-placement": "line", "symbol-spacing": 420, "text-field": "@name", "text-font": ["Noto Sans Regular"],
  "text-size": ["interpolate", ["linear"], ["zoom"], 13, 10.5, 17, 13], "text-rotation-alignment": "map"},
 "paint": {"text-color": "@quietLabel", "text-halo-color": "@halo", "text-halo-width": 1.4}},
{"id": "name-suburb", "type": "symbol", "source": "openmaptiles", "source-layer": "place", "minzoom": 10.5, "maxzoom": 15.5,
 "filter": ["match", ["get", "class"], ["suburb", "neighbourhood", "quarter", "hamlet", "island"], true, false],
 "layout": {"text-field": "@name", "text-font": ["Noto Sans Regular"], "text-size": 11.5, "text-letter-spacing": 0.06,
  "text-max-width": 8, "text-padding": 14},
 "paint": {"text-color": "@quietLabel", "text-halo-color": "@halo", "text-halo-width": 1.4}},
{"id": "name-place", "type": "symbol", "source": "openmaptiles", "source-layer": "place", "minzoom": 3, "maxzoom": 15,
 "filter": ["match", ["get", "class"], ["city", "town", "village"], true, false],
 "layout": {"text-field": "@name", "text-font": ["Noto Sans Bold"], "text-max-width": 8,
  "text-size": ["interpolate", ["linear"], ["zoom"], 6, 11, 14, ["match", ["get", "class"], "city", 18, "town", 15, 13]]},
 "paint": {"text-color": "@label", "text-halo-color": "@halo", "text-halo-width": 1.6}}
]}"""
}
