# Fix: floating keyboard and hidden bottom row

## STRICT RULES for Google AI Studio
Replace ONLY the two files below with these exact contents. Change nothing else. Do not add or "improve" anything. If the build fails, quote the error and ask.

## `app/src/main/java/app/panga/codewriter/KeyboardService.kt`
```kotlin
package app.panga.codewriter

import android.content.ClipData
import android.content.ClipboardManager
import android.inputmethodservice.InputMethodService
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo

class KeyboardService : InputMethodService() {
    private var board: KeyboardView? = null
    private var secret = false
    val store by lazy { getSharedPreferences("kb", MODE_PRIVATE) }

    override fun onCreateInputView(): View = KeyboardView(this).also { board = it }

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        val variation = info.inputType and InputType.TYPE_MASK_VARIATION
        secret = variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
            (info.inputType and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_NUMBER &&
                variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD)
        board?.reset(secret)
    }

    override fun onUpdateSelection(a: Int, b: Int, c: Int, d: Int, e: Int, f: Int) {
        super.onUpdateSelection(a, b, c, d, e, f)
        board?.refresh()
    }

    private val packs = HashMap<String, List<String>>()

    fun lang() = store.getString("lang", "en")!!

    fun words(): List<String> = packs.getOrPut(lang()) {
        val json = assets.open("${lang()}.json").bufferedReader().use { it.readText() }
        val list = org.json.JSONObject(json).getJSONArray("words")
        List(list.length()) { list.getString(it) }
    }

    private fun before(n: Int) = currentInputConnection?.getTextBeforeCursor(n, 0)?.toString() ?: ""

    fun prefix(): String = before(30).takeLastWhile { it.isLetter() || it == '\'' }

    fun type(text: String) { currentInputConnection?.commitText(text, 1) }

    fun suggestions(): List<String> {
        val p = prefix().lowercase()
        if (secret || p.isEmpty()) return emptyList()
        return (learned() + words()).distinct().filter { it.startsWith(p) && it != p }.take(3)
    }

    fun learned(): List<String> = store.getString("words", "")!!.split(" ").filter { it.isNotEmpty() }

    private fun learn(word: String) {
        if (secret || word.length < 2) return
        val all = (listOf(word.lowercase()) + learned()).distinct().take(300)
        store.edit().putString("words", all.joinToString(" ")).apply()
    }

    fun space() { learn(prefix()); type(" ") }

    /** Replaces the last `length` characters with the chosen word. */
    fun choose(word: String, length: Int) {
        val ic = currentInputConnection ?: return
        ic.beginBatchEdit()
        ic.deleteSurroundingText(length, 0)
        ic.commitText("$word ", 1)
        ic.endBatchEdit()
        learn(word)
    }

    fun backspace() {
        val ic = currentInputConnection ?: return
        if (ic.getSelectedText(0).isNullOrEmpty()) sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
        else ic.commitText("", 1)
    }

    fun deleteWord() {
        val match = Regex("(\\S+\\s*|\\s+)$").find(before(100))
        if (match != null) currentInputConnection?.deleteSurroundingText(match.value.length, 0) else backspace()
    }

    fun enter() {
        val info = currentInputEditorInfo
        val action = info.imeOptions and EditorInfo.IME_MASK_ACTION
        val noAction = info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0
        if (!noAction && action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED)
            currentInputConnection?.performEditorAction(action)
        else sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
    }

    fun key(code: Int) = sendDownUpKeyEvents(code)

    fun ctrl(letter: String) {
        val code = KeyEvent.keyCodeFromString("KEYCODE_${letter.uppercase()}")
        val meta = KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON
        for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP))
            currentInputConnection?.sendKeyEvent(KeyEvent(0, 0, action, code, 0, meta))
    }

    fun menu(id: Int) { currentInputConnection?.performContextMenuAction(id) }

    fun cursorTo(toEnd: Boolean) {
        val text = currentInputConnection?.getExtractedText(android.view.inputmethod.ExtractedTextRequest(), 0)?.text
        val at = if (toEnd) text?.length ?: return else 0
        currentInputConnection?.setSelection(at, at)
    }

    fun word(code: Int) = ctrlKey(code)

    private fun ctrlKey(code: Int) {
        val meta = KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON
        for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP))
            currentInputConnection?.sendKeyEvent(KeyEvent(0, 0, action, code, 0, meta))
    }

    override fun onEvaluateFullscreenMode() = false

    override fun onComputeInsets(out: Insets) {
        super.onComputeInsets(out)
        val view = board ?: return
        if (!view.floating()) return
        val full = window.window?.decorView?.height ?: return
        out.contentTopInsets = full
        out.visibleTopInsets = full
        out.touchableInsets = Insets.TOUCHABLE_INSETS_REGION
        out.touchableRegion.set(view.panelOnScreen())
    }

    fun paste() {
        val clip: ClipData? = (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).primaryClip
        clip?.getItemAt(0)?.coerceToText(this)?.let { type(it.toString()) }
    }
}
```

