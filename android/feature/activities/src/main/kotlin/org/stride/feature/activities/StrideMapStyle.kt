package org.stride.feature.activities

/*
 * The colours of the map, as CSS hex, by their name in the template (never shown, so nothing to translate). Land stays
 * close to the page so the route is the brightest thing on the map; water leans to the brand's teal; roads are only a
 * step above land.
 */
private val Dark = mapOf(
    "land" to "#0a1120", // i18n-ignore
    "built" to "#0d1628", // i18n-ignore
    "green" to "#0d2729", // i18n-ignore
    "water" to "#0a3040", // i18n-ignore
    "building" to "#121d33", // i18n-ignore
    "path" to "#2c3d5e", // i18n-ignore
    "road" to "#22304d", // i18n-ignore
    "roadEdge" to "#0a1120", // i18n-ignore
    "rail" to "#1c2740", // i18n-ignore
    "border" to "#33456b", // i18n-ignore
    "label" to "#b4c2d8", // i18n-ignore
    "quietLabel" to "#8093b3", // i18n-ignore
    "waterLabel" to "#5fa3b5", // i18n-ignore
    "halo" to "#0a1120" // i18n-ignore
)

private val Light = mapOf(
    "land" to "#eef1f6", // i18n-ignore
    "built" to "#e7ebf2", // i18n-ignore
    "green" to "#dcebdf", // i18n-ignore
    "water" to "#b9dfe9", // i18n-ignore
    "building" to "#dfe4ed", // i18n-ignore
    "path" to "#c3ccda", // i18n-ignore
    "road" to "#ffffff", // i18n-ignore
    "roadEdge" to "#d5dbe6", // i18n-ignore
    "rail" to "#ccd3df", // i18n-ignore
    "border" to "#a9b4c6", // i18n-ignore
    "label" to "#334155", // i18n-ignore
    "quietLabel" to "#5b6a80", // i18n-ignore
    "waterLabel" to "#1f6f83", // i18n-ignore
    "halo" to "#f6f8fb" // i18n-ignore
)

/**
 * Stride's own look for the route map, dark and light (RVP-040): OpenFreeMap's public, keyless vector tiles, with the
 * layers of its `dark` and `positron` styles cut to what a runner reads (land, water, parks, paths, roads, names; no
 * points of interest, shields or icons) and coloured from the brand. The tiles, fonts and terms are OpenFreeMap's: only
 * the tiles on screen are fetched, and a shown map always carries the credit in `run_route_attribution`.
 */
internal object StrideMapStyle {
    fun json(dark: Boolean): String = (if (dark) Dark else Light).entries
        .fold(TEMPLATE) { json, (name, colour) -> json.replace("\"@$name\"", "\"$colour\"") }
        .replace("\"@name\"", NAME)
        .replace(TEXT_COLOUR) { """"text-color": ["match", ["get", "class"], "", ${it.groupValues[1]}, ${it.groupValues[1]}]""" }

    /**
     * MapLibre's OpenGL text drops the green of a colour that is the same for the whole layer (#5b6a80 came out as
     * #5b0080), but not of one read per feature. So every name asks its feature, and gets the same colour either way.
     */
    private val TEXT_COLOUR = Regex(""""text-color": ("#\w+")""")

    /** The name to print: Latin script first with the local one after it, as OpenFreeMap's styles do. */
    private const val NAME =
        """["case",["has","name:nonlatin"],["concat",["get","name:latin"]," ",["get","name:nonlatin"]],
        ["coalesce",["get","name_en"],["get","name"]]]"""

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
