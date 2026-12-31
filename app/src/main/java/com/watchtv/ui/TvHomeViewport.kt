package com.watchtv.ui

import android.content.Context
import android.os.SystemClock
import android.graphics.*
import android.graphics.drawable.Drawable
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
    // Use the same TV classification as navigation, including non-touch boxes.
    // Don't replace a focused home view during a key repeat.
    val limited = LocalLimitedRendering.current || LocalReduceEffects.current
    val useLightHome = remember(LocalPosterSite.current, LocalTvMode.current) { limited }
    return !exploring && LocalTvMode.current && useLightHome
}

internal val LocalLimitedRendering = staticCompositionLocalOf { false }
internal val LocalCompactHome = staticCompositionLocalOf { false }

@Composable
internal fun compactHome(state: AppState, wide: Boolean) =
    wide && LocalTvMode.current && state.homeError == null &&
        (state.home.banners.isNotEmpty() || state.home.shelves.firstOrNull()?.movies?.isNotEmpty() == true) &&
        LocalCompactHome.current

// Row -1 is the action bar, 0 is the carousel, 1..n are shelves.
@Composable
internal fun TvHomeViewport(visit: Int, banners: List<Movie>, shelves: List<Shelf>, saved: Set<String>,
    detail: (Movie) -> Unit, category: (String) -> Unit, play: (Movie) -> Unit, favorite: (Movie) -> Unit) {
    val context = LocalContext.current
    val site = LocalPosterSite.current
    val position = rememberSaveable(site, key = "home-cursor") { intArrayOf(0, 0, 0) }
    val recent = LocalRecentPosters.current
    val deck = remember(context, site, recent) { TvDeck(context, site, position, recent) }
    val currentVisit = remember(deck) { intArrayOf(visit) }
    val active = LocalPageActive.current
    val startup = LocalStartupHeroFocus.current
    val host = LocalView.current
    val entry = remember { FocusRequester() }
    val preferred = LocalPreferredContentFocus.current
    val restore = LocalTvCardReturnFocus.current
    val menu = LocalMenuFocus.current
    val effects = LocalInteractionEffects.current
    val inset = with(LocalDensity.current) { LocalRailSpace.current.toPx() }
    val label = remember { mutableStateOf("") }
    val reduce = LocalReduceEffects.current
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
        .then(remember(deck) { Modifier.brandBackdrop(true, false) { deck.showShelfBackground } })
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
        }.semantics { contentDescription = label.value; onClick { deck.select(); true } }.focusable(),
        update = {
            it.detail = detail; it.category = category; it.play = play; it.favorite = favorite
            it.describe = { text -> label.value = text }
            it.reduce = reduce
            it.effects = effects
            it.bind(banners, shelves, saved, inset)
            if (active && currentVisit[0] != visit) {
                currentVisit[0] = visit
                it.top(resetHero = false)
            }
        })
}

// One motion per axis. A repeated key retargets the current frame instead of
// queuing another scroll or jumping to the previous animation's endpoint.
internal class DeckMotion {
    private var start = 0f
    private var target = 0f
    private var began = 0L
    private var duration = 0L
    fun snap(value: Float) { target = value; duration = 0L }
    fun move(value: Float, now: Long, ms: Long) {
        if (ms <= 0) { snap(value); return }
        if (target == value) return
        start = sample(now)
        target = value
        began = now
        duration = ms
    }
    fun sample(now: Long): Float {
        if (!moving(now)) return target
        val remaining = 1f - (now - began).coerceAtLeast(0L).toFloat() / duration
        return target + (start - target) * remaining * remaining
    }
    fun moving(now: Long) = duration > 0 && now - began < duration
}

