package com.homedeck.glucose

import java.util.Locale
import kotlin.math.roundToInt

/** Values are kept in mg/dL everywhere; this is what they are shown and typed in. */
enum class GlucoseUnit { MG_DL, MMOL }

const val MGDL_PER_MMOL = 18.0182

/** Canonical mg/dL shown as mg/dL (whole) or mmol/L (one decimal). */
fun formatGlucose(mgdl: Double, units: GlucoseUnit): String =
    if (units == GlucoseUnit.MG_DL) mgdl.roundToInt().toString()
    else String.format(Locale.UK, "%.1f", mgdl / MGDL_PER_MMOL)

fun unitLabel(units: GlucoseUnit): String = if (units == GlucoseUnit.MG_DL) "mg/dL" else "mmol/L"
