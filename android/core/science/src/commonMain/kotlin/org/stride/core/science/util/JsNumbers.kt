package org.stride.core.science.util

/*
 * The JavaScript number semantics above the engine (NAV-002): core:shared ports of packages/core code that rounds
 * with toFixed and Math.round (the metric tiles) call these, so they round exactly as the TypeScript does and as the
 * engine's own internal helpers do. Thin public wrappers; the semantics live in Js.kt.
 */

/** JS `Number(x.toFixed(digits))`: the exact binary value rounded half away from zero. */
fun jsToFixed(x: Double, digits: Int): Double = toFixed(x, digits)

/** JS `Math.round`: nearest integer, ties toward +Infinity. */
fun jsMathRound(x: Double): Double = jsRound(x)

/** JS `String(n)` for integers and short decimals ("48.4", "2589", "-5.7"). */
fun jsNumberString(n: Double): String = jsString(n)