internal class TvDeck(context: Context, val site: String, val position: IntArray,
    private val recent: RecentPosters? = null) : View(context) {
    var detail: (Movie) -> Unit = {}
    var play: (Movie) -> Unit = {}
    var favorite: (Movie) -> Unit = {}
    var category: (String) -> Unit = {}
    var describe: (String) -> Unit = {}
    var effects = true
    var reduce = false
    private val vertical = DeckMotion()
    private val horizontal = DeckMotion()
    private val cursor = DeckMotion()
    private val zoom = DeckMotion()
    private var zoomRow = -1
    private var zoomColumn = -1
    private var frameTime = 0L
    private var shelfOffsets = FloatArray(0)
    private var shelfTitleWidths = FloatArray(0)
    private var travel = 0
    private val shelfStart get() = if (row <= 0) -edgeY else 437f * min(row - 1, max(0, shelves.size - 2))
    private fun resetMotion() {
        vertical.snap(shelfStart)
        val index = if (row < 0) hero else cardIndex()
        horizontal.snap(offsetFor(index, max(0, row)))
        cursor.snap(index.toFloat())
    }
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
    private val shade by lazy(LazyThreadSafetyMode.NONE) { Bitmap.createBitmap(320,180,Bitmap.Config.ARGB_8888).also {
        val c = Canvas(it)
        val p = Paint()
        p.shader = LinearGradient(0f,0f,320f,0f,
            intArrayOf(0xff080b13.toInt(),0xd5080b13.toInt(),0x49080b13,0x16080b13.toInt()),
            floatArrayOf(0f,.24f,.73f,1f), Shader.TileMode.CLAMP)
        c.drawPaint(p)
        p.shader = LinearGradient(0f,0f,0f,180f,
            intArrayOf(0x57000000,0,0x44000000,0xff080b12.toInt()),floatArrayOf(0f,.2f,.56f,1f),Shader.TileMode.CLAMP)
        c.drawPaint(p)
    } }
    private val bounds = RectF()
    private val auto = object : Runnable {
        override fun run() {
            if (!running || highlight || row != 0 || banners.size < 2) return
            hero = (hero + 1) % banners.size
            column = hero
            resetMotion()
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
        val changedFeed = banners !== items || source !== groups || inset != pad
        banners = items
        source = groups
        shelves = groups.filter { it.movies.isNotEmpty() }
        saved = favorites
        inset = pad
        row = row.coerceIn(-1, shelves.size)
        hero = hero.coerceIn(banners.indices)
        column = if (row == 0) hero else column.coerceIn(0, last())
        geometry()
        if (changedFeed) {
            shelfOffsets = FloatArray(shelves.size)
            text.textSize = 31f
            text.isFakeBoldText = true
            shelfTitleWidths = FloatArray(shelves.size) { text.measureText(shelves[it].title) }
            resetMotion()
        }
        changed()
    }

    private fun last() = when (row) {
        -1 -> 1
        0 -> banners.lastIndex
        else -> shelf!!.movies.lastIndex + if (shelf!!.isCategory) 1 else 0
    }

    fun top(resetHero: Boolean = true) {
        shelfOffsets.fill(0f)
        row = 0
        if (resetHero) hero = 0
        column = hero
        resetMotion()
        changed()
    }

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
            oldRow == 0 -> 0
            else -> min(column, shelf!!.movies.lastIndex)
        }
        if (row == 0) hero = column
        if (row != oldRow || column != oldColumn) {
            travel = if (row == oldRow && row >= 0 && !more) column.compareTo(oldColumn) else 0
            val now = android.os.SystemClock.uptimeMillis()
            val ms = when {
                !effects -> 0L
                repeat > 0 -> if (reduce) 76L else 100L
                reduce -> 115L
                else -> 165L
            }
            if (row != oldRow) {
                if (row == 0) shelfOffsets.fill(0f)
                else if (oldRow > 0) shelfOffsets[oldRow-1] = horizontal.sample(now)
                vertical.move(shelfStart, now, ms)
                val index = if (row < 0) hero else cardIndex()
                horizontal.snap(offsetFor(index, max(0, row)))
                cursor.snap(index.toFloat())
            } else if (row >= 0) {
                horizontal.move(offsetFor(cardIndex(),row), now, ms)
                cursor.move(cardIndex().toFloat(), now, ms)
            }
            changed()
        }
        return true
    }

    private fun changed() {
        if (banners.isEmpty()) return
        showShelfBackground = row > 0 || vertical.sample(android.os.SystemClock.uptimeMillis()) > -edgeY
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

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        tiles?.let { it.place(false); return }
        geometry()
        if (banners.isNotEmpty()) resetMotion()
    }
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
        if (key.second == PosterSize.CARD) firstRow[key.first]?.let {
            entry.image = it
            return entry
        }
        // Resolve already decoded covers before the first canvas frame.
        val cached = recent?.remove(key) ?: PosterRepository.get(context).memoryCache?.get(
            coil.memory.MemoryCache.Key("${key.first}@${key.second.name}")
        )?.bitmap
        if (cached != null && !cached.isRecycled) {
            entry.image = android.graphics.drawable.BitmapDrawable(resources, cached)
            return entry
        }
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
        art.forEach { (key, entry) -> recent?.retain(key, entry.image); entry.task?.dispose() }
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

    private data class Label(val value: String, val size: Float, val width: Float, val bold: Boolean)
    private val fitted = android.util.LruCache<Label, CharSequence>(160)
    private fun Canvas.label(value: String, x: Float, y: Float, size: Float, room: Float,
                             color: Int = Color.WHITE, bold: Boolean = false) {
        if (value.isEmpty() || room <= 0) return
        text.textSize = size
        text.color = color
        text.isFakeBoldText = bold
        val key = Label(value, size, room, bold)
        val line = fitted.get(key) ?: TextUtils.ellipsize(value, text, room, TextUtils.TruncateAt.END)
            .also { fitted.put(key, it) }
        drawText(line, 0, line.length, x, y, text)
    }

    private fun Canvas.ring(x: Float, y: Float, w: Float, h: Float, r: Float) {
        paint.style = Paint.Style.STROKE
        paint.color = 0xff9edaff.toInt()
        paint.strokeWidth = 4f
        drawRoundRect(x-3,y-3,x+w+3,y+h+3,r+3,r+3,paint)
        paint.style = Paint.Style.FILL
    }
    private fun offsetFor(index: Int, line: Int): Float {
        if (line < 0) return 0f
        val stride = if (line == 0) 304f else 263f
        val count = if (line == 0) banners.size else shelves[line-1].movies.size
        return ((index+.5f)*stride-stripWidth/2).coerceIn(0f, max(0f,count*stride-stripWidth-20))
    }
    private val muted = 0xffcbd2de.toInt()
    private val blue = 0xff72caff.toInt()
    // Retain measurements and request keys for the working set only. No bitmaps here.
    private class CardData(m: Movie) {
        val badge = m.cardBadge
        val poster = usablePosterUrl(m.picture).ifBlank { usablePosterUrl(m.backdrop) } to PosterSize.CARD
        val wide = usablePosterUrl(m.backdrop).ifBlank { usablePosterUrl(m.picture) } to PosterSize.WIDE_CARD
    }
    private val cards = java.util.IdentityHashMap<Movie, CardData>()
    private fun cardData(m: Movie): CardData {
        cards[m]?.let { return it }
        if (cards.size >= 128) cards.clear()
        return CardData(m).also { cards[m] = it }
    }
    private class HeroText(val film: Movie, val room: Float, paint: TextPaint) {
        val meta = listOf(film.year,film.area,film.category).filter(String::isNotBlank).joinToString("   ")
        val credits = listOfNotNull(film.director.takeIf(String::isNotBlank)?.let {"导演："+it},
            film.actor.takeIf(String::isNotBlank)?.let {"主演："+it}).joinToString("  ·  ")
        val first: String
        val second: String
        init {
            val intro = film.description.ifBlank { film.subTitle }.take(300).replace('\n',' ')
            paint.textSize = 24f
            paint.isFakeBoldText = false
            val split = paint.breakText(intro,true,room,null)
            first = intro.take(split)
            second = intro.drop(split)
        }
    }
    private var heroText: HeroText? = null
    private fun Canvas.hero() {
        photo(backdrop ?: art[desiredBackdrop to PosterSize.WIDE_CARD]?.image,0f,0f,edgeX,edgeY,0f)
        paint.alpha = 255
        paint.isFilterBitmap = true
        drawBitmap(shade,null,bounds,paint)
        val x = originX+14
        val y = edgeY-900f
        val room = (edgeX-x)*.65f
        val m = movie
        val badge = cardData(m).badge
        val lines = heroText?.takeIf { it.film === m && it.room == room }
            ?: HeroText(m,room,text).also { heroText = it }
        val lift = if (lines.first.isEmpty() && lines.credits.isEmpty()) 75f else 0f
        if (badge.isNotBlank()) {
            paint.color = 0xffffb326.toInt()
            text.textSize = 21f
            val w = (text.measureText(badge)+34f).coerceAtMost(320f)
            drawRoundRect(x,y+122+lift,x+w,y+160+lift,12f,12f,paint)
            label(badge,x+14,y+149+lift,21f,w-23,Color.BLACK,true)
        }
        label(m.name,x,y+246+lift,if (m.name.length > 15) 50f else 62f,room,bold=true)
        val score = m.score.takeIf { it.isNotBlank() }
        if (score != null) label(score+"分",x,y+310+lift,27f,100f,0xffffcf53.toInt(),true)
        label(lines.meta,x+if(score==null) 0f else 105f,y+310+lift,26f,room-105)
        label(lines.first,x,y+382,24f,room,muted)
        label(lines.second,x,y+419,24f,room,muted)
        label(lines.credits,x,y+477,21f,room,muted)
        for (i in 0..1) {
            val bx = x+i*224
            val by = y+536-lift
            val selected = highlight && row == -1 && column == i
            paint.color = if (selected) Color.WHITE else if (i == 0) 0xff208ef1.toInt() else 0xe3222836.toInt()
            drawRoundRect(bx,by,bx+202,by+68,34f,34f,paint)
            label(if (i==0) "▶  立即播放" else if (m.id in saved) "♥  已收藏" else "♡  收藏",
                bx+if(i==0) 23 else 39,by+44,26f,168f,if(selected) Color.BLACK else Color.WHITE,true)
        }
        strip(0,banners,edgeY-188)
    }

    private fun Canvas.tileArtwork(key: Pair<String, PosterSize>, w: Float, h: Float) {
        visible.add(key)
        val cover = if (key.first.isEmpty()) null else request(key)
        val bitmap = (cover?.image as? android.graphics.drawable.BitmapDrawable)?.bitmap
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
        paint.shader = null
    }

    private fun Canvas.card(m: Movie, x: Float, y: Float, banner: Boolean) {
        val w = if (banner) 284f else 239f
        val h = if (banner) 160f else 352f
        val card = cardData(m)
        save()
        translate(x,y)
        tileArtwork(if (banner) card.wide else card.poster,w,h)
        paint.shader = if (banner) wideScrim else tallScrim
        drawRoundRect(0f,h * .34f,w,h,13f,13f,paint)
        paint.shader = null
        restore()
        label(m.name,x+14,y+h-if(banner) 16 else 48,if(banner) 22f else 25f,w-28,bold=true)
        if (!banner) {
            label(m.subTitle.ifBlank { m.category },x+14,y+h-16,20f,w-89,muted)
            label(m.year,x+w-64,y+h-16,20f,56f,muted)
            if (m.score.isNotBlank() && tiles?.editing != true) {
                paint.color = 0xffffc235.toInt()
                drawRoundRect(x+w-64,y+12,x+w-10,y+46,9f,9f,paint)
                label(m.score,x+w-56,y+37,21f,45f,Color.BLACK,true)
            }
            val badge = card.badge
            if (badge.isNotBlank()) {
                text.textSize = 19f
                val bw = min(w-92,text.measureText(badge)+23)
                paint.color = 0xce090b11.toInt()
                drawRoundRect(x+10,y+12,x+10+bw,y+46,9f,9f,paint)
                label(badge,x+19,y+36,19f,bw-15)
            }
        }
    }

    private fun Canvas.strip(line: Int, items: List<Movie>, y: Float) {
        val banner = line == 0
        val w = if (banner) 284f else 239f
        val h = if (banner) 160f else 352f
        val stride = if (banner) 304f else 263f
        val offset = when {
            line == row -> horizontal.sample(frameTime)
            banner -> offsetFor(hero, 0)
            else -> shelfOffsets[line-1]
        }
        save()
        clipRect(originX-16,y-20,edgeX,y+h+20)
        val first = max(0,(offset/stride).toInt())
        val last = min(items.lastIndex,ceil((offset+edgeX-originX)/stride).toInt()-1)
        for (i in first..last) {
            val x = originX+i*stride-offset
            if (x >= edgeX) break
            val selected = highlight && row == line && !more && column == i
            val amount = if (selected) zoom.sample(frameTime) else 0f
            if (amount > 0f) {
                save()
                val scale = 1f + amount * (if (banner) .06f else .085f)
                scale(scale, scale, x+w/2, y+h/2)
            }
            card(items[i], x, y, banner)
            if (amount > 0f) restore()
        }
        if (highlight && line == row && !more) {
            val growth = zoom.sample(frameTime) * (if (banner) .06f else .085f)
            ring(originX + cursor.sample(frameTime) * stride - offset - w*growth/2, y - h*growth/2,
                w*(1+growth), h*(1+growth), 13f)
        }
        restore()
        // One neighbour in the direction of motion, after visible requests.
        if (running && line == row && travel != 0 && !reduce && !vertical.moving(frameTime)) {
            val next = items.getOrNull(if (travel > 0) last + 1 else first - 1) ?: return
            val key = if (banner) cardData(next).wide else cardData(next).poster
            if (key.first.isNotEmpty()) { visible.add(key); request(key) }
        }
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
                    val index = floor((x-originX+horizontal.sample(frameTime))/304).toInt()
                    banners.getOrNull(index)?.let(detail)
                }
                y in edgeY-364..edgeY-296 && bx in 0f..202f -> play(movie)
                y in edgeY-364..edgeY-296 && bx in 224f..426f -> favorite(movie)
                else -> if (row == 0) performClick() else detail(movie)
            }
        } else {
            val contentY = y + vertical.sample(frameTime)
            val line = floor(contentY/437).toInt()
            val group = shelves.getOrNull(line) ?: return true
            if (contentY%437 < 90) {
                if (group.isCategory && x > edgeX-200) category(group.categoryId)
            } else {
                val offset = if (line+1 == row) horizontal.sample(frameTime) else shelfOffsets[line]
                group.movies.getOrNull(floor((x-originX+offset)/263).toInt())?.let(detail)
            }
        }
        return true
    }

    // The library has one focus owner. Painting a new row does not create or
    // dispose any Compose focus targets, even while a key is held down.
    var firstRow: Map<String, Drawable> = emptyMap()
    var library: TvGridController? = null

    private fun drawLibrary(canvas: Canvas, grid: TvGridController) {
        val now = android.os.SystemClock.uptimeMillis()
        val scale = width / TvGridController.WIDTH
        val offset = grid.scroll.sample(now)
        val top = (grid.header - offset) / scale + 22f
        grid.updateHeader(offset.roundToInt())
        visible.clear()
        canvas.save()
        canvas.scale(scale,scale)
        val first = max(0, floor(-top / TvGridController.ROW).toInt())
        val last = min(grid.movies.lastIndex / 5, floor((height / scale - top) / TvGridController.ROW).toInt())
        val focus = if (grid.hasFocus) grid.index else -1
        for (r in first..last) {
            val y = top + r * TvGridController.ROW
            for (c in 0..4) {
                val i = r * 5 + c
                if (i in grid.movies.indices && i != focus)
                    canvas.card(grid.movies[i], 17f+c*272f, y, false)
            }
        }
        if (focus in grid.movies.indices) {
            val x = 17f + focus % 5 * 272f
            val y = top + focus / 5 * TvGridController.ROW
            val amount = 1f + .09f * grid.zoom.sample(now)
            canvas.save()
            canvas.scale(amount, amount, x+119.5f, y+176f)
            canvas.card(grid.movies[focus],x,y,false)
            canvas.ring(x,y,239f,352f,13f)
            canvas.restore()
        }
        canvas.restore()
        // Keep the previous row warm. Stage the next row one request per idle
        // frame so a Down press doesn't have to start five loads during zoom.
        if (running && grid.movies.isNotEmpty()) {
            var queued = false
            for (i in max(0, (first - 1) * 5) until first * 5) {
                if (i in grid.movies.indices) visible.add(cardData(grid.movies[i]).poster)
            }
            for (i in (last + 1) * 5 until min(grid.movies.size, (last + 2) * 5)) {
                val key = cardData(grid.movies[i]).poster
                if (key.first.isEmpty()) continue
                visible.add(key)
                if (!queued && !grid.scroll.moving(now) && !art.containsKey(key)) {
                    request(key)
                    queued = true
                    postInvalidateOnAnimation()
                }
            }
        }
        trimPosters()
        if (grid.scroll.moving(now) || grid.zoom.moving(now)) postInvalidateOnAnimation()
    }

    internal var tiles: TileViewport? = null

    private fun Canvas.tileBody(state: TileViewport, tile: TvTile, selected: Boolean) {
        val kind = state.kind
        val w = kind.width
        val h = kind.height
        val accent = 0xff86d5ff.toInt()
        if (kind == TileKind.POSTER || kind == TileKind.RAIL) {
            card(requireNotNull(tile.movie),0f,0f,false)
        } else {
            paint.color = when {
                selected -> 0xff304660.toInt()
                tile.playing -> 0xff1d3554.toInt()
                else -> 0xff1b202d.toInt()
            }
            drawRoundRect(0f,0f,w,h,16f,16f,paint)
            when (kind) {
                TileKind.RECORD -> {
                    val key = cardData(requireNotNull(tile.movie)).wide
                    tileArtwork(key,w,180f)
                    label(tile.title,14f,212f,24f,w-28,bold=true)
                    label(tile.line,14f,241f,19f,w-28,muted)
                }
                TileKind.PROGRAMME -> {
                    label(tile.line,18f,46f,24f,78f,if (tile.playing) accent else muted)
                    label(tile.title,108f,46f,25f,w-122,bold=tile.playing)
                    label(tile.next,108f,83f,20f,w-122,if (tile.playing) accent else muted)
                }
                TileKind.CHANNEL -> {
                    var logo: Drawable? = null
                    for (url in tile.logos) {
                        if (url.isBlank()) continue
                        val key = url to PosterSize.LOGO
                        visible.add(key)
                        val art = request(key)
                        logo = art.image
                        if (!art.failed) break
                    }
                    if (logo != null && logo.intrinsicWidth > 0 && logo.intrinsicHeight > 0) {
                        val ratio = min(70f/logo.intrinsicWidth,54f/logo.intrinsicHeight)
                        val dw = (logo.intrinsicWidth*ratio).roundToInt()
                        val dh = (logo.intrinsicHeight*ratio).roundToInt()
                        logo.setBounds(52-dw/2,48-dh/2,52+dw/2,48+dh/2)
                        logo.draw(this)
                    } else label(tile.title.take(2),18f,55f,24f,70f,accent,true)
                    val end = if (state.hasGuide) 295f else w-18
                    label(tile.title,99f,47f,27f,end-99,bold=true)
                    label(tile.badge,99f,77f,19f,end-99,if (tile.playing) accent else muted)
                    if (state.hasGuide) {
                        val hot = selected && state.guideButton
                        paint.color = if (hot) accent else 0xff394456.toInt()
                        drawRoundRect(304f,20f,405f,76f,27f,27f,paint)
                        label("节目单",321f,56f,22f,78f,if (hot) Color.BLACK else Color.WHITE,true)
                    }
                    label(tile.line,18f,116f,23f,w-36)
                    label(tile.next,18f,151f,21f,w-36,muted)
                }
                else -> Unit
            }
            if (tile.progress >= 0f) {
                val y = if (kind == TileKind.RECORD) 176f else h-14f
                paint.color = 0x48ffffff
                drawRect(12f,y,w-12f,y+4f,paint)
                paint.color = accent
                drawRect(12f,y,12f+(w-24f)*tile.progress.coerceIn(0f,1f),y+4f,paint)
            }
        }
        if (state.editing) {
            paint.color = 0xffff453a.toInt()
            drawCircle(w-30,30f,23f,paint)
            paint.color = Color.WHITE
            drawRoundRect(w-42,27f,w-18,33f,3f,3f,paint)
        }
        if (selected && !state.guideButton) ring(0f,0f,w,h,14f)
    }

    private fun drawTiles(canvas: Canvas, state: TileViewport) {
        if (state.items.isEmpty()) return
        val now = SystemClock.uptimeMillis()
        val scale = state.scale(width,height)
        if (scale <= 0f) return
        val offset = state.scroll.sample(now)
        val extent = (if (state.rail) width else height) / scale
        val first = (offset/state.stride).toInt().coerceIn(state.starts.indices)
        val last = ((offset+extent)/state.stride).toInt()
        val begin = if (state.rail) (offset/state.stride).toInt() else state.starts[first]
        val end = if (state.rail) min(state.items.size,last+1) else state.starts.getOrNull(last+1) ?: state.items.size
        visible.clear()
        canvas.save()
        canvas.scale(scale,scale)
        if (state.rail) canvas.translate(-offset,0f) else canvas.translate(0f,-offset)
        val k = state.kind
        for (i in begin until end) {
            val r = state.rowOf[i]
            val c = i-state.starts[r]
            val selected = state.focused && i == state.index
            canvas.save()
            canvas.translate(c*(k.width+k.gap)+k.gap/2,r*(k.height+k.gap)+k.gap/2)
            if (selected) {
                val amount = 1f + min(.06f,(k.gap-10)/max(k.width,k.height))*state.zoom.sample(now)
                canvas.scale(amount,amount,k.width/2,k.height/2)
            }
            val item = state.items[i]
            canvas.tileBody(state,item.details?.value ?: item,selected)
            canvas.restore()
        }
        canvas.restore()
        if (running && !state.scroll.moving(now) && k != TileKind.CHANNEL && k != TileKind.PROGRAMME) {
            var queued = false
            for (i in end until min(end+state.columns,state.items.size)) {
                val movie = state.items[i].movie ?: continue
                val key = if (k == TileKind.RECORD) cardData(movie).wide else cardData(movie).poster
                if (key.first.isEmpty()) continue
                visible.add(key)
                if (!queued && !art.containsKey(key)) {
                    request(key)
                    queued = true
                    postInvalidateOnAnimation()
                }
            }
        }
        trimPosters()
        if (state.scroll.moving(now) || state.zoom.moving(now)) postInvalidateOnAnimation()
    }

    override fun onDraw(canvas: Canvas) {
        tiles?.let { drawTiles(canvas,it); return }
        library?.let { drawLibrary(canvas, it); return }
        if (banners.isEmpty()) return
        canvas.save()
        canvas.scale(unit,unit)
        visible.clear()
        frameTime = android.os.SystemClock.uptimeMillis()
        val selectedRow = if (highlight && !more) row else -1
        if (zoomRow != selectedRow || zoomColumn != column) {
            zoomRow = selectedRow
            zoomColumn = column
            zoom.snap(0f)
            if (zoomRow >= 0) zoom.move(1f, frameTime, if (effects) 195L else 0L)
        }
        val scroll = vertical.sample(frameTime)
        if (scroll <= -edgeY && row <= 0 && showShelfBackground) showShelfBackground = false
        if (vertical.moving(frameTime) || horizontal.moving(frameTime) || cursor.moving(frameTime) || zoom.moving(frameTime))
            postInvalidateOnAnimation()
        // Keep the last visible hero strip and its single backdrop warm while browsing shelves.
        backdropKey?.let { visible.add(it) }
        if (scroll < 0f) {
            canvas.save()
            canvas.translate(0f, -edgeY-scroll)
            canvas.clipRect(bounds)
            canvas.hero()
            canvas.restore()
        }
        if (scroll > -edgeY) {
            val start = max(0, floor(scroll/437f).toInt())
            val end = min(shelves.lastIndex, floor((scroll+edgeY-18f)/437f).toInt())
            for (j in start..end) {
                val group = shelves[j]
                val y = 64f+437*j-scroll
                canvas.label(group.title,originX,y,31f,stripWidth-180,bold=true)
                if (highlight && row == j + 1 && !more) {
                    val startX = originX + shelfTitleWidths[j] + 34f
                    canvas.label(group.movies[column].name, startX, y, 26f, edgeX - startX - 208f, muted)
                }
                if (group.isCategory) {
                    if (highlight && row == j+1 && more) canvas.ring(edgeX-190,y-32,151f,44f,20f)
                    canvas.label("查看全部  ›",edgeX-170,y,23f,136f,blue)
                }
                canvas.strip(j+1,group.movies,y+28)
            }
        }
        canvas.restore()
        if (scroll >= 0f) {
            for (banner in banners) {
                val key = cardData(banner).wide
                if (key in art) visible.add(key)
            }
        }
        trimPosters()
    }

    private fun trimPosters() {
        retried.retainAll(visible)
        val iterator = art.iterator()
        while (iterator.hasNext()) {
            val e = iterator.next()
            if (e.key !in visible) {
                recent?.retain(e.key, e.value.image)
                iterator.remove()
                e.value.task?.dispose()
            }
        }
    }
}