## `app/src/main/java/app/panga/codewriter/KeyboardView.kt`
```kotlin
package app.panga.codewriter

import android.annotation.SuppressLint
import android.graphics.*
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.hypot

private class Key(val label: String, val weight: Float = 1f, val on: Boolean = false, val run: () -> Unit) { val box = RectF() }

@SuppressLint("ViewConstructor")
class KeyboardView(private val ime: KeyboardService) : View(ime) {
    private val dp = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val store = ime.store
    private var rows = listOf<List<Key>>()
    private var layer = 0 // 0 letters, 1 symbols, 2 more symbols
    private var shift = 0 // 0 off, 1 once, 2 lock
    private var lastShift = 0L
    private var tools = false
    private var dev = false
    private var settings = false
    private var ctrl = false
    private var secret = false
    private var grab = 0 // 1 moving, 2 resizing
    private var startW = 92
    private var startH = 48
    private val panel = RectF()
    private val night = resources.configuration.uiMode and 48 == 32
    private fun hex(light: String, dark: String) = Color.parseColor(if (night) dark else light)
    private val cBg = hex("#E7EDF3", "#131D2A")
    private val cKey = hex("#F7F9FC", "#1E2B3C")
    private val cTint = hex("#E8EFF6", "#1C2939")
    private val cText = hex("#16222F", "#E6EDF5")
    private val cAccent = hex("#335C81", "#3B6E9C")
    private var swiped = listOf<String>()
    private var swipedLength = 0

    private var down: Key? = null
    private var startX = 0f
    private var startY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var dragged = false
    private val path = mutableListOf<PointF>()

    private val repeat = object : Runnable {
        override fun run() { dragged = true; ime.backspace(); postDelayed(this, 60) }
    }

    private fun num(name: String, default: Int) = store.getInt(name, default)
    private fun on(name: String) = store.getBoolean(name, name != "float")
    private fun save(name: String, value: Int) { store.edit().putInt(name, value).apply(); build() }
    private fun flip(name: String) { store.edit().putBoolean(name, !on(name)).apply(); build() }
    fun floating() = on("float")

    fun panelOnScreen(): android.graphics.Rect {
        val at = IntArray(2); getLocationInWindow(at)
        return android.graphics.Rect().also { panel.roundOut(it); it.offset(at[0], at[1]) }
    }

    init { build() }

    fun reset(password: Boolean) {
        secret = password; layer = 0; shift = 0; ctrl = false; swiped = emptyList(); build()
    }

    fun refresh() = build()

    private fun chars(text: String) = text.map { c -> Key(c.toString()) { put(c.toString()) } }

    private fun put(text: String) {
        if (ctrl && text[0].isLetter()) { ime.ctrl(text); ctrl = false }
        else ime.type(if (shift > 0) text.uppercase() else text)
        if (shift == 1) shift = 0
        swiped = emptyList()
        build()
    }

    private fun toolbar() = listOf(
        Key("Tools", on = tools) { tools = !tools; settings = false; build() },
        Key("Dev", on = dev) { dev = !dev; ctrl = false; build() },
        Key("Suggest", on = on("suggest")) { flip("suggest") },
        Key("Settings", on = settings) { settings = !settings; tools = false; build() },
        Key("Float", on = floating()) { flip("float") },
        Key("⌄") { ime.requestHideSelf(0) })

    private fun quickSettings(): List<List<Key>> {
        fun height(name: String, v: Int) = Key(name, on = num("h", 48) == v) { save("h", v) }
        fun language(name: String, v: String) = Key(name, on = ime.lang() == v) {
            store.edit().putString("lang", v).apply(); swiped = emptyList(); build()
        }
        fun toggle(name: String, pref: String) = Key(name, on = on(pref)) { flip(pref) }
        return listOf(
            listOf(height("Compact", 44), height("Normal", 48), height("Tall", 54)),
            listOf(language("English", "en"), language("Kiswahili", "sw")),
            listOf(toggle("Numbers", "numbers"), toggle("Swipe type", "swipe"),
                toggle("Swipe delete", "swipeDelete"), toggle("Haptics", "haptics")))
    }

    private fun toolRows(): List<List<Key>> {
        fun press(code: Int): () -> Unit = { ime.key(code) }
        return listOf(
            listOf(Key("Paste") { ime.paste() },
                Key("← Word") { ime.word(KeyEvent.KEYCODE_DPAD_LEFT) },
                Key("Word →") { ime.word(KeyEvent.KEYCODE_DPAD_RIGHT) },
                Key("‹", run = press(KeyEvent.KEYCODE_DPAD_LEFT)),
                Key("›", run = press(KeyEvent.KEYCODE_DPAD_RIGHT))),
            listOf(Key("Start") { ime.cursorTo(false) }, Key("End") { ime.cursorTo(true) },
                Key("Select") { ime.menu(android.R.id.selectAll) },
                Key("Undo") { ime.menu(android.R.id.undo) }, Key("Redo") { ime.menu(android.R.id.redo) },
                Key("×") { tools = false; build() }))
    }

    private fun suggestionRow(): List<Key> {
        val found = if (swiped.isNotEmpty()) swiped else ime.suggestions()
        val length = if (swiped.isNotEmpty()) swipedLength else ime.prefix().length
        return (0..2).map { i ->
            val word = found.getOrNull(i) ?: ""
            Key(word) { if (word.isNotEmpty()) { ime.choose(word, length); swiped = emptyList(); build() } }
        }
    }

    private fun build() {
        val out = mutableListOf(toolbar())
        if (settings) out += quickSettings()
        if (tools) out += toolRows() else if (on("suggest")) out += suggestionRow()
        val shiftKey = Key(if (shift == 2) "⇪" else "⇧", 1.5f, on = shift > 0) {
            val now = System.currentTimeMillis()
            shift = if (now - lastShift < 380 && shift != 2) 2 else if (shift == 0) 1 else 0
            lastShift = now; build()
        }
        val back = Key("⌫", 1.5f) { ime.backspace(); swiped = emptyList() }
        if (dev) {
            fun special(label: String, code: Int) = Key(label) { ime.key(code) }
            out += listOf(special("Tab", KeyEvent.KEYCODE_TAB), special("Esc", KeyEvent.KEYCODE_ESCAPE),
                Key("Ctrl", on = ctrl) { ctrl = !ctrl; build() },
                special("←", KeyEvent.KEYCODE_DPAD_LEFT), special("↑", KeyEvent.KEYCODE_DPAD_UP),
                special("↓", KeyEvent.KEYCODE_DPAD_DOWN), special("→", KeyEvent.KEYCODE_DPAD_RIGHT))
            out += chars("{}[]()<>:;")
            out += chars("~=/\\|_&'\"") + back
        } else if (layer == 0) {
            fun letters(s: String) = s.map { c ->
                Key(if (shift > 0) c.uppercase() else c.toString()) { put(c.toString()) }
            }
            if (on("numbers")) out += chars("1234567890")
            out += letters("qwertyuiop")
            out += letters("asdfghjkl")
            out += listOf(shiftKey) + letters("zxcvbnm") + back
        } else {
            val more = layer == 2
            out += chars(if (more) "`~|\\{}[]<>" else "1234567890")
            out += chars(if (more) "^_=€£¥¢©®™" else "@#$%&-+()/")
            val swap = Key(if (more) "123" else "#+=", 1.5f) { layer = if (more) 1 else 2; build() }
            out += listOf(swap) + chars(if (more) "—–«»°¿¡" else "*\"':;!?") + back
        }
        out += listOf(
            Key(if (dev || layer != 0) "ABC" else "!#1", 1.5f) {
                if (dev) { dev = false; ctrl = false; layer = 0 } else layer = if (layer == 0) 1 else 0
                build()
            },
            Key(",") { put(",") },
            Key(if (ime.lang() == "sw") "Kiswahili" else "English", 5f) { ime.space(); swiped = emptyList(); build() },
            Key(".") { put(".") },
            Key("↵", 1.5f, on = true) { ime.enter() })
        rows = out
        requestLayout(); invalidate()
    }

    private fun rowHeight(row: List<Key>): Float {
        val h = num("h", 48) * dp
        return when (row.first().label) {
            "Tools" -> 36 * dp
            "1" -> if (layer == 0 && !dev) h * 0.82f else h
            "Compact", "English", "Numbers", "Paste", "Start" -> 36 * dp
            else -> if (row.size == 3 && row.all { it.weight == 1f }) 36 * dp else h
        }
    }

    private fun handle() = if (floating()) 28 * dp else 0f
    private fun total() = rows.fold(handle() * 2) { sum, row -> sum + rowHeight(row) }

    /** Height of the phone's back/home/recents bar where it overlaps the keyboard. */
    private fun navBar(): Int {
        val insets = rootWindowInsets ?: return 0
        return if (android.os.Build.VERSION.SDK_INT >= 30)
            insets.getInsets(android.view.WindowInsets.Type.navigationBars()).bottom
        else insets.systemWindowInsetBottom
    }

    override fun onApplyWindowInsets(insets: android.view.WindowInsets): android.view.WindowInsets {
        requestLayout()
        return super.onApplyWindowInsets(insets)
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val screen = resources.displayMetrics.heightPixels
        val room = MeasureSpec.getSize(heightSpec)
        val height = if (!floating()) total().toInt() + navBar()
            else if (room > 0) minOf(room, screen) else screen
        setMeasuredDimension(MeasureSpec.getSize(widthSpec), height)
    }

    private fun place() {
        val float = floating()
        val wide = if (float) width * num("w", 92) / 100f else width.toFloat()
        val tall = total()
        var left = 0f
        var top = 0f
        if (float) {
            // Up to 60% may hang off either side, and all but the drag bar off the bottom.
            val startLeft = num("fx", ((width - wide) / 2).toInt()).toFloat()
            val startTop = num("fy", (height - tall - navBar() - 40 * dp).toInt()).toFloat()
            left = startLeft.coerceIn(-wide * 0.6f, width - wide * 0.4f)
            top = startTop.coerceIn(0f, maxOf(0f, height - navBar() - handle()))
        }
        panel.set(left, top, left + wide, top + tall)
        var y = top + handle()
        for (row in rows) {
            val sum = row.sumOf { it.weight.toDouble() }.toFloat()
            val inset = if (row.size == 9 && row[0].label.equals("a", true)) wide * 0.05f else 0f
            val unit = (wide - inset * 2) / sum
            var x = left + inset
            for (k in row) {
                k.box.set(x, y, x + unit * k.weight, y + rowHeight(row))
                x += unit * k.weight
            }
            y += rowHeight(row)
        }
    }

    override fun onDraw(canvas: Canvas) {
        place()
        paint.style = Paint.Style.FILL
        paint.color = cBg
        if (floating()) canvas.drawRoundRect(panel, 14 * dp, 14 * dp, paint)
        else canvas.drawColor(cBg)
        if (floating()) {
            paint.color = cText; paint.textSize = 12 * dp
            canvas.drawText("━━━", panel.centerX(), panel.top + 18 * dp, paint)
            canvas.drawText("Reset", panel.left + 30 * dp, panel.top + 18 * dp, paint)
            canvas.drawText("Dock", panel.right - 30 * dp, panel.top + 18 * dp, paint)
            canvas.drawText("◢", panel.right - 14 * dp, panel.bottom - 8 * dp, paint)
        }
        for (k in rows.flatten()) {
            val accent = k.on || k === down
            paint.style = Paint.Style.FILL
            paint.color = if (accent) cAccent else if (k.label.length > 1 || k.label == "⌫") cTint else cKey
            canvas.drawRoundRect(k.box.left + 2.5f * dp, k.box.top + 3 * dp, k.box.right - 2.5f * dp,
                k.box.bottom - 3 * dp, 9 * dp, 9 * dp, paint)
            paint.color = if (accent) Color.WHITE else cText
            paint.textSize = (if (k.label.length > 1) 12 else 18) * dp
            canvas.drawText(k.label, k.box.centerX(), k.box.centerY() - (paint.ascent() + paint.descent()) / 2, paint)
        }
        if (dragged && path.size > 1) {
            paint.color = cAccent; paint.style = Paint.Style.STROKE; paint.strokeWidth = 5 * dp
            val line = Path().apply { moveTo(path[0].x, path[0].y); path.drop(1).forEach { lineTo(it.x, it.y) } }
            canvas.drawPath(line, paint)
        }
    }

    private fun isLetter(k: Key?) = k != null && k.label.length == 1 && k.label[0].isLetter()

    private fun press(x: Float, y: Float) {
        down = rows.flatten().firstOrNull { it.box.contains(x, y) }
        startX = x; startY = y; lastX = x; lastY = y; dragged = false; grab = 0
        if (floating() && panel.contains(x, y)) {
            if (y < panel.top + handle()) {
                if (x < panel.left + 60 * dp) { store.edit().remove("fx").remove("fy").remove("w").remove("h").apply(); build() }
                else if (x > panel.right - 60 * dp) flip("float")
                else grab = 1
            } else if (y > panel.bottom - handle() && x > panel.right - 48 * dp) {
                grab = 2; startW = num("w", 92); startH = num("h", 48)
            }
        }
        path.clear(); path.add(PointF(x, y))
        if (down != null && on("haptics")) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        if (down?.label == "⌫") postDelayed(repeat, 380)
    }

    private fun release() {
        removeCallbacks(repeat)
        val k = down ?: return
        down = null
        when {
            !dragged -> k.run()
            k.label == "⌫" && on("swipeDelete") && startX - lastX > 36 * dp -> ime.deleteWord()
            isLetter(k) -> swipeWord()
        }
        dragged = false
        build()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val i = e.actionIndex
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> press(e.x, e.y)
            MotionEvent.ACTION_POINTER_DOWN -> { release(); place(); press(e.getX(i), e.getY(i)) }
            MotionEvent.ACTION_MOVE -> move(e.getX(0), e.getY(0))
            MotionEvent.ACTION_UP -> release()
            MotionEvent.ACTION_CANCEL -> { removeCallbacks(repeat); down = null; dragged = false }
        }
        invalidate()
        return true
    }

    private fun move(x: Float, y: Float) {
        if (grab != 0) { drag(x, y); return }
        val k = down ?: return
        val far = hypot(x - startX, y - startY) > 18 * dp
        if ((k.label == "English" || k.label == "Kiswahili")) {
            val step = 12 * dp
            while (abs(x - lastX) >= step) {
                val right = x > lastX
                ime.key(if (right) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT)
                lastX += if (right) step else -step
                dragged = true
            }
            return
        }
        lastX = x
        if (k.label == "⌫") {
            if (far) { removeCallbacks(repeat); dragged = true }
        } else if (isLetter(k) && !secret && !ctrl && on("swipe")) {
            if (far) dragged = true
            path.add(PointF(x, y))
        }
    }

    private fun drag(x: Float, y: Float) {
        if (grab == 1) {
            store.edit().putInt("fx", (panel.left + x - lastX).toInt())
                .putInt("fy", (panel.top + y - lastY).toInt()).apply()
        } else {
            val w = (startW + (x - startX) * 100 / width).toInt().coerceIn(60, 100)
            val h = (startH + (y - startY) / dp / 6).toInt().coerceIn(40, 64)
            store.edit().putInt("w", w).putInt("h", h).apply()
        }
        lastX = x; lastY = y
        place()
        requestLayout(); invalidate()
    }

    private fun resample(p: List<PointF>, n: Int = 16): List<PointF> {
        val at = FloatArray(p.size)
        for (i in 1 until p.size) at[i] = at[i - 1] + hypot(p[i].x - p[i - 1].x, p[i].y - p[i - 1].y)
        var j = 1
        return List(n) { s ->
            val d = at.last() * s / (n - 1)
            while (j < p.size - 1 && at[j] < d) j++
            val span = at[j] - at[j - 1]
            val t = if (span == 0f) 0f else ((d - at[j - 1]) / span).coerceIn(0f, 1f)
            PointF(p[j - 1].x + (p[j].x - p[j - 1].x) * t, p[j - 1].y + (p[j].y - p[j - 1].y) * t)
        }
    }

    private fun swipeWord() {
        val centers = rows.flatten().filter { isLetter(it) }
            .associate { it.label.lowercase()[0] to PointF(it.box.centerX(), it.box.centerY()) }
        val unit = width * num("w", 100) / 1000f
        fun gap(a: PointF, b: PointF) = hypot(a.x - b.x, a.y - b.y) / unit
        val swipe = resample(path)
        val words = (ime.learned() + ime.words()).distinct()
        fun length(p: List<PointF>) = (1 until p.size).sumOf { gap(p[it - 1], p[it]).toDouble() }
        val drawn = length(path)
        val best = words.mapIndexedNotNull { rank, word ->
            val points = word.lowercase().mapNotNull { centers[it] }
            if (points.size < 2) return@mapIndexedNotNull null
            val ends = gap(points.first(), path.first()) + gap(points.last(), path.last())
            if (gap(points.first(), path.first()) > 1.45f || gap(points.last(), path.last()) > 1.45f)
                return@mapIndexedNotNull null
            val shape = resample(points)
            val miss = swipe.indices.sumOf { gap(swipe[it], shape[it]).toDouble() } / swipe.size
            val cover = points.sumOf { p -> path.minOf { gap(p, it) }.toDouble() } / points.size
            val ratio = kotlin.math.abs(length(points) - drawn) / maxOf(length(points), drawn, 1.0)
            val bonus = 0.28 * (1 - rank.toDouble() / words.size)
            word to miss * 1.35 + cover * 1.15 + ratio * 0.9 + ends * 0.35 - bonus
        }.sortedBy { it.second }.take(3).map { it.first }
        if (best.isEmpty()) return
        fun cased(w: String) = when (shift) { 2 -> w.uppercase(); 1 -> w.replaceFirstChar { it.uppercase() }; else -> w }
        val first = cased(best[0])
        ime.type("$first ")
        swipedLength = first.length + 1
        swiped = best.drop(1).map { cased(it) }
        if (shift == 1) shift = 0
    }
}
```
