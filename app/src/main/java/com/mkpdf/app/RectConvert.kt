package com.mkpdf.app

/**
 * Convert a rectangle from DISPLAYED page coordinates (origin top-left, Y increasing down,
 * already rotated by the page's current rotation) into PDF user space
 * (origin bottom-left, Y increasing up, unrotated).
 *
 * W, H are the DISPLAYED page dimensions in points — i.e. after the page rotation
 * has been applied. For 90° / 270°, the displayed page is (unrotated height) × (unrotated width).
 *
 * The four formulas were verified against pdfcraft's user_to_view direction (links / form fields):
 *   0°   : (dLeft,           H - dBottom, dRight,           H - dTop)
 *   90°  : (dTop,            dLeft,       dBottom,          dRight)
 *   180° : (W - dRight,      dTop,        W - dLeft,        dBottom)
 *   270° : (H - dBottom,     W - dRight,  H - dTop,         W - dLeft)
 *
 * Rotation is normalised: 360 ≡ 0, -90 ≡ 270, and any value rounds to the nearest 90°.
 */
internal fun displayRectToUserRect(
    dLeft: Float,
    dTop: Float,
    dRight: Float,
    dBottom: Float,
    displayedWidthPt: Float,
    displayedHeightPt: Float,
    rotation: Int
): List<Double> {
    val norm = ((rotation % 360) + 360) % 360
    val rot = ((norm + 45) / 90 * 90) % 360
    val W = displayedWidthPt
    val H = displayedHeightPt
    return when (rot) {
        90 -> listOf(
            dTop.toDouble(),
            dLeft.toDouble(),
            dBottom.toDouble(),
            dRight.toDouble()
        )
        180 -> listOf(
            (W - dRight).toDouble(),
            dTop.toDouble(),
            (W - dLeft).toDouble(),
            dBottom.toDouble()
        )
        270 -> listOf(
            (H - dBottom).toDouble(),
            (W - dRight).toDouble(),
            (H - dTop).toDouble(),
            (W - dLeft).toDouble()
        )
        else -> listOf(
            dLeft.toDouble(),
            (H - dBottom).toDouble(),
            dRight.toDouble(),
            (H - dTop).toDouble()
        )
    }
}