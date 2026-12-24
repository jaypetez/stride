package org.stride.core.science.pacing

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * GPX course profiles. The file comes from outside, so this is a single forward scan for the four tags pacing needs,
 * not an XML parser: entities are never defined or expanded, nothing external is ever fetched, and the work is linear
 * in the file size, which is capped. Same results as packages/core/src/science/pacing.ts#parseGpxProfile on ordinary
 * files; a self-closing point (no elevation) still adds its distance.
 */

/** Engineering default: the largest GPX accepted, in characters (a 1 Hz marathon with extensions is about 5 MB). */
const val GPX_MAX_CHARS = 16 * 1024 * 1024

/** Engineering default: most points read from one file. */
const val GPX_MAX_POINTS = 200_000

private const val EARTH_RADIUS_M = 6_371_008.8
private const val MAX_NUMBER_CHARS = 40

/** Great-circle distance between two lat/lon points (degrees), m. Mirrors pacing.ts#haversineM. */
fun haversineM(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val rad = PI / 180
    val sinLat = sin((lat2 - lat1) * rad / 2)
    val sinLon = sin((lon2 - lon1) * rad / 2)
    val h = sinLat * sinLat + cos(lat1 * rad) * cos(lat2 * rad) * sinLon * sinLon
    return 2 * EARTH_RADIUS_M * asin(min(1.0, sqrt(h)))
}

private class GpxPoint(val lat: Double, val lon: Double, val track: Boolean) {
    var ele: Double? = null
}

/** A plain decimal, or null: no "NaN", hex, type suffixes or absurd lengths. */
private fun decimal(text: String): Double? = text
    .takeIf { it.length in 1..MAX_NUMBER_CHARS && it.all { c -> c in '0'..'9' || c in "+-.eE" } }
    ?.toDoubleOrNull()?.takeIf { it.isFinite() }

/** The quoted value of attribute [name] in a tag's text, or null. */
private fun attribute(tag: String, name: String): String? {
    var at = tag.indexOf(name)
    while (at >= 0) {
        var i = at + name.length
        while (i < tag.length && tag[i].isWhitespace()) i++
        if (tag.getOrNull(i) == '=' && tag.getOrNull(at - 1)?.isWhitespace() == true) {
            i++
            while (i < tag.length && tag[i].isWhitespace()) i++
            val quote = tag.getOrNull(i)
            val end = if (quote == '"' || quote == '\'') tag.indexOf(quote, i + 1) else -1
            return if (end > 0) tag.substring(i + 1, end) else null
        }
        at = tag.indexOf(name, at + 1)
    }
    return null
}

private fun point(tag: String, track: Boolean): GpxPoint? {
    val lat = attribute(tag, "lat")?.let(::decimal)
    val lon = attribute(tag, "lon")?.let(::decimal)
    if (lat == null || lon == null) return null
    return if (lat in -90.0..90.0 && lon in -180.0..180.0) GpxPoint(lat, lon, track) else null
}

/** The file's track and route points in order. */
private class GpxScanner(private val xml: String) {
    private val points = mutableListOf<GpxPoint>()
    private var open: GpxPoint? = null

    fun scan(): List<GpxPoint> {
        var lt = xml.indexOf('<')
        while (lt >= 0) {
            val end = when {
                xml.startsWith("<!--", lt) -> after("-->", lt)
                xml.startsWith("<![CDATA[", lt) -> after("]]>", lt)
                else -> tag(lt)
            }
            lt = if (end < 0) -1 else xml.indexOf('<', end)
        }
        return points
    }

    private fun after(marker: String, from: Int): Int = xml.indexOf(marker, from).let { if (it < 0) -1 else it + marker.length }

    /** Handles the tag at [lt]; returns the index after it, or -1 when it never closes. */
    private fun tag(lt: Int): Int {
        val gt = xml.indexOf('>', lt)
        if (gt < 0) return -1
        val closing = xml.startsWith("</", lt)
        val start = if (closing) lt + 2 else lt + 1
        var nameEnd = start
        while (nameEnd < gt && !xml[nameEnd].isWhitespace() && xml[nameEnd] != '/') nameEnd++
        when (xml.substring(start, nameEnd).substringAfter(':')) {
            "trkpt" -> pointTag(nameEnd, gt, closing, track = true)
            "rtept" -> pointTag(nameEnd, gt, closing, track = false)
            "ele" -> if (!closing) elevation(gt + 1)
        }
        return gt + 1
    }

    private fun pointTag(from: Int, gt: Int, closing: Boolean, track: Boolean) {
        if (closing) {
            open = null
            return
        }
        val p = point(xml.substring(from, gt), track)
        if (p != null) {
            points += p
            require(points.size <= GPX_MAX_POINTS) { "The GPX file has too many points." }
        }
        open = p.takeIf { xml[gt - 1] != '/' }
    }

    private fun elevation(from: Int) {
        val p = open ?: return
        if (p.ele != null) return
        // Longer text is not a number; reading no further keeps the scan linear.
        val end = xml.indexOf('<', from)
        if (end in from..from + MAX_NUMBER_CHARS * 2) p.ele = decimal(xml.substring(from, end).trim())
    }
}

/**
 * The elevation profile of a GPX track (or, without track points, its route): cumulative distance and elevation per
 * point; a point without an elevation still adds distance. Throws [IllegalArgumentException] with a plain message for
 * a file that is too large, declares a document type (never needed in a GPX, and how entity attacks start), or has
 * fewer than 2 points with an elevation or no distance. Mirrors pacing.ts#parseGpxProfile.
 */
fun parseGpxProfile(xml: String): List<ElevationPoint> {
    require(xml.length <= GPX_MAX_CHARS) { "The GPX file is too large." }
    require(!xml.contains("<!DOCTYPE", ignoreCase = true) && !xml.contains("<!ENTITY", ignoreCase = true)) {
        "The GPX file is not a plain GPX track."
    }
    val points = GpxScanner(xml).scan()
    val useTrack = points.any { it.track }
    val course = points.filter { it.track == useTrack }
    val out = mutableListOf<ElevationPoint>()
    var dist = 0.0
    for (i in course.indices) {
        val p = course[i]
        if (i > 0) dist += haversineM(course[i - 1].lat, course[i - 1].lon, p.lat, p.lon)
        p.ele?.let { out += ElevationPoint(dist, it) }
    }
    require(out.size >= 2) { "The GPX file needs at least 2 points with elevation." }
    require(out.last().distanceM - out.first().distanceM > 0) { "The GPX track covers no distance." }
    return out
}
