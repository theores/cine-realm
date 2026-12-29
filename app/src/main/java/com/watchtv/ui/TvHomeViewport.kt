package com.watchtv.ui

import android.content.Context
import android.graphics.*
import android.graphics.drawable.Drawable
import com.watchtv.hasTelevisionFeature
import android.text.TextPaint
import android.text.TextUtils
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.*
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import coil.request.Disposable
import com.watchtv.AppState
import com.watchtv.data.Movie
import com.watchtv.data.Shelf
import com.watchtv.data.PosterRepository
import com.watchtv.data.PosterSize
import kotlin.math.*

@Composable
internal fun useCompactTvRenderer(): Boolean {
    val context = LocalContext.current
    val manager = remember(context) { context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager }
    var exploring by remember { mutableStateOf(manager.isTouchExplorationEnabled) }
    DisposableEffect(manager) {
        val listener = AccessibilityManager.TouchExplorationStateChangeListener { exploring = it }
        manager.addTouchExplorationStateChangeListener(listener)
        onDispose { manager.removeTouchExplorationStateChangeListener(listener) }
    }
    val television = remember(context) { context.packageManager.hasTelevisionFeature() }
    return !exploring && television && LocalLimitedRendering.current
}

internal val LocalLimitedRendering = staticCompositionLocalOf { false }

@Composable
internal fun compactHome(state: AppState, wide: Boolean) =
    wide && LocalTvMode.current && state.homeError == null &&
        (state.home.banners.isNotEmpty() || state.home.shelves.firstOrNull()?.movies?.isNotEmpty() == true) &&
        useCompactTvRenderer()

// Row -1 is the action bar, 0 is the carousel, 1..n are shelves.
@Composable
internal fun TvHomeViewport(banners: List<Movie>, shelves: List<Shelf>, saved: Set<String>,
    detail: (Movie) -> Unit, category: (String) -> Unit, play: (Movie) -> Unit, favorite: (Movie) -> Unit) {
    val context = LocalContext.current
    val site = LocalPosterSite.current
    val position = rememberSaveable(site) { intArrayOf(0, 0, 0) }
    val deck = remember(context, site) { TvDeck(context, site, position) }
    val active = LocalPageActive.current
    val startup = LocalStartupHeroFocus.current
    val host = LocalView.current
    val entry = remember { FocusRequester() }
    val preferred = LocalPreferredContentFocus.current
    val restore = LocalTvCardReturnFocus.current
    val menu = LocalMenuFocus.current
    val effects = LocalInteractionEffects.current
    val inset = with(LocalDensity.current) { LocalRailSpace.current.toPx() }
    var label by remember { mutableStateOf("") }
    LifecycleResumeEffect(deck, active) {
        deck.running = active
        onPauseOrDispose { deck.running = false }
    }
    PageReselectEffect { deck.top() }
    LaunchedEffect(startup != null, active) {
        if (active && startup != null) {
            if (host.isInTouchMode) host.requestFocusFromTouch()
            withFrameNanos { }
            if (entry.requestFocus()) startup()
        }
    }
    DisposableEffect(deck) { onDispose { deck.release() } }
    AndroidView(factory = { deck }, modifier = Modifier.fillMaxSize()
        .brandBackdrop(true, false) { deck.showShelfBackground }
        .then(rememberPageFocus("tv-home"))
        .then(if (preferred == null) Modifier else Modifier.focusRequester(preferred))
        .then(if (restore == null) Modifier else Modifier.focusRequester(restore))
        .focusRequester(entry).onFocusChanged { deck.highlight = it.hasFocus }
        .onPreviewKeyEvent { event ->
            val key = event.nativeKeyEvent
            if (!active) false else if (key.action == KeyEvent.ACTION_DOWN) {
                if (key.keyCode == KeyEvent.KEYCODE_DPAD_LEFT && deck.atStart && menu != null) {
                    menu(); true
                } else deck.key(key.keyCode, key.repeatCount)
            } else false
        }.semantics { contentDescription = label; onClick { deck.select(); true } }.focusable(),
        update = {
            it.detail = detail; it.category = category; it.play = play; it.favorite = favorite
            it.describe = { text -> label = text }
            it.effects = effects
            it.bind(banners, shelves, saved, inset)
        })
}

