package com.aragonite.alexandria.app.notes

import android.content.Context
import java.text.NumberFormat

/** Presentation only: persisted measurements, filenames and wire numbers stay canonical. */
internal fun Context.uiNumber(value: Number): String =
    NumberFormat.getNumberInstance(resources.configuration.locales[0]).format(value)

internal fun Context.uiQuantity(resource: Int, count: Int): String =
    resources.getQuantityString(resource, count, uiNumber(count))
