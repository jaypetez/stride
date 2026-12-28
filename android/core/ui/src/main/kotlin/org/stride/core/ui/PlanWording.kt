package org.stride.core.ui

import org.stride.core.shared.plan.plainReason

private val ISO_DATE = Regex("""\d{4}-\d{2}-\d{2}""")

/** [plainReason] with its dates in the phone's language, for every screen that shows a reason. */
fun plainWords(reason: String): String =
    plainReason(reason).replace(ISO_DATE) { m -> runCatching { Format.day(m.value) }.getOrDefault(m.value) }