internal class TvDeck(context: Context, val site: String, val position: IntArray) : View(context) {
    var detail: (Movie) -> Unit = {}
    var play: (Movie) -> Unit = {}
    var favorite: (Movie) -> Unit = {}
    var category: (String) -> Unit = {}
    var describe: (String) -> Unit = {}
    var effects = true
    private var banners = emptyList<Movie>()
    private var source = emptyList<Shelf>()
    private var shelves = emptyList<Shelf>()
    private var saved = emptySet<String>()
    private var row: Int get() = position[0]; set(v) { position[0] = v }
    private var column: Int get() = position[1]; set(v) { position[1] = v }
    private var hero: Int get() = position[2]; set(v) { position[2] = v }
    private val shelf get() = shelves.getOrNull(row - 1)
    private val movie get() = banners[hero]
    private val more get() = shelf?.let { column == it.movies.size } == true
    var showShelfBackground by mutableStateOf(position[0] > 0)
        private set
    private var previousCard = 0
    private fun cardIndex() = if (more) previousCard.coerceIn(0,shelf!!.movies.lastIndex) else column
    val atStart get() = column == 0
    private var inset = 0f
    private var unit = 1f
    private var originX = 0f
    private var edgeX = 0f
    private var edgeY = 0f
    private val stripWidth get() = edgeX - originX - 28f
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val path = Path()
    private fun scrim(h: Float) = LinearGradient(0f,h*.4f,0f,h,
        intArrayOf(0,0x48000000,0xec000000.toInt()),floatArrayOf(0f,.5f,1f), Shader.TileMode.CLAMP)
    private val wideScrim = scrim(160f)
    private val tallScrim = scrim(352f)
    private val cropMatrix = Matrix()
    private val shade = Bitmap.createBitmap(320,180,Bitmap.Config.ARGB_8888).also {
        val c = Canvas(it)
        val p = Paint()
        p.shader = LinearGradient(0f,0f,320f,0f,
            intArrayOf(0xff080b13.toInt(),0xc5080b13.toInt(),0x35080b13,0x16080b13.toInt()),
            floatArrayOf(0f,.24f,.73f,1f), Shader.TileMode.CLAMP)
        c.drawPaint(p)
        p.shader = LinearGradient(0f,0f,0f,180f,
            intArrayOf(0x57000000,0,0x44000000,0xff080b12.toInt()),floatArrayOf(0f,.2f,.56f,1f),Shader.TileMode.CLAMP)
        c.drawPaint(p)
    }
    private val bounds = RectF()
    private val auto = object : Runnable {
        override fun run() {
            if (!running || highlight || row != 0 || banners.size < 2) return
            hero = (hero + 1) % banners.size
            column = hero
            changed()
        }
    }
    private val showBackdrop = Runnable { if (running && row <= 0 && banners.isNotEmpty()) loadBackdrop() }
    var running = false
        set(value) {
            if (value && !field) {
                art.entries.removeAll { it.value.failed }
                retried.clear()
                pendingRetry.clear()
            }
            field = value
            if (value) changed() else { removeCallbacks(auto); removeCallbacks(showBackdrop) }
        }
    var highlight = false
        set(value) { if (value != field) { field = value; changed() } }

    fun bind(items: List<Movie>, groups: List<Shelf>, favorites: Set<String>, pad: Float) {
        if (items === banners && groups === source && favorites === saved && pad == inset) return
        banners = items
        source = groups
        shelves = groups.filter { it.movies.isNotEmpty() }
        saved = favorites
        inset = pad
        row = row.coerceIn(-1, shelves.size)
        hero = hero.coerceIn(banners.indices)
        column = if (row == 0) hero else column.coerceIn(0, last())
        geometry()
        changed()
    }

    private fun last() = when (row) {
        -1 -> 1
        0 -> banners.lastIndex
        else -> shelf!!.movies.lastIndex + if (shelf!!.isCategory) 1 else 0
    }

    fun top() { row = 0; hero = 0; column = 0; changed() }

