package com.mpedreira.nimwifi

import android.content.Context
import android.graphics.Bitmap
import androidx.core.graphics.createBitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View

class PointsOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    // --- Свойства для точек Stop-and-Go ---
    private val pointsToDraw = mutableListOf<Pair<Float, Float>>()
    private val pointPaint = Paint().apply {
        color = Color.RED
        style = Paint.Style.FILL
        isAntiAlias = true
    }
    private val strokePaint = Paint().apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 4f
        isAntiAlias = true
    }

    // --- Свойства для Continuous (Треки) ---
    private val activeTrackPoints = mutableListOf<PointF>() // То, что рисуем прямо сейчас
    private val completedTracks = mutableListOf<List<PointF>>() // Старые треки

    private val trackPaint = Paint().apply {
        color = Color.GREEN
        style = Paint.Style.STROKE
        strokeWidth = 6f
        isAntiAlias = true
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val activeTrackPaint = Paint().apply {
        color = Color.MAGENTA // Активный трек рисуем другим цветом
        style = Paint.Style.STROKE
        strokeWidth = 8f
        isAntiAlias = true
        strokeCap = Paint.Cap.ROUND
    }

    private val waypointPaint = Paint().apply {
        color = Color.MAGENTA
        style = Paint.Style.FILL
        isAntiAlias = true
    }


    // --- Свойства для линии калибровки ---
    private val calibrationLinePoints = mutableListOf<PointF>()
    private val calibrationPaint = Paint().apply {
        color = Color.CYAN
        strokeWidth = 8f
        style = Paint.Style.STROKE
        isAntiAlias = true
    }

    // --- Общие свойства ---
    private var imageMatrix: Matrix? = null
    private var coordinateMapper: ImageCoordinateMapper? = null
    private val radius = 15f
    private val noteMarkers = mutableListOf<PointF>()
    private val notePaint = Paint().apply {
        color = Color.BLUE
        style = Paint.Style.FILL
        isAntiAlias = true
    }

    // --- Survey guide: coverage gradient (pre-rendered in floor-plan space) and next point ---
    private var coverageBitmap: Bitmap? = null
    private var coverageKey: Any? = null
    private var coverageLayer: Any? = null
    private val coverageJobs = LatestOnly()
    private var suggestion: PointF? = null
    private var suggestionMoved = false
    private val density = resources.displayMetrics.density
    private val coveragePaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val coverageMatrix = Matrix()
    private val suggestionPaint = Paint().apply {
        color = SUGGESTION_COLOR
        style = Paint.Style.STROKE
        strokeWidth = 3f * density
        pathEffect = DashPathEffect(floatArrayOf(8f * density, 5f * density), 0f)
        isAntiAlias = true
    }
    private val suggestionCrossPaint = Paint().apply {
        color = SUGGESTION_COLOR
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        isAntiAlias = true
    }
    private val suggestionHaloPaint = Paint().apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 6f * density
        isAntiAlias = true
    }

    // --- Home mode: the recommended zone for the next node and the best spot in it (floor-plan pixels) ---
    private var homeZone: List<PointF> = emptyList()
    private var homeZoneCellPx = 0f
    private var homeBest: PointF? = null

    /** An access point the user placed ([SurveyApMode]); [moving] highlights the one that waits for its new place. */
    data class ApDot(val at: PointF, val name: String, val router: Boolean, val moving: Boolean)

    private var apDots: List<ApDot> = emptyList()
    private var rogueSpots: List<RogueAps.Spot> = emptyList()
    private val rogueFill = Paint().apply { style = Paint.Style.FILL; isAntiAlias = true }
    private val rogueRing = Paint().apply { color = Color.BLACK; style = Paint.Style.STROKE; strokeWidth = 2f * density; isAntiAlias = true }
    private val rogueOwnRing = Paint().apply { color = Color.rgb(200, 30, 30); style = Paint.Style.STROKE; strokeWidth = 3f * density; isAntiAlias = true }
    private val rogueText = Paint().apply { color = Color.WHITE; textAlign = Paint.Align.CENTER; textSize = 9f * density; isFakeBoldText = true; isAntiAlias = true }

    /** The strongest foreign (rogue) radio heard at each point, drawn as a dot with its level; empty hides it. */
    fun setRogue(spots: List<RogueAps.Spot>) {
        if (spots == rogueSpots) return
        rogueSpots = spots
        invalidate()
    }
    private val apFill = Paint().apply { style = Paint.Style.FILL; isAntiAlias = true }
    private val apRing = Paint().apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 3f * density; isAntiAlias = true }
    private val apText = Paint().apply { color = Color.WHITE; textAlign = Paint.Align.CENTER; textSize = 9f * density; isFakeBoldText = true; isAntiAlias = true }
    private val apName = Paint().apply { color = Color.BLACK; textAlign = Paint.Align.CENTER; textSize = 11f * density; isAntiAlias = true; setShadowLayer(3f * density, 0f, 0f, Color.WHITE) }

    private var moveFrom: PointF? = null
    private var improvedCells: List<PointF> = emptyList()
    private var regressedCells: List<PointF> = emptyList()
    private var reconfigCellPx = 0f
    private val improvedPaint = Paint().apply { color = Color.argb(70, 30, 140, 60); style = Paint.Style.FILL; isAntiAlias = false }
    private val regressedPaint = Paint().apply { color = Color.argb(80, 190, 40, 40); style = Paint.Style.FILL; isAntiAlias = false }
    private val estimateOutline = Paint().apply { color = Color.argb(150, 40, 40, 40); style = Paint.Style.STROKE; strokeWidth = 1.5f * density; pathEffect = android.graphics.DashPathEffect(floatArrayOf(6f * density, 4f * density), 0f); isAntiAlias = true }
    private val moveArrow = Paint().apply { color = Color.rgb(176, 96, 0); style = Paint.Style.STROKE; strokeWidth = 3f * density; pathEffect = android.graphics.DashPathEffect(floatArrayOf(10f * density, 6f * density), 0f); isAntiAlias = true }

    /**
     * Reconfigure: where the AP to move is now (drawn with a dashed arrow to the best spot) and the cells where the estimate says coverage
     * gets better (green) or worse (red). Dashed outlines mark them as **estimated**, never measured.
     */
    fun setReconfig(from: PointF?, improved: List<PointF>, regressed: List<PointF>, cellPx: Float) {
        if (from == moveFrom && improved == improvedCells && regressed == regressedCells && cellPx == reconfigCellPx) return
        moveFrom = from
        improvedCells = improved
        regressedCells = regressed
        reconfigCellPx = cellPx
        invalidate()
    }

    private var dominantMarks: List<SurveyHomeMode.DominantMark> = emptyList()
    private val dominantFill = Paint().apply { style = Paint.Style.FILL; isAntiAlias = true }
    private val dominantRing = Paint().apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 2f * density; isAntiAlias = true }
    private val dominantText = Paint().apply { color = Color.WHITE; textAlign = Paint.Align.CENTER; textSize = 9f * density; isFakeBoldText = true; isAntiAlias = true }

    /** Reconfigure: a letter and a colour at each measured point for the AP that is strongest there (by signal); empty hides them. */
    internal fun setDominant(marks: List<SurveyHomeMode.DominantMark>) {
        if (marks == dominantMarks) return
        dominantMarks = marks
        invalidate()
    }

    /** The APs placed on the plan; empty hides them. */
    fun setAps(dots: List<ApDot>) {
        if (dots == apDots) return
        apDots = dots
        invalidate()
    }
    private val homeZonePaint = Paint().apply {
        color = HOME_ZONE_COLOR
        style = Paint.Style.FILL
        isAntiAlias = false
    }
    private val homeBestPaint = Paint().apply {
        color = HOME_BEST_COLOR
        style = Paint.Style.FILL_AND_STROKE
        strokeWidth = 2f * density
        isAntiAlias = true
    }
    private val homeBestHaloFill = Paint().apply {
        color = Color.WHITE
        style = Paint.Style.FILL
        isAntiAlias = true
    }
    private val homeBestText = Paint().apply {
        color = HOME_BEST_COLOR
        textAlign = Paint.Align.CENTER
        textSize = 9f * density
        isFakeBoldText = true
        isAntiAlias = true
    }
    private val homeBestHaloPaint = Paint().apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 6f * density
        isAntiAlias = true
    }

    // The part of the plan taken to be the house (guessed or drawn), the limits drawn, and a polygon in progress.
    private var homeArea: List<PointF> = emptyList()
    private var homeAreaCellPx = 0f
    private var homeLimits: List<List<PointF>> = emptyList()
    private var homeDraft: List<PointF> = emptyList()
    private val homeAreaPaint = Paint().apply { color = HOME_AREA_COLOR; style = Paint.Style.FILL; isAntiAlias = false }
    private val homeLimitPaint = Paint().apply {
        color = HOME_LIMIT_COLOR
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * density
        pathEffect = DashPathEffect(floatArrayOf(10f * density, 6f * density), 0f)
        isAntiAlias = true
    }
    private val homeDraftPaint = Paint().apply { color = HOME_LIMIT_COLOR; style = Paint.Style.STROKE; strokeWidth = 3.5f * density; isAntiAlias = true }
    private val homeDraftDotPaint = Paint().apply { color = HOME_LIMIT_COLOR; style = Paint.Style.FILL; isAntiAlias = true }

    // --- Comparison of two measurements: the change map under, and each point with its change written on it ---
    class ChangeMarker(val x: Float, val y: Float, val colour: Int, val label: String)
    class ChangeCell(val x: Float, val y: Float, val delta: Float, val confidence: Float)

    private var changeMarkers: List<ChangeMarker> = emptyList()
    private var changeCells: List<ChangeCell> = emptyList()
    private var changeCellPx = 0f
    private val changeCellPaint = Paint().apply { style = Paint.Style.FILL; isAntiAlias = false }
    private val changeDotPaint = Paint().apply { style = Paint.Style.FILL; isAntiAlias = true }
    private val changeRingPaint = Paint().apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 2.5f * density; isAntiAlias = true }
    private val changeTextPaint = Paint().apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        textSize = 11f * density
        isFakeBoldText = true
        isAntiAlias = true
    }

    /** The comparison to draw; empty lists hide it. [cellPx] is the side of one cell of the change map. */
    fun setChanges(markers: List<ChangeMarker>, cells: List<ChangeCell>, cellPx: Float) {
        changeMarkers = markers
        changeCells = cells
        changeCellPx = cellPx
        invalidate()
    }

    /** What the planner counts as house (cell centres), so the user can see when the guess is wrong. */
    fun setHomeArea(cells: List<PointF>, cellPx: Float) {
        if (cells == homeArea && cellPx == homeAreaCellPx) return
        homeArea = cells
        homeAreaCellPx = cellPx
        invalidate()
    }

    /** The limits drawn (the outline, then the parts left out) and the polygon being drawn. */
    fun setHomeLimits(polygons: List<List<PointF>>, draft: List<PointF>) {
        if (polygons == homeLimits && draft == homeDraft) return
        homeLimits = polygons
        homeDraft = draft
        invalidate()
    }

    /** The zone where the next node may go (cell centres), its cell size and the best spot; empty hides it. */
    fun setHomeZone(zone: List<PointF>, cellPx: Float, best: PointF?) {
        if (zone == homeZone && cellPx == homeZoneCellPx && best == homeBest) return
        homeZone = zone
        homeZoneCellPx = cellPx
        homeBest = best
        invalidate()
    }

    private var guideGrid: GuideGrid? = null
    private val gridPaint = Paint().apply {
        color = GRID_COLOR
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
        isAntiAlias = true
    }

    /** Survey-guide grid drawn over the plan; null hides it. */
    fun setGuideGrid(grid: GuideGrid?) {
        if (grid == guideGrid) return
        guideGrid = grid
        invalidate()
    }

    /** Screen position (this view's coordinates) of a floor-plan point, or null before layout. */
    fun screenPosition(x: Float, y: Float): PointF? {
        val matrix = imageMatrix ?: return null
        val t = transformPoint(x, y, matrix)
        return PointF(t[0], t[1])
    }

    /**
     * Coverage of each measurement: a radial gradient of [radiusPx] floor-plan pixels coloured by
     * its strongest signal. Rendered once into a down-scaled bitmap so panning stays cheap.
     */
    /**
     * Coverage layer. RC4 · 4: the bitmap and its gradients are drawn on a background thread; a
     * result is shown only if nothing newer was asked for meanwhile. [layer] identifies floor and
     * network: when it changes, the old layer disappears at once; new samples of the same layer keep
     * the previous bitmap until the new one is ready. The bitmap keeps the plan's proportions and
     * is mapped to original floor-plan pixels when drawn, so pan and zoom are unaffected.
     */
    fun setCoverage(samples: List<CoverageSample>, radiusPx: Float?, sourceWidth: Int, sourceHeight: Int, layer: Any? = null) {
        val key = listOf(samples, radiusPx, sourceWidth, sourceHeight, layer)
        if (key == coverageKey) return
        if (layer != coverageLayer || radiusPx == null || samples.isEmpty()) {
            coverageBitmap = null
            invalidate()
        }
        coverageKey = key
        coverageLayer = layer
        val ticket = coverageJobs.begin()
        if (radiusPx == null || radiusPx <= 0f || samples.isEmpty() || sourceWidth <= 0 || sourceHeight <= 0) return
        coverageExecutor.execute {
            if (!coverageJobs.isCurrent(ticket)) return@execute
            val bitmap = runCatching { drawCoverage(samples, radiusPx, sourceWidth, sourceHeight) }.getOrNull()
            post {
                if (coverageJobs.isCurrent(ticket)) {
                    coverageBitmap = bitmap
                    invalidate()
                }
            }
        }
    }

    private fun drawCoverage(samples: List<CoverageSample>, radiusPx: Float, sourceWidth: Int, sourceHeight: Int): Bitmap {
        val scale = minOf(1f, MAX_COVERAGE_SIDE.toFloat() / maxOf(sourceWidth, sourceHeight))
        val bitmap = createBitmap(
            (sourceWidth * scale).toInt().coerceAtLeast(1),
            (sourceHeight * scale).toInt().coerceAtLeast(1)
        )
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val radius = (radiusPx * scale).coerceAtLeast(1f)
        // Weakest first, so the strongest reading at a spot is the one on top.
        samples.sortedBy { it.bestRssi ?: Int.MIN_VALUE }.forEach { sample ->
            val color = SurveyGuide.rssiColor(sample.bestRssi)
            paint.shader = RadialGradient(
                sample.x * scale, sample.y * scale, radius,
                intArrayOf(withAlpha(color, 170), withAlpha(color, 120), withAlpha(color, 0)),
                floatArrayOf(0f, 0.6f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(sample.x * scale, sample.y * scale, radius, paint)
        }
        return bitmap
    }

    override fun onDetachedFromWindow() {
        coverageJobs.begin() // anything still drawing is stale
        super.onDetachedFromWindow()
    }

    /** Next suggested point (floor-plan pixels); [moved] when the user placed it by hand. */
    fun setSuggestion(point: PointF?, moved: Boolean) {
        if (point == suggestion && moved == suggestionMoved) return
        suggestion = point
        suggestionMoved = moved
        suggestionPaint.pathEffect = if (moved) null else DashPathEffect(floatArrayOf(8f * density, 5f * density), 0f)
        invalidate()
    }

    private fun withAlpha(color: Int, alpha: Int) = (color and 0x00FFFFFF) or (alpha shl 24)

    internal fun updateTransform(matrix: Matrix, coordinateMapper: ImageCoordinateMapper) {
        this.imageMatrix = Matrix(matrix)
        this.coordinateMapper = coordinateMapper
        invalidate()
    }

    // ================== DATA SETTERS ==================

    /**
     * Point markers ([MapMarker]): coloured by their [PointState] for the selected network (null
     * state = no SSID selected), an outer ring for a second AP above the secondary threshold, and
     * the RC4 · 3 [PointStatus] badge.
     */
    private val pointMarkers = mutableListOf<MapMarker>()
    private var pointMarkersSource: List<MapMarker>? = null
    private val performanceBadgePaint = Paint().apply { color = Color.rgb(21, 101, 192); style = Paint.Style.FILL; isAntiAlias = true }
    private val inconclusivePaint = Paint().apply { color = Color.rgb(117, 117, 117); style = Paint.Style.FILL; isAntiAlias = true }
    private val failureBadgePaint = Paint().apply { color = Color.rgb(198, 40, 40); style = Paint.Style.FILL; isAntiAlias = true }
    private val badgeStrokePaint = Paint().apply { color = Color.WHITE; style = Paint.Style.FILL; isAntiAlias = true }
    private val badgeMarkPaint = Paint().apply {
        color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 3f; strokeCap = Paint.Cap.ROUND; isAntiAlias = true
    }
    private val okPaint = Paint().apply { color = Color.rgb(27, 110, 32); style = Paint.Style.FILL; isAntiAlias = true }
    private val okRingPaint = Paint().apply { color = Color.rgb(27, 110, 32); style = Paint.Style.STROKE; strokeWidth = 3f; isAntiAlias = true }
    private val weakPaint = Paint().apply { color = Color.rgb(230, 126, 0); style = Paint.Style.FILL; isAntiAlias = true }
    private val unmeasuredPaint = Paint().apply {
        color = Color.DKGRAY; style = Paint.Style.STROKE; strokeWidth = 5f; isAntiAlias = true
    }

    fun setPointMarkers(markers: List<MapMarker>) {
        if (markers === pointMarkersSource) return // memoized: unchanged since the last state
        pointMarkersSource = markers
        pointMarkers.clear()
        pointMarkers.addAll(markers)
        invalidate()
    }

    fun setScanPoints(points: List<Pair<Float, Float>>) {
        pointsToDraw.clear()
        pointsToDraw.addAll(points)
        invalidate()
    }

    fun setNoteMarkers(points: List<PointF>) {
        noteMarkers.clear()
        noteMarkers.addAll(points)
        invalidate()
    }

    // НОВОЕ: Установка активного трека
    fun setActiveTrack(points: List<PointF>) {
        activeTrackPoints.clear()
        activeTrackPoints.addAll(points)
        invalidate()
    }

    // НОВОЕ: Установка завершенных треков
    fun setCompletedTracks(sessions: List<ContinuousScanSession>) {
        // Same sessions (a progress-only update): nothing to rebuild or repaint.
        if (sessions === completedSource) return
        completedSource = sessions
        completedTracks.clear()
        sessions.forEach { session ->
            val track = session.waypoints.map { wp -> PointF(wp.x, wp.y) }
            completedTracks.add(track)
        }
        invalidate()
    }

    fun setCalibrationLine(points: List<PointF>) {
        calibrationLinePoints.clear()
        calibrationLinePoints.addAll(points)
        invalidate()
    }

    fun clearCalibrationLine() {
        calibrationLinePoints.clear()
        invalidate()
    }

    fun clearAll() {
        coverageJobs.begin()
        coverageBitmap = null
        guideGrid = null
        homeZone = emptyList()
        homeBest = null
        homeArea = emptyList()
        homeLimits = emptyList()
        homeDraft = emptyList()
        changeMarkers = emptyList()
        changeCells = emptyList()
        coverageKey = null
        coverageLayer = null
        pointMarkersSource = null
        suggestion = null
        pointsToDraw.clear()
        pointMarkers.clear()
        noteMarkers.clear()
        calibrationLinePoints.clear()
        activeTrackPoints.clear()
        completedTracks.clear()
        completedSource = null
        invalidate()
    }

    private var completedSource: List<ContinuousScanSession>? = null

    /** A point being dragged: where it was and where it would land (plan pixels); [blocked]: too close to another. */
    private class Drag(val fromX: Float, val fromY: Float, val x: Float, val y: Float, val blocked: Boolean)

    private var drag: Drag? = null
    private val dragLinePaint = Paint().apply {
        color = Color.rgb(97, 97, 97); style = Paint.Style.STROKE; strokeWidth = 2f * resources.displayMetrics.density; isAntiAlias = true
    }
    private val dragGhostPaint = Paint().apply { color = Color.BLACK; style = Paint.Style.FILL; isAntiAlias = true }
    private val dragBlockedPaint = Paint().apply { color = Color.rgb(198, 40, 40); style = Paint.Style.FILL; isAntiAlias = true }
    private val dragRingPaint = Paint().apply {
        color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 3f * resources.displayMetrics.density; isAntiAlias = true
    }

    /** Shows the point being dragged ([x], [y]: where it would land); null ends it. */
    fun setDrag(fromX: Float, fromY: Float, x: Float, y: Float, blocked: Boolean) {
        drag = Drag(fromX, fromY, x, y, blocked)
        invalidate()
    }

    fun clearDrag() {
        if (drag != null) {
            drag = null
            invalidate()
        }
    }

    // ================== DRAWING ==================

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val currentMatrix = imageMatrix ?: return

        // 0. Coverage gradient under everything else
        coverageBitmap?.let { bitmap ->
            val mapper = coordinateMapper
            val drawableWidth = mapper?.drawableWidth?.toFloat() ?: bitmap.width.toFloat()
            val drawableHeight = mapper?.drawableHeight?.toFloat() ?: bitmap.height.toFloat()
            coverageMatrix.setScale(drawableWidth / bitmap.width, drawableHeight / bitmap.height)
            coverageMatrix.postConcat(currentMatrix)
            canvas.drawBitmap(bitmap, coverageMatrix, coveragePaint)
        }

        // 0b. Survey-guide grid over the coverage, under points and routes
        guideGrid?.let { drawGuideGrid(canvas, it, currentMatrix) }

        // 0c-. Home mode: what is taken to be the house, under the zone
        if (homeArea.isNotEmpty() && homeAreaCellPx > 0f) {
            val half = homeAreaCellPx / 2f
            for (c in homeArea) {
                val a = transformPoint(c.x - half, c.y - half, currentMatrix)
                val ax = a[0]
                val ay = a[1]
                val b = transformPoint(c.x + half, c.y + half, currentMatrix)
                canvas.drawRect(minOf(ax, b[0]), minOf(ay, b[1]), maxOf(ax, b[0]), maxOf(ay, b[1]), homeAreaPaint)
            }
        }
        for (polygon in homeLimits) drawPath(canvas, polygon + polygon.first(), homeLimitPaint, currentMatrix)
        if (homeDraft.isNotEmpty()) {
            drawPath(canvas, homeDraft, homeDraftPaint, currentMatrix)
            for (corner in homeDraft) {
                val t = transformPoint(corner.x, corner.y, currentMatrix)
                canvas.drawCircle(t[0], t[1], 5f * density, homeDraftDotPaint)
            }
        }

        // 0c'. The change between two measurements: smooth, faded away from the measured points
        if (changeCells.isNotEmpty() && changeCellPx > 0f) {
            val half = changeCellPx / 2f
            for (c in changeCells) {
                val strength = (kotlin.math.abs(c.delta) / 15f).coerceIn(0f, 1f)
                val alpha = (c.confidence * (40f + 120f * strength)).toInt().coerceIn(0, 190)
                changeCellPaint.color = if (c.delta >= 0f) Color.argb(alpha, 27, 110, 32) else Color.argb(alpha, 198, 40, 40)
                val a = transformPoint(c.x - half, c.y - half, currentMatrix)
                val ax = a[0]
                val ay = a[1]
                val b = transformPoint(c.x + half, c.y + half, currentMatrix)
                canvas.drawRect(minOf(ax, b[0]), minOf(ay, b[1]), maxOf(ax, b[0]), maxOf(ay, b[1]), changeCellPaint)
            }
        }

        // 0c. Home mode: the zone for the next node, under the points
        if (homeZone.isNotEmpty() && homeZoneCellPx > 0f) {
            val half = homeZoneCellPx / 2f
            for (c in homeZone) {
                val a = transformPoint(c.x - half, c.y - half, currentMatrix)
                val ax = a[0]
                val ay = a[1]
                val b = transformPoint(c.x + half, c.y + half, currentMatrix)
                canvas.drawRect(minOf(ax, b[0]), minOf(ay, b[1]), maxOf(ax, b[0]), maxOf(ay, b[1]), homeZonePaint)
            }
        }

        // 1. Рисуем ЗАВЕРШЕННЫЕ треки (Зеленые)
        for (track in completedTracks) {
            drawPath(canvas, track, trackPaint, currentMatrix)
        }

        // 2. Рисуем АКТИВНЫЙ трек (Маджента)
        if (activeTrackPoints.isNotEmpty()) {
            drawPath(canvas, activeTrackPoints, activeTrackPaint, currentMatrix)
            drawPointsFromList(canvas, activeTrackPoints, waypointPaint, currentMatrix, 12f)
        }

        // 3. Рисуем точки Stop-and-Go (Красные)
        for (point in pointsToDraw) {
            val t = transformPoint(point.first, point.second, currentMatrix)
            canvas.drawCircle(t[0], t[1], radius, strokePaint)
            canvas.drawCircle(t[0], t[1], radius, pointPaint)
        }
        // 3b. Points by state for the selected SSID: filled green (ok), orange (weak), red with a
        // cross (SSID not detected), hollow ring (no local measurement: planned or imported).
        for (marker in pointMarkers) {
            val t = transformPoint(marker.x, marker.y, currentMatrix)
            if (marker.redundant) canvas.drawCircle(t[0], t[1], radius + 7f, okRingPaint)
            when (marker.state) {
                PointState.NOT_MEASURED -> {
                    canvas.drawCircle(t[0], t[1], radius, strokePaint)
                    canvas.drawCircle(t[0], t[1], radius, unmeasuredPaint)
                }
                PointState.SSID_NOT_DETECTED -> {
                    canvas.drawCircle(t[0], t[1], radius, strokePaint)
                    canvas.drawCircle(t[0], t[1], radius, pointPaint)
                    canvas.drawLine(t[0] - radius / 2, t[1] - radius / 2, t[0] + radius / 2, t[1] + radius / 2, strokePaint)
                    canvas.drawLine(t[0] - radius / 2, t[1] + radius / 2, t[0] + radius / 2, t[1] - radius / 2, strokePaint)
                }
                else -> {
                    canvas.drawCircle(t[0], t[1], radius, strokePaint)
                    canvas.drawCircle(
                        t[0], t[1], radius,
                        // By verdict: green meets, red does not, grey not conclusive; else by signal.
                        when (marker.verdict) {
                            VerdictState.PASS -> okPaint
                            VerdictState.FAIL -> pointPaint
                            VerdictState.MISSING -> inconclusivePaint
                            else -> when (marker.state) {
                                PointState.OK -> okPaint
                                PointState.WEAK -> weakPaint
                                else -> pointPaint
                            }
                        }
                    )
                }
            }
            // Badge at the upper right: blue (performance passed) or red with a bar (a test failed).
            val badge = when (marker.status) {
                PointStatus.PERFORMANCE -> performanceBadgePaint
                PointStatus.FAILURE -> failureBadgePaint
                else -> null
            }
            if (badge != null) {
                val bx = t[0] + radius * 0.85f
                val by = t[1] - radius * 0.85f
                val br = radius * 0.55f
                canvas.drawCircle(bx, by, br + 2f, badgeStrokePaint)
                canvas.drawCircle(bx, by, br, badge)
                if (marker.status == PointStatus.FAILURE) {
                    canvas.drawLine(bx, by - br * 0.55f, bx, by + br * 0.15f, badgeMarkPaint)
                    canvas.drawPoint(bx, by + br * 0.5f, badgeMarkPaint)
                }
            }
        }

        // 3c. The point being dragged: a dashed ring where it was, a line, and the point where it would land.
        drag?.let { d ->
            val from = transformPoint(d.fromX, d.fromY, currentMatrix).copyOf()
            val to = transformPoint(d.x, d.y, currentMatrix)
            dragLinePaint.pathEffect = DashPathEffect(floatArrayOf(8f * density, 6f * density), 0f)
            canvas.drawLine(from[0], from[1], to[0], to[1], dragLinePaint)
            canvas.drawCircle(from[0], from[1], radius * 1.2f, dragLinePaint)
            val ghost = radius * 1.4f
            canvas.drawCircle(to[0], to[1], ghost, dragRingPaint)
            canvas.drawCircle(to[0], to[1], ghost, if (d.blocked) dragBlockedPaint else dragGhostPaint)
            val arm = ghost * 1.9f
            canvas.drawLine(to[0] - arm, to[1], to[0] + arm, to[1], dragLinePaint)
            canvas.drawLine(to[0], to[1] - arm, to[0], to[1] + arm, dragLinePaint)
        }

        // 4. Рисуем маркеры заметок (Синие)
        for (marker in noteMarkers) {
            val t = transformPoint(marker.x, marker.y, currentMatrix)
            canvas.drawCircle(t[0], t[1], radius, strokePaint)
            canvas.drawCircle(t[0], t[1], radius, notePaint)
        }

        // 5. Линия калибровки
        if (calibrationLinePoints.isNotEmpty()) {
            val transformedPoints = calibrationLinePoints.map {
                val t = transformPoint(it.x, it.y, currentMatrix)
                PointF(t[0], t[1])
            }

            transformedPoints.forEach { p ->
                canvas.drawCircle(p.x, p.y, radius + 5f, calibrationPaint)
            }

            if (transformedPoints.size == 2) {
                canvas.drawLine(transformedPoints[0].x, transformedPoints[0].y, transformedPoints[1].x, transformedPoints[1].y, calibrationPaint)
            }
        }

        // 5a. The points of a comparison, each with its change written on it
        for (m in changeMarkers) {
            val t = transformPoint(m.x, m.y, currentMatrix)
            val r = 13f * density
            changeDotPaint.color = m.colour
            canvas.drawCircle(t[0], t[1], r, changeDotPaint)
            canvas.drawCircle(t[0], t[1], r, changeRingPaint)
            canvas.drawText(m.label, t[0], t[1] - (changeTextPaint.ascent() + changeTextPaint.descent()) / 2f, changeTextPaint)
        }

        // 5a'''. Reconfigure: the cells that get better and worse (estimated, dashed) and the move of the AP
        if (reconfigCellPx > 0f) {
            val half = reconfigCellPx / 2f
            for ((cells, paint) in listOf(improvedCells to improvedPaint, regressedCells to regressedPaint)) for (c in cells) {
                val a = transformPoint(c.x - half, c.y - half, currentMatrix)
                val b = transformPoint(c.x + half, c.y + half, currentMatrix)
                canvas.drawRect(a[0], a[1], b[0], b[1], paint)
                canvas.drawRect(a[0], a[1], b[0], b[1], estimateOutline)
            }
        }
        moveFrom?.let { from -> homeBest?.let { to ->
            val a = transformPoint(from.x, from.y, currentMatrix)
            val b = transformPoint(to.x, to.y, currentMatrix)
            canvas.drawLine(a[0], a[1], b[0], b[1], moveArrow)
        } }

        // 5a''''. Which AP is the strongest at each measured point (reconfigure)
        for (m in dominantMarks) {
            val t = transformPoint(m.at.x, m.at.y, currentMatrix)
            val r = 9f * density
            dominantFill.color = m.color
            canvas.drawCircle(t[0], t[1], r, dominantFill)
            canvas.drawCircle(t[0], t[1], r, dominantRing)
            canvas.drawText(m.letter, t[0], t[1] - (dominantText.ascent() + dominantText.descent()) / 2f, dominantText)
        }

        // 5a''. Foreign radios: the strongest one at each point, coloured by its level
        for (r in rogueSpots) {
            val t = transformPoint(r.x, r.y, currentMatrix)
            val radius = 13f * density
            rogueFill.color = SurveyGuide.rssiColor(r.bestDbm)
            canvas.drawCircle(t[0], t[1], radius, rogueFill)
            canvas.drawCircle(t[0], t[1], radius, rogueRing)
            // A foreign radio with the name of YOUR network (usually an AP of yours that was never placed): a second, red ring.
            if (r.kind == RogueAps.Kind.SAME_NETWORK_UNPLACED) canvas.drawCircle(t[0], t[1], radius + 4f * density, rogueOwnRing)
            canvas.drawText(r.bestDbm.toString(), t[0], t[1] - (rogueText.ascent() + rogueText.descent()) / 2f, rogueText)
        }

        // 5a'. The APs the user placed: a rounded badge «AP» (dark for the router) with its name below
        for (ap in apDots) {
            val t = transformPoint(ap.at.x, ap.at.y, currentMatrix)
            val r = 15f * density
            apFill.color = if (ap.moving) Color.rgb(230, 120, 0) else if (ap.router) Color.rgb(20, 30, 60) else Color.rgb(25, 90, 200)
            canvas.drawRoundRect(t[0] - r, t[1] - r, t[0] + r, t[1] + r, 5f * density, 5f * density, apFill)
            canvas.drawRoundRect(t[0] - r, t[1] - r, t[0] + r, t[1] + r, 5f * density, 5f * density, apRing)
            canvas.drawText("AP", t[0], t[1] - (apText.ascent() + apText.descent()) / 2f, apText)
            canvas.drawText(ap.name, t[0], t[1] + r + 12f * density, apName)
        }

        // 5b. Home mode: the best spot of the zone, a star
        homeBest?.let { point ->
            val t = transformPoint(point.x, point.y, currentMatrix)
            val star = HOME_BEST_RADIUS_DP * density
            val path = android.graphics.Path()
            for (i in 0 until 10) {
                val radius = if (i % 2 == 0) star else star * 0.45f
                val angle = Math.PI / 5.0 * i - Math.PI / 2.0
                val px = t[0] + (radius * Math.cos(angle)).toFloat()
                val py = t[1] + (radius * Math.sin(angle)).toFloat()
                if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
            path.close()
            canvas.drawPath(path, homeBestHaloPaint)
            canvas.drawPath(path, homeBestPaint)
            // «AP» on a white disc in the middle: readable over any plan.
            canvas.drawCircle(t[0], t[1], star * 0.42f, homeBestHaloFill)
            canvas.drawText("AP", t[0], t[1] - (homeBestText.ascent() + homeBestText.descent()) / 2f, homeBestText)
        }

        // 6. Next suggested point: ring with a cross (dashed when computed, solid when moved by hand)
        suggestion?.let { point ->
            val t = transformPoint(point.x, point.y, currentMatrix)
            val ring = SUGGESTION_RADIUS_DP * density
            val arm = ring * 0.55f
            canvas.drawCircle(t[0], t[1], ring, suggestionHaloPaint)
            canvas.drawCircle(t[0], t[1], ring, suggestionPaint)
            canvas.drawLine(t[0] - arm, t[1], t[0] + arm, t[1], suggestionCrossPaint)
            canvas.drawLine(t[0], t[1] - arm, t[0], t[1] + arm, suggestionCrossPaint)
        }
    }

    /**
     * Grid lines in floor-plan pixels through the PhotoView matrix. When zoomed out so far that
     * cells would be closer than [MIN_GRID_SPACING_DP], only every n-th line is drawn.
     */
    private fun drawGuideGrid(canvas: Canvas, grid: GuideGrid, matrix: Matrix) {
        val origin = transformPoint(0f, 0f, matrix)
        val step = transformPoint(grid.cellPx, 0f, matrix, reusableSecond)
        val onScreen = kotlin.math.hypot(step[0] - origin[0], step[1] - origin[1])
        if (!(onScreen > 0f)) return
        val stride = kotlin.math.ceil(MIN_GRID_SPACING_DP * density / onScreen).toInt().coerceAtLeast(1)
        val width = grid.mapWidth.toFloat()
        val height = grid.mapHeight.toFloat()
        var x = 0f
        var column = 0
        while (x <= width) {
            if (column % stride == 0) drawSourceLine(canvas, x, 0f, x, height, matrix)
            column++
            x = column * grid.cellPx
        }
        var y = 0f
        var row = 0
        while (y <= height) {
            if (row % stride == 0) drawSourceLine(canvas, 0f, y, width, y, matrix)
            row++
            y = row * grid.cellPx
        }
    }

    private fun drawSourceLine(canvas: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, matrix: Matrix) {
        val a = transformPoint(x0, y0, matrix)
        val b = transformPoint(x1, y1, matrix, reusableSecond)
        canvas.drawLine(a[0], a[1], b[0], b[1], gridPaint)
    }

    // Helper: Рисует линию по списку точек
    private fun drawPath(canvas: Canvas, points: List<PointF>, paint: Paint, matrix: Matrix) {
        if (points.size < 2) return

        // Reused across frames (mejora 18): no Path or array allocated per point while drawing.
        val path = reusablePath.apply { rewind() }
        val start = transformPoint(points[0].x, points[0].y, matrix)
        path.moveTo(start[0], start[1])

        for (i in 1 until points.size) {
            val p = transformPoint(points[i].x, points[i].y, matrix)
            path.lineTo(p[0], p[1])
        }
        canvas.drawPath(path, paint)
    }

    // Helper: Рисует просто точки (узлы)
    private fun drawPointsFromList(canvas: Canvas, points: List<PointF>, paint: Paint, matrix: Matrix, r: Float) {
        points.forEach { p ->
            val t = transformPoint(p.x, p.y, matrix)
            canvas.drawCircle(t[0], t[1], r, paint)
        }
    }

    private val reusablePath = Path()
    private val reusablePoint = FloatArray(2)
    private val reusableSecond = FloatArray(2)

    /** Writes into [out] (reused): read it before the next call with the same array. */
    private fun transformPoint(x: Float, y: Float, matrix: Matrix, out: FloatArray = reusablePoint): FloatArray {
        val mapper = coordinateMapper
        if (mapper != null) mapper.sourceToDrawableInto(x, y, out) else { out[0] = x; out[1] = y }
        matrix.mapPoints(out)
        return out
    }

    private companion object {
        /** One background thread draws coverage layers, newest request wins ([LatestOnly]). */
        private val coverageExecutor: java.util.concurrent.ExecutorService =
            java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "coverage-layer").apply { isDaemon = true } }

        const val MAX_COVERAGE_SIDE = 1_024
        const val SUGGESTION_RADIUS_DP = 18f
        const val HOME_BEST_RADIUS_DP = 22f
        /** Translucent, so the plan stays readable under the zone. */
        val HOME_ZONE_COLOR = Color.argb(70, 27, 110, 32)
        val HOME_AREA_COLOR = Color.argb(34, 90, 90, 90)
        val HOME_LIMIT_COLOR = Color.rgb(230, 81, 0)
        val HOME_BEST_COLOR = Color.rgb(27, 110, 32)
        val SUGGESTION_COLOR = Color.rgb(21, 101, 192)
        const val MIN_GRID_SPACING_DP = 12f
        val GRID_COLOR = Color.argb(120, 40, 40, 40)
    }
}
