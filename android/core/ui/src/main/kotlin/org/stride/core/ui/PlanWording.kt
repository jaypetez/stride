package org.stride.core.ui

import org.stride.core.shared.plan.plainReason

/** A stored reason of the adaptation loop in the app's own words ([plainReason]), with its dates written for the reader. */
fun plainWords(reason: String): String = plainReason(reason) { date -> runCatching { Format.day(date) }.getOrDefault(date) }