    fun select() {
        if (banners.isEmpty()) return
        when {
            row == -1 -> if (column == 0) play(movie) else favorite(movie)
            row == 0 -> detail(movie)
            more -> category(shelf!!.categoryId)
            else -> detail(shelf!!.movies[column])
        }
    }

    fun key(code: Int, repeat: Int): Boolean {
        if (banners.isEmpty()) return false
        val oldRow = row
        val oldColumn = column
        when (code) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                if (repeat == 0) select()
                return true
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> column = if (more) cardIndex() else max(0, column - 1)
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (!more) previousCard = column
                column = min(last(), column + 1)
            }
            KeyEvent.KEYCODE_DPAD_UP -> {
                if (row == -1) { top(); return true }
                if (row > 0 && !more && shelf!!.isCategory &&
                    (column == shelf!!.movies.lastIndex || (column+1)*263+239-offsetFor(column,row) > stripWidth)) {
                    previousCard = column
                    column = last()
                } else { column = cardIndex(); row-- }
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (more) column = cardIndex() else if (row < shelves.size) row++
            }
            else -> return false
        }
        if (row != oldRow) column = when {
            row == -1 -> 0
            row == 0 -> hero
            else -> min(column, shelf!!.movies.lastIndex)
        }
        if (row == 0) hero = column
        if (row != oldRow || column != oldColumn) {
            if (effects && repeat == 0 && row == oldRow && !more && oldColumn <= (shelf?.movies?.lastIndex ?: Int.MAX_VALUE)) {
                from = offsetFor(oldColumn, row) - offsetFor(column, row)
                moveStart = android.os.SystemClock.uptimeMillis()
            } else from = 0f
            changed()
        }
        return true
    }

    private fun changed() {
        if (banners.isEmpty()) return
        showShelfBackground = row > 0
        describe(when {
            row == -1 -> if (column == 0) "立即播放" else if (movie.id in saved) "取消收藏" else "收藏"
            row == 0 -> movie.name
            more -> "查看全部" + shelf!!.title
            else -> shelf!!.movies[column].name
        })
        removeCallbacks(auto)
        removeCallbacks(showBackdrop)
        val target = usablePosterUrl(movie.backdrop).ifEmpty { usablePosterUrl(movie.picture) }
        val changing = target != desiredBackdrop
        if (changing) {
            desiredBackdrop = target
            backdrop = null
            backdropKey = null
        }
        if (running && row <= 0) {
            if (changing && highlight) postDelayed(showBackdrop, 120)
            else if (changing || backdrop == null) loadBackdrop()
            if (row == 0 && !highlight) postDelayed(auto, 6000)
        }
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) { geometry() }
    private fun geometry() {
        if (width <= 0 || height <= 0) return
        unit = min(width / 1600f, height / 900f)
        originX = inset / unit + 36f
        edgeX = width / unit
        edgeY = height / unit
        bounds.set(0f,0f,edgeX,edgeY)
    }

    private class Art(var image: Drawable? = null, var task: Disposable? = null) {
        var failed = false
        var shader: BitmapShader? = null
    }
    private val art = linkedMapOf<Pair<String,PosterSize>, Art>()
    private val pendingRetry = mutableSetOf<Pair<String,PosterSize>>()
    private val retried = mutableSetOf<Pair<String,PosterSize>>()
    private val visible = mutableSetOf<Pair<String,PosterSize>>()
    private var backdrop: Drawable? = null
    private var desiredBackdrop = ""
    private val retryImages = Runnable {
        if (running) {
            art.entries.removeAll { it.value.failed && it.key in pendingRetry }
            pendingRetry.clear()
            if (row <= 0) loadBackdrop() else invalidate()
        }
    }
    private var backdropKey: Pair<String,PosterSize>? = null
    private fun loadBackdrop() {
        val url = usablePosterUrl(movie.backdrop).ifEmpty { usablePosterUrl(movie.picture) }
        backdropKey = url to PosterSize.BACKDROP
        if (url.isEmpty()) backdrop = null else request(backdropKey!!).image?.let { backdrop = it }
        invalidate()
    }
    private fun request(key: Pair<String, PosterSize>): Art {
        art[key]?.let { return it }
        val entry = Art()
        art[key] = entry
        fun fetch(url: String, retry: Boolean) {
            val builder = PosterRepository.request(context, url, key.second, cacheUrl = key.first).newBuilder()
            entry.task = PosterRepository.get(context).enqueue(builder.listener(
                onSuccess = { _, result ->
                    if (art[key] === entry) {
                        entry.image = result.drawable
                        if (key == backdropKey) backdrop = result.drawable
                        postInvalidateOnAnimation()
                    }
                },
                onError = { _, result ->
                    val alt = if (!retry && result.throwable is java.io.IOException) siteArtwork(site, url) else null
                    if (alt != null) fetch(alt, true)
                    else if (art[key] === entry) {
                        entry.failed = true
                        if (key == backdropKey) backdrop = null
                        if (!retried.contains(key)) {
                            retried.add(key)
                            if (pendingRetry.isEmpty()) postDelayed(retryImages, 3500)
                            pendingRetry.add(key)
                        }
                        invalidate()
                    }
                }).build())
        }
        fetch(key.first, false)
        return entry
    }
    fun release() {
        running = false
        removeCallbacks(retryImages)
        art.values.forEach { it.task?.dispose() }
        art.clear()
        backdrop = null
    }

    private fun Canvas.photo(d: Drawable?, x: Float, y: Float, w: Float, h: Float, radius: Float) {
        if (d == null || d.intrinsicWidth <= 0 || d.intrinsicHeight <= 0) {
            paint.color = 0xff192335.toInt()
            drawRoundRect(x, y, x+w, y+h, radius, radius, paint)
            return
        }
        save()
        if (radius > 0) {
            path.rewind()
            path.addRoundRect(x, y, x+w, y+h, radius, radius, Path.Direction.CW)
            clipPath(path)
        }
        val scale = max(w/d.intrinsicWidth, h/d.intrinsicHeight)
        val dw = d.intrinsicWidth * scale
        val dh = d.intrinsicHeight * scale
        translate(x+(w-dw)/2, y+(h-dh)/2)
        d.setBounds(0,0,dw.roundToInt(),dh.roundToInt())
        d.draw(this)
        restore()
    }

    private fun Canvas.label(value: String, x: Float, y: Float, size: Float, room: Float,
                             color: Int = Color.WHITE, bold: Boolean = false) {
        if (value.isEmpty() || room <= 0) return
        text.textSize = size
        text.color = color
        text.isFakeBoldText = bold
        val line = TextUtils.ellipsize(value, text, room, TextUtils.TruncateAt.END)
        drawText(line, 0, line.length, x, y, text)
    }

    private fun Canvas.ring(x: Float, y: Float, w: Float, h: Float, r: Float) {
        paint.style = Paint.Style.STROKE
        paint.color = 0xff79ccff.toInt()
        paint.strokeWidth = 4f
        drawRoundRect(x-3,y-3,x+w+3,y+h+3,r+3,r+3,paint)
        paint.style = Paint.Style.FILL
    }
    private var from = 0f
    private var moveStart = 0L
    private fun offsetFor(index: Int, line: Int): Float {
        if (line < 0) return 0f
        val stride = if (line == 0) 304f else 263f
        val count = if (line == 0) banners.size else shelves[line-1].movies.size
        return ((index+.5f)*stride-stripWidth/2).coerceIn(0f, max(0f,count*stride-stripWidth-20))
    }
    private val muted = 0xffcbd2de.toInt()
    private val blue = 0xff72caff.toInt()
    private fun Canvas.hero() {
        photo(backdrop ?: art[desiredBackdrop to PosterSize.WIDE_CARD]?.image,0f,0f,edgeX,edgeY,0f)
        paint.alpha = 255
        paint.isFilterBitmap = true
        drawBitmap(shade,null,bounds,paint)
        val x = originX+14
        val y = edgeY-900f
        val room = (edgeX-x)*.73f
        val m = movie
        val badge = m.cardBadge
        if (badge.isNotBlank()) {
            paint.color = 0xffffb326.toInt()
            text.textSize = 21f
            val w = (text.measureText(badge)+34f).coerceAtMost(320f)
            drawRoundRect(x,y+122,x+w,y+160,12f,12f,paint)
            label(badge,x+14,y+149,21f,w-23,Color.BLACK,true)
        }
        label(m.name,x,y+250,62f,room,bold=true)
        val score = m.score.takeIf { it.isNotBlank() }
        if (score != null) label(score+"分",x,y+315,27f,100f,0xffffcf53.toInt(),true)
        label(listOf(m.year,m.area,m.category).filter(String::isNotBlank).joinToString("   "),x+if(score==null) 0f else 105f,y+315,26f,room-105)
        val intro = m.description.ifBlank { m.subTitle }.take(300).replace('\n',' ')
        text.textSize = 24f
        val split = text.breakText(intro,true,room,null)
        label(intro.take(split),x,y+382,24f,room,muted)
        label(intro.drop(split),x,y+419,24f,room,muted)
        label(listOfNotNull(m.director.takeIf(String::isNotBlank)?.let {"导演："+it},m.actor.takeIf(String::isNotBlank)?.let {"主演："+it}).joinToString("  ·  "),x,y+477,21f,room,muted)
        for (i in 0..1) {
            val bx = x+i*224
            val by = y+536
            val selected = highlight && row == -1 && column == i
            paint.color = if (selected) Color.WHITE else if (i == 0) 0xff208ef1.toInt() else 0xe3222836.toInt()
            drawRoundRect(bx,by,bx+202,by+68,34f,34f,paint)
            label(if (i==0) "▶  立即播放" else if (m.id in saved) "♥  已收藏" else "♡  收藏",
                bx+if(i==0) 23 else 39,by+44,26f,168f,if(selected) Color.BLACK else Color.WHITE,true)
        }
        strip(0,banners,edgeY-188)
    }

    private fun Canvas.strip(line: Int, items: List<Movie>, y: Float) {
        val banner = line == 0
        val w = if (banner) 284f else 239f
        val h = if (banner) 160f else 352f
        val stride = if (banner) 304f else 263f
        val index = if (banner) hero else if (line == row) cardIndex() else 0
        var offset = offsetFor(index,line)
        if ((banner && row == 0 || line == row) && from != 0f) {
            val t = ((android.os.SystemClock.uptimeMillis()-moveStart)/165f).coerceIn(0f,1f)
            offset += from * (1-t)*(1-t)*(1-t)
            if (t < 1) postInvalidateOnAnimation() else from = 0f
        }
        save()
        clipRect(originX-10,y-10,edgeX,y+h+10)
        for (i in max(0,(offset/stride).toInt())..min(items.lastIndex,ceil((offset+edgeX-originX)/stride).toInt())) {
            val x = originX+i*stride-offset
            if (x >= edgeX) break
            val m = items[i]
            val url = if (banner) usablePosterUrl(m.backdrop).ifBlank { usablePosterUrl(m.picture) }
                else usablePosterUrl(m.picture).ifBlank { usablePosterUrl(m.backdrop) }
            val key = url to if (banner) PosterSize.WIDE_CARD else PosterSize.CARD
            visible.add(key)
            val cover = if (url.isEmpty()) null else request(key)
            val bitmap = (cover?.image as? android.graphics.drawable.BitmapDrawable)?.bitmap
            save()
            translate(x,y)
            paint.alpha = 255
            paint.isFilterBitmap = true
            if (bitmap != null) {
                // Draw the center crop in a single rounded primitive, avoiding per-card stencil clips.
                val shader = cover.shader ?: BitmapShader(bitmap,Shader.TileMode.CLAMP,Shader.TileMode.CLAMP).also {
                    val scale = max(w/bitmap.width,h/bitmap.height)
                    cropMatrix.setScale(scale,scale)
                    cropMatrix.postTranslate((w-bitmap.width*scale)/2,(h-bitmap.height*scale)/2)
                    it.setLocalMatrix(cropMatrix)
                    cover.shader = it
                }
                paint.shader = shader
                drawRoundRect(0f,0f,w,h,13f,13f,paint)
            } else photo(cover?.image,0f,0f,w,h,13f)
            paint.shader = if (banner) wideScrim else tallScrim
            drawRoundRect(0f,0f,w,h,13f,13f,paint)
            paint.shader = null
            restore()
            if (highlight && line == row && i == column) ring(x,y,w,h,13f)
            label(m.name,x+14,y+h-if(banner) 16 else 48,if(banner) 22f else 25f,w-28,bold=true)
            if (!banner) {
                label(m.subTitle.ifBlank { m.category },x+14,y+h-16,20f,w-89,muted)
                label(m.year,x+w-64,y+h-16,20f,56f,muted)
                if (m.score.isNotBlank()) {
                    paint.color = 0xffffc235.toInt()
                    drawRoundRect(x+w-64,y+12,x+w-10,y+46,9f,9f,paint)
                    label(m.score,x+w-56,y+37,21f,45f,Color.BLACK,true)
                }
                val badge = m.cardBadge
                if (badge.isNotBlank()) {
                    text.textSize = 19f
                    val bw = min(w-92,text.measureText(badge)+23)
                    paint.color = 0xce090b11.toInt()
                    drawRoundRect(x+10,y+12,x+10+bw,y+46,9f,9f,paint)
                    label(badge,x+19,y+36,19f,bw-15)
                }
            }
        }
        restore()
    }

    private var touchX = 0f
    private var touchY = 0f
    override fun performClick(): Boolean {
        super.performClick()
        select()
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (banners.isEmpty()) return false
        val x = event.x / unit
        val y = event.y / unit
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            touchX = x; touchY = y
            return x >= originX-24
        }
        if (event.actionMasked != MotionEvent.ACTION_UP) return true
        val dx = x-touchX
        val dy = y-touchY
        if (max(abs(dx),abs(dy)) > 46f) {
            return key(if (abs(dx)>abs(dy)) {
                if (dx<0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
            } else if (dy<0) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP,0)
        }
        if (row <= 0) {
            val bx = x-originX-14
            when {
                y >= edgeY-188 -> {
                    val index = floor((x-originX+offsetFor(hero,0))/304).toInt()
                    banners.getOrNull(index)?.let(detail)
                }
                y in edgeY-364..edgeY-296 && bx in 0f..202f -> play(movie)
                y in edgeY-364..edgeY-296 && bx in 224f..426f -> favorite(movie)
                else -> if (row == 0) performClick() else detail(movie)
            }
        } else {
            val line = min(row-1,max(0,shelves.size-2)) + (y/437).toInt()
            val group = shelves.getOrNull(line) ?: return true
            if (y%437 < 90) {
                if (group.isCategory && x > edgeX-200) category(group.categoryId)
            } else {
                val offset = if (line+1 == row) offsetFor(cardIndex(),row) else 0f
                group.movies.getOrNull(floor((x-originX+offset)/263).toInt())?.let(detail)
            }
        }
        return true
    }

    override fun onDraw(canvas: Canvas) {
        if (banners.isEmpty()) return
        canvas.save()
        canvas.scale(unit,unit)
        visible.clear()
        if (row <= 0) {
            backdropKey?.let { visible.add(it) }
            canvas.hero()
        } else {
            val start = min(row-1,max(0,shelves.size-2))
            for (j in start..min(start+1,shelves.lastIndex)) {
                val group = shelves[j]
                val y = 64f+437*(j-start)
                canvas.label(group.title,originX,y,31f,stripWidth-180,bold=true)
                if (group.isCategory) {
                    if (highlight && row == j+1 && more) canvas.ring(edgeX-190,y-32,151f,44f,20f)
                    canvas.label("查看全部  ›",edgeX-170,y,23f,136f,blue)
                }
                canvas.strip(j+1,group.movies,y+28)
            }
        }
        canvas.restore()
        if (row > 0) { backdrop = null; backdropKey = null }
        retried.retainAll(visible)
        val iterator = art.iterator()
        while (iterator.hasNext()) {
            val e = iterator.next()
            if (e.key !in visible) { iterator.remove(); e.value.task?.dispose() }
        }
    }
}
