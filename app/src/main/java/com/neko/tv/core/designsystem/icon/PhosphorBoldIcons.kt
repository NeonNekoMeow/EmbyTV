package com.neko.tv.core.designsystem.icon

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * Local Phosphor Bold icons (phosphor-icons/core, MIT License; https://phosphoricons.com).
 * Paths are copied unmodified from the official bold SVGs (256 viewport, filled).
 * White fill lets `Icon(tint = ...)` apply the component color.
 * Reserved for the player controls and menus (10-foot viewing weight).
 */
object PhosphorBoldIcons {

    private fun builder(name: String): ImageVector.Builder = ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 256f,
        viewportHeight = 256f,
    )

    private fun ImageVector.Builder.fill(d: String) {
        addPath(
            pathData = addPathNodes(d),
            fill = SolidColor(Color.White),
        )
    }

    val Play: ImageVector = builder("PhosphorBoldPlay").apply {
        fill("M234.49,111.07,90.41,22.94A20,20,0,0,0,60,39.87V216.13a20,20,0,0,0,30.41,16.93l144.08-88.13a19.82,19.82,0,0,0,0-33.86ZM84,208.85V47.15L216.16,128Z")
    }.build()

    val Pause: ImageVector = builder("PhosphorBoldPause").apply {
        fill("M200,28H160a20,20,0,0,0-20,20V208a20,20,0,0,0,20,20h40a20,20,0,0,0,20-20V48A20,20,0,0,0,200,28Zm-4,176H164V52h32ZM96,28H56A20,20,0,0,0,36,48V208a20,20,0,0,0,20,20H96a20,20,0,0,0,20-20V48A20,20,0,0,0,96,28ZM92,204H60V52H92Z")
    }.build()

    val Rewind: ImageVector = builder("PhosphorBoldRewind").apply {
        fill("M225.7,54.46a20,20,0,0,0-20.33.66L132,101.85v-30a19.91,19.91,0,0,0-30.63-16.72L13.19,111.29a19.79,19.79,0,0,0,0,33.42l88.18,56.17A19.91,19.91,0,0,0,132,184.16v-30l73.37,46.73A19.91,19.91,0,0,0,236,184.16V71.84A19.84,19.84,0,0,0,225.7,54.46ZM108,176.64,31.63,128,108,79.36Zm104,0L135.63,128,212,79.36Z")
    }.build()

    val FastForward: ImageVector = builder("PhosphorBoldFastForward").apply {
        fill("M246.81,111.29,158.63,55.12A19.91,19.91,0,0,0,128,71.84v30L54.63,55.12A19.91,19.91,0,0,0,24,71.84V184.16a19.93,19.93,0,0,0,30.63,16.72L128,154.15v30a19.93,19.93,0,0,0,30.63,16.72l88.18-56.17a19.79,19.79,0,0,0,0-33.42ZM48,176.64V79.36L124.38,128Zm104,0V79.36L228.38,128Z")
    }.build()

    val SkipForward: ImageVector = builder("PhosphorBoldSkipForward").apply {
        fill("M200,28a12,12,0,0,0-12,12v62l-113.45-71A20,20,0,0,0,44,47.88V208.12A20,20,0,0,0,74.55,225L188,154v62a12,12,0,0,0,24,0V40A12,12,0,0,0,200,28ZM68,200.73V55.27L184.3,128Z")
    }.build()

    val SkipBack: ImageVector = builder("PhosphorBoldSkipBack").apply {
        fill("M56,28a12,12,0,0,1,12,12v62l113.45-71A20,20,0,0,1,212,47.88V208.12A20,20,0,0,1,181.45,225L68,154v62a12,12,0,0,1-24,0V40A12,12,0,0,1,56,28ZM188,200.73V55.27L71.7,128Z")
    }.build()

    val MusicNotes: ImageVector = builder("PhosphorBoldMusicNotes").apply {
        fill("M215.38,14.54a12,12,0,0,0-10.29-2.18l-128,32A12,12,0,0,0,68,56V159.35A40,40,0,1,0,92,196V113.37l104-26v40A40,40,0,1,0,220,164V24A12,12,0,0,0,215.38,14.54ZM52,212a16,16,0,1,1,16-16A16,16,0,0,1,52,212ZM92,88.63V65.37l104-26V62.63ZM180,180a16,16,0,1,1,16-16A16,16,0,0,1,180,180Z")
    }.build()

    val Subtitles: ImageVector = builder("PhosphorBoldSubtitles").apply {
        fill("M224,44H32A20,20,0,0,0,12,64V192a20,20,0,0,0,20,20H224a20,20,0,0,0,20-20V64A20,20,0,0,0,224,44Zm-4,144H36V68H220ZM48,128a12,12,0,0,1,12-12H76a12,12,0,0,1,0,24H60A12,12,0,0,1,48,128Zm56,0a12,12,0,0,1,12-12h80a12,12,0,0,1,0,24H116A12,12,0,0,1,104,128ZM48,164a12,12,0,0,1,12-12h80a12,12,0,0,1,0,24H60A12,12,0,0,1,48,164Zm160,0a12,12,0,0,1-12,12H180a12,12,0,0,1,0-24h16A12,12,0,0,1,208,164Z")
    }.build()

    val Gauge: ImageVector = builder("PhosphorBoldGauge").apply {
        fill("M209.88,69.83A115.19,115.19,0,0,0,128,36h-.41C63.85,36.22,12,88.76,12,153.13V176a20,20,0,0,0,20,20H224a20,20,0,0,0,20-20V152A115.25,115.25,0,0,0,209.88,69.83ZM220,172H127.32l46.44-65A12,12,0,1,0,154.24,93L97.82,172H36V153.13c0-1.72,0-3.43.14-5.13H56a12,12,0,0,0,0-24H40.62c10.91-33.39,40-58.52,75.38-63.21V80a12,12,0,0,0,24,0V60.8A92,92,0,0,1,215.66,124H200a12,12,0,0,0,0,24h19.9c.06,1.33.1,2.66.1,4Z")
    }.build()

    val FrameCorners: ImageVector = builder("PhosphorBoldFrameCorners").apply {
        fill("M140,88a12,12,0,0,1,12-12h32a12,12,0,0,1,12,12v32a12,12,0,0,1-24,0V100H152A12,12,0,0,1,140,88ZM72,180h32a12,12,0,0,0,0-24H84V136a12,12,0,0,0-24,0v32A12,12,0,0,0,72,180ZM236,56V200a20,20,0,0,1-20,20H40a20,20,0,0,1-20-20V56A20,20,0,0,1,40,36H216A20,20,0,0,1,236,56Zm-24,4H44V196H212Z")
    }.build()

    val GearSix: ImageVector = builder("PhosphorBoldGearSix").apply {
        fill("M128,76a52,52,0,1,0,52,52A52.06,52.06,0,0,0,128,76Zm0,80a28,28,0,1,1,28-28A28,28,0,0,1,128,156Zm113.86-49.57A12,12,0,0,0,236,98.34L208.21,82.49l-.11-31.31a12,12,0,0,0-4.25-9.12,116,116,0,0,0-38-21.41,12,12,0,0,0-9.68.89L128,37.27,99.83,21.53a12,12,0,0,0-9.7-.9,116.06,116.06,0,0,0-38,21.47,12,12,0,0,0-4.24,9.1l-.14,31.34L20,98.35a12,12,0,0,0-5.85,8.11,110.7,110.7,0,0,0,0,43.11A12,12,0,0,0,20,157.66l27.82,15.85.11,31.31a12,12,0,0,0,4.25,9.12,116,116,0,0,0,38,21.41,12,12,0,0,0,9.68-.89L128,218.73l28.14,15.74a12,12,0,0,0,9.7.9,116.06,116.06,0,0,0,38-21.47,12,12,0,0,0,4.24-9.1l.14-31.34,27.81-15.81a12,12,0,0,0,5.85-8.11A110.7,110.7,0,0,0,241.86,106.43Zm-22.63,33.18-26.88,15.28a11.94,11.94,0,0,0-4.55,4.59c-.54,1-1.11,1.93-1.7,2.88a12,12,0,0,0-1.83,6.31L184.13,199a91.83,91.83,0,0,1-21.07,11.87l-27.15-15.19a12,12,0,0,0-5.86-1.53h-.29c-1.14,0-2.3,0-3.44,0a12.08,12.08,0,0,0-6.14,1.51L93,210.82A92.27,92.27,0,0,1,71.88,199l-.11-30.24a12,12,0,0,0-1.83-6.32c-.58-.94-1.16-1.91-1.7-2.88A11.92,11.92,0,0,0,63.7,155L36.8,139.63a86.53,86.53,0,0,1,0-23.24l26.88-15.28a12,12,0,0,0,4.55-4.58c.54-1,1.11-1.94,1.7-2.89a12,12,0,0,0,1.83-6.31L71.87,57A91.83,91.83,0,0,1,92.94,45.17l27.15,15.19a11.92,11.92,0,0,0,6.15,1.52c1.14,0,2.3,0,3.44,0a12.08,12.08,0,0,0,6.14-1.51L163,45.18A92.27,92.27,0,0,1,184.12,57l.11,30.24a12,12,0,0,0,1.83,6.32c.58.94,1.16,1.91,1.7,2.88A11.92,11.92,0,0,0,192.3,101l26.9,15.33A86.53,86.53,0,0,1,219.23,139.61Z")
    }.build()

    val ArrowLeft: ImageVector = builder("PhosphorBoldArrowLeft").apply {
        fill("M228,128a12,12,0,0,1-12,12H69l51.52,51.51a12,12,0,0,1-17,17l-72-72a12,12,0,0,1,0-17l72-72a12,12,0,0,1,17,17L69,116H216A12,12,0,0,1,228,128Z")
    }.build()

    val X: ImageVector = builder("PhosphorBoldX").apply {
        fill("M208.49,191.51a12,12,0,0,1-17,17L128,145,64.49,208.49a12,12,0,0,1-17-17L111,128,47.51,64.49a12,12,0,0,1,17-17L128,111l63.51-63.52a12,12,0,0,1,17,17L145,128Z")
    }.build()

    val ArrowsClockwise: ImageVector = builder("PhosphorBoldArrowsClockwise").apply {
        fill("M228,48V96a12,12,0,0,1-12,12H168a12,12,0,0,1,0-24h19l-7.8-7.8a75.55,75.55,0,0,0-53.32-22.26h-.43A75.49,75.49,0,0,0,72.39,75.57,12,12,0,1,1,55.61,58.41a99.38,99.38,0,0,1,69.87-28.47H126A99.42,99.42,0,0,1,196.2,59.23L204,67V48a12,12,0,0,1,24,0ZM183.61,180.43a75.49,75.49,0,0,1-53.09,21.63h-.43A75.55,75.55,0,0,1,76.77,179.8L69,172H88a12,12,0,0,0,0-24H40a12,12,0,0,0-12,12v48a12,12,0,0,0,24,0V189l7.8,7.8A99.42,99.42,0,0,0,130,226.06h.56a99.38,99.38,0,0,0,69.87-28.47,12,12,0,0,0-16.78-17.16Z")
    }.build()

    val Bookmarks: ImageVector = builder("PhosphorBoldBookmarks").apply {
        fill("M192,20H96A20,20,0,0,0,76,40V60H64A20,20,0,0,0,44,80V224a12,12,0,0,0,19.32,9.51L108,199.14l44.69,34.37A12,12,0,0,0,172,224V177.6l20.68,15.91A12,12,0,0,0,212,184V40A20,20,0,0,0,192,20ZM148,199.63l-32.69-25.14a12,12,0,0,0-14.63,0L68,199.63V84h80Zm40-40-16-12.3V80a20,20,0,0,0-20-20H100V44h88Z")
    }.build()

    val FilmStrip: ImageVector = builder("PhosphorBoldFilmStrip").apply {
        fill("M216,36H40A20,20,0,0,0,20,56V200a20,20,0,0,0,20,20H216a20,20,0,0,0,20-20V56A20,20,0,0,0,216,36ZM44,100h72v56H44Zm96-24V60h24V76Zm-24,0H92V60h24Zm0,104v16H92V180Zm24,0h24v16H140Zm0-24V100h72v56Zm72-80H188V60h24ZM68,60V76H44V60ZM44,180H68v16H44Zm144,16V180h24v16Z")
    }.build()

    val Check: ImageVector = builder("PhosphorBoldCheck").apply {
        fill("M232.49,80.49l-128,128a12,12,0,0,1-17,0l-56-56a12,12,0,1,1,17-17L96,183,215.51,63.51a12,12,0,0,1,17,17Z")
    }.build()

    private fun ImageVector.Builder.stroke(d: String, width: Float = 20f) {
        addPath(
            pathData = addPathNodes(d),
            fill = null,
            stroke = SolidColor(Color.White),
            strokeLineWidth = width,
            strokeLineCap = androidx.compose.ui.graphics.StrokeCap.Round,
            strokeLineJoin = androidx.compose.ui.graphics.StrokeJoin.Round,
        )
    }

    /** Caret-left chevron (back button). */
    val CaretLeft: ImageVector = builder("PhosphorBoldCaretLeft").apply {
        stroke("M160,48,80,128l80,80", width = 28f)
    }.build()

    /** Caret-down chevron (track select trigger row in the player side panel). */
    val CaretDown: ImageVector = builder("PhosphorBoldCaretDown").apply {
        fill("M216.49,104.49l-82,80a12,12,0,0,1-17,0l-82-80a12,12,0,1,1,17-17L128,159l76.49-71.51a12,12,0,1,1,17,17Z")
    }.build()

    /** Information glyph (playback info button). */
    val Info: ImageVector = builder("PhosphorBoldInfo").apply {
        stroke("M128,128m-96,0a96,96 0 1,0 192,0a96,96 0 1,0 -192,0", width = 24f)
        stroke("M128,120v56", width = 24f)
        fill("M128,80m-16,0a16,16 0 1,0 32,0a16,16 0 1,0 -32,0")
    }.build()

    /** Speaker with sound waves (audio panel). */
    val SpeakerHigh: ImageVector = builder("PhosphorBoldSpeakerHigh").apply {
        fill("M152,32a16,16,0,0,0-16.84,3.11L77.38,76H52A28,28,0,0,0,24,104v48a28,28,0,0,0,28,28H77.38l57.78,40.89A16,16,0,0,0,164,208V48A16,16,0,0,0,152,32Zm-12,152.89L96,154.44V101.56l44-30.45ZM140,48Z")
        stroke("M196,100a40,40,0,0,1,0,56", width = 22f)
        stroke("M224,72a76,76,0,0,1,0,112", width = 22f)
    }.build()

    /** Display monitor (picture & speed panel). */
    val Monitor: ImageVector = builder("PhosphorBoldMonitor").apply {
        stroke("M40,40H216a16,16,0,0,1,16,16V168a16,16,0,0,1-16,16H40a16,16,0,0,1-16-16V56A16,16,0,0,1,40,40Z", width = 22f)
        stroke("M128,184v32", width = 22f)
        stroke("M88,220h80", width = 22f)
    }.build()

    /** Horizontal three-dot overflow (more panel). */
    val DotsThree: ImageVector = builder("PhosphorBoldDotsThree").apply {
        fill("M64,128m-20,0a20,20 0 1,0 40,0a20,20 0 1,0 -40,0")
        fill("M128,128m-20,0a20,20 0 1,0 40,0a20,20 0 1,0 -40,0")
        fill("M192,128m-20,0a20,20 0 1,0 40,0a20,20 0 1,0 -40,0")
    }.build()

    /** Minus glyph (stepper decrement button). */
    val Minus: ImageVector = builder("PhosphorBoldMinus").apply {
        fill("M228,128a12,12,0,0,1-12,12H40a12,12,0,0,1,0-24H216A12,12,0,0,1,228,128Z")
    }.build()

    /** Plus glyph (stepper increment button). */
    val Plus: ImageVector = builder("PhosphorBoldPlus").apply {
        fill("M228,128a12,12,0,0,1-12,12H140v76a12,12,0,0,1-24,0V140H40a12,12,0,0,1,0-24h76V40a12,12,0,0,1,24,0v76h76A12,12,0,0,1,228,128Z")
    }.build()

    /** Search glyph (danmaku search keyword field). */
    val MagnifyingGlass: ImageVector = builder("PhosphorBoldMagnifyingGlass").apply {
        stroke("M113,45a68,68,0,1,0,0,136a68,68,0,1,0,0,-136", width = 24f)
        stroke("M163,163L213,213", width = 24f)
    }.build()

    /** Danmaku glyph: three uneven staggered horizontal lines (emby-danmaku-search.html). */
    val Danmaku: ImageVector = builder("PhosphorBoldDanmaku").apply {
        stroke("M81,68H222", width = 24f)
        stroke("M32,128H151", width = 24f)
        stroke("M100,188H222", width = 24f)
    }.build()

    /** Warning circle glyph (danmaku search failure state). */
    val WarningCircle: ImageVector = builder("PhosphorBoldWarningCircle").apply {
        stroke("M128,32a96,96,0,1,0,0,192a96,96,0,1,0,0,-192", width = 22f)
        stroke("M128,81V143", width = 24f)
        fill("M128,177m-12,0a12,12 0 1,0 24,0a12,12 0 1,0 -24,0")
    }.build()
}
