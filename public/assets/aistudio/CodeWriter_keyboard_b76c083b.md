# Code Writer: Panga keyboard as a native Android keyboard (Kotlin)

## Instructions for Google AI Studio
Create each file below at the exact path, with the exact contents. Do not add libraries, redesign or rename. If a build fails, fix only the reported error. This is a system keyboard (InputMethodService), in its own repository.

## `settings.gradle.kts`
```kotlin
pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositories { google(); mavenCentral() } }
rootProject.name = "CodeWriter"
include(":app")
```

## `build.gradle.kts`
```kotlin
plugins {
    id("com.android.application") version "8.5.2" apply false
    id("org.jetbrains.kotlin.android") version "1.9.24" apply false
}
```

## `app/build.gradle.kts`
```kotlin
plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "app.panga.codewriter"
    compileSdk = 34
    defaultConfig {
        applicationId = "app.panga.codewriter"
        minSdk = 26; targetSdk = 34; versionCode = 1; versionName = "1.0"
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
```

## `app/src/main/AndroidManifest.xml`
```xml
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
  <application android:label="Code Writer" android:theme="@android:style/Theme.DeviceDefault">
    <activity android:name=".MainActivity" android:exported="true">
      <intent-filter>
        <action android:name="android.intent.action.MAIN"/>
        <category android:name="android.intent.category.LAUNCHER"/>
      </intent-filter>
    </activity>
    <service android:name=".KeyboardService" android:exported="true"
        android:permission="android.permission.BIND_INPUT_METHOD">
      <intent-filter><action android:name="android.view.InputMethod"/></intent-filter>
      <meta-data android:name="android.view.im" android:resource="@xml/method"/>
    </service>
  </application>
</manifest>
```

## `app/src/main/res/xml/method.xml`
```xml
<input-method xmlns:android="http://schemas.android.com/apk/res/android"/>
```

## `app/src/main/java/app/panga/codewriter/MainActivity.kt`
```kotlin
package app.panga.codewriter

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import android.widget.*

class MainActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(48, 96, 48, 48) }
        fun button(text: String, run: () -> Unit) =
            box.addView(Button(this).apply { this.text = text; setOnClickListener { run() } })
        button("1. Turn on Code Writer") { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
        button("2. Choose Code Writer") {
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
        }
        box.addView(EditText(this).apply { hint = "Try typing here"; minLines = 4 })
        setContentView(box)
    }
}
```

## `app/src/main/java/app/panga/codewriter/Words.kt`
```kotlin
package app.panga.codewriter

/** Most frequent first. Extend this list to improve swipe and suggestions. */
val WORDS = ("the be to of and a in that have i it for not on with he as you do at this but his by from " +
    "they we say her she or an will my one all would there their what so up out if about who get which go me " +
    "when make can like time no just him know take people into year your good some could them see other than " +
    "then now look only come its over think also back after use two how our work first well way even new want " +
    "because any these give day most us is are was were been has had did said got made found more very much " +
    "need feel thing tell call try ask keep let begin help show hear play run move live believe hold bring " +
    "write sit stand lose pay meet include continue set learn change lead understand watch follow stop create " +
    "speak read add spend grow open walk win offer remember love consider appear buy wait serve send expect " +
    "build stay fall cut reach kill remain home school house today tomorrow yesterday please thanks hello " +
    "okay yes sorry great morning night week month money phone message note task list meeting project plan " +
    "idea done start end next last here where why again still never always sometimes soon later before " +
    "code file save copy paste delete edit app keyboard panga function class return value").split(" ")
```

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

    private fun before(n: Int) = currentInputConnection?.getTextBeforeCursor(n, 0)?.toString() ?: ""

    fun prefix(): String = before(30).takeLastWhile { it.isLetter() || it == '\'' }

    fun type(text: String) { currentInputConnection?.commitText(text, 1) }

    fun suggestions(): List<String> {
        val p = prefix().lowercase()
        if (secret || p.isEmpty()) return emptyList()
        return (learned() + WORDS).distinct().filter { it.startsWith(p) && it != p }.take(2)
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

private class Key(val label: String, val weight: Float = 1f, val run: () -> Unit) { val box = RectF() }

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
    private var move = false
    private var ctrl = false
    private var secret = false
    private var swiped = listOf<String>()
    private var swipedLength = 0

    private var down: Key? = null
    private var startX = 0f
    private var startY = 0f
    private var lastX = 0f
    private var dragged = false
    private val path = mutableListOf<PointF>()

    private val repeat = object : Runnable {
        override fun run() { dragged = true; ime.backspace(); postDelayed(this, 60) }
    }

    private fun num(name: String, default: Int) = store.getInt(name, default)
    private fun bump(name: String, default: Int, by: Int, min: Int, max: Int) {
        store.edit().putInt(name, (num(name, default) + by).coerceIn(min, max)).apply()
        build()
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

    private fun topBar(): List<Key> {
        if (move) return listOf(
            Key("Short") { bump("h", 48, -4, 40, 64) }, Key("Tall") { bump("h", 48, 4, 40, 64) },
            Key("Thin") { bump("w", 100, -5, 75, 100) }, Key("Wide") { bump("w", 100, 5, 75, 100) },
            Key("◀") { bump("x", 50, -25, 0, 100) }, Key("▶") { bump("x", 50, 25, 0, 100) },
            Key("▲") { bump("y", 0, 24, 0, 240) }, Key("▼") { bump("y", 0, -24, 0, 240) },
            Key("Done") { move = false; build() })
        if (tools) return listOf(
            Key("All") { ime.menu(android.R.id.selectAll) }, Key("Copy") { ime.menu(android.R.id.copy) },
            Key("Paste") { ime.paste() }, Key("Undo") { ime.menu(android.R.id.undo) },
            Key("Dev") { dev = !dev; tools = false; build() },
            Key("Move") { move = true; tools = false; build() },
            Key(if (store.getBoolean("swipe", true)) "Swipe ✓" else "Swipe") {
                store.edit().putBoolean("swipe", !store.getBoolean("swipe", true)).apply(); build()
            },
            Key("✕") { tools = false; build() })
        val found = if (swiped.isNotEmpty()) swiped else ime.suggestions()
        val length = if (swiped.isNotEmpty()) swipedLength else ime.prefix().length
        val words = (0..1).map { i ->
            val word = found.getOrNull(i) ?: ""
            Key(word, 3f) {
                if (word.isNotEmpty()) { ime.choose(word, length); swiped = emptyList(); build() }
            }
        }
        return words + Key("Tools") { tools = true; build() }
    }

    private fun build() {
        val out = mutableListOf(topBar())
        if (dev) {
            out += listOf(
                Key("Tab") { ime.key(KeyEvent.KEYCODE_TAB) }, Key("Esc") { ime.key(KeyEvent.KEYCODE_ESCAPE) },
                Key(if (ctrl) "CTRL" else "Ctrl") { ctrl = !ctrl; build() },
                Key("←") { ime.key(KeyEvent.KEYCODE_DPAD_LEFT) }, Key("↑") { ime.key(KeyEvent.KEYCODE_DPAD_UP) },
                Key("↓") { ime.key(KeyEvent.KEYCODE_DPAD_DOWN) }, Key("→") { ime.key(KeyEvent.KEYCODE_DPAD_RIGHT) })
            out += chars("{}[]<>=|_\\")
        }
        val shiftKey = Key(if (shift == 2) "⇪" else if (shift == 1) "⬆" else "⇧", 1.5f) {
            val now = System.currentTimeMillis()
            shift = if (shift == 2) 0 else if (now - lastShift < 380) 2 else if (shift == 1) 0 else 1
            lastShift = now; build()
        }
        val back = Key("⌫", 1.5f) { ime.backspace(); swiped = emptyList() }
        if (layer == 0) {
            val case = { s: String -> if (shift > 0) s.uppercase() else s }
            fun letters(s: String) = s.map { c -> Key(case(c.toString())) { put(c.toString()) } }
            out += chars("1234567890")
            out += letters("qwertyuiop")
            out += letters("asdfghjkl")
            out += listOf(shiftKey) + letters("zxcvbnm") + back
        } else {
            val more = layer == 2
            out += chars(if (more) "`~|\\{}[]<>" else "1234567890")
            out += chars(if (more) "^_=€£¥¢©®™" else "@#$%&-+()/")
            val swap = Key(if (more) "?123" else "=\\<", 1.5f) { layer = if (more) 1 else 2; build() }
            out += listOf(swap) + chars(if (more) "—–«»°¿¡" else "*\"':;!?") + back
        }
        out += listOf(
            Key(if (layer == 0) "?123" else "ABC", 1.5f) { layer = if (layer == 0) 1 else 0; build() },
            Key(",") { put(",") },
            Key("space", 5f) { ime.space(); swiped = emptyList(); build() },
            Key(".") { put(".") },
            Key("↵", 1.5f) { ime.enter() })
        rows = out
        requestLayout(); invalidate()
    }

    private fun keyHeight() = num("h", 48) * dp

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val height = rows.size * keyHeight() + num("y", 0) * dp
        setMeasuredDimension(MeasureSpec.getSize(widthSpec), height.toInt())
    }

    private fun place() {
        val total = width * num("w", 100) / 100f
        val left = (width - total) * num("x", 50) / 100f
        rows.forEachIndexed { r, row ->
            val unit = total / maxOf(10f, row.sumOf { it.weight.toDouble() }.toFloat())
            var x = left + (total - unit * row.sumOf { it.weight.toDouble() }.toFloat()) / 2
            for (k in row) {
                k.box.set(x, r * keyHeight(), x + unit * k.weight, (r + 1) * keyHeight())
                x += unit * k.weight
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        place()
        canvas.drawColor(Color.rgb(20, 20, 22))
        for (k in rows.flatten()) {
            paint.style = Paint.Style.FILL
            paint.color = if (k === down) Color.rgb(230, 126, 34) else Color.rgb(48, 48, 52)
            canvas.drawRoundRect(k.box.left + 2 * dp, k.box.top + 3 * dp, k.box.right - 2 * dp,
                k.box.bottom - 3 * dp, 7 * dp, 7 * dp, paint)
            paint.color = Color.WHITE
            paint.textSize = (if (k.label.length > 1) 13 else 21) * dp
            canvas.drawText(k.label, k.box.centerX(), k.box.centerY() - (paint.ascent() + paint.descent()) / 2, paint)
        }
        if (dragged && path.size > 1) {
            paint.color = Color.rgb(230, 126, 34); paint.style = Paint.Style.STROKE; paint.strokeWidth = 5 * dp
            val line = Path().apply { moveTo(path[0].x, path[0].y); path.drop(1).forEach { lineTo(it.x, it.y) } }
            canvas.drawPath(line, paint)
        }
    }

    private fun isLetter(k: Key?) = k != null && k.label.length == 1 && k.label[0].isLetter()

    private fun press(x: Float, y: Float) {
        down = rows.flatten().firstOrNull { it.box.contains(x, y) }
        startX = x; startY = y; lastX = x; dragged = false
        path.clear(); path.add(PointF(x, y))
        if (down != null) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        if (down?.label == "⌫") postDelayed(repeat, 380)
    }

    private fun release() {
        removeCallbacks(repeat)
        val k = down ?: return
        down = null
        when {
            !dragged -> k.run()
            k.label == "⌫" && startX - lastX > 36 * dp -> ime.deleteWord()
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
        val k = down ?: return
        val far = hypot(x - startX, y - startY) > 18 * dp
        if (k.label == "space") {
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
        } else if (isLetter(k) && !secret && !ctrl && store.getBoolean("swipe", true)) {
            if (far) dragged = true
            path.add(PointF(x, y))
        }
    }

    private fun resample(p: List<PointF>, n: Int = 24): List<PointF> {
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
        val words = (ime.learned() + WORDS).distinct()
        val best = words.mapIndexedNotNull { rank, word ->
            val points = word.mapNotNull { centers[it] }
            if (points.size < 2 || gap(points.first(), swipe.first()) > 1.3f ||
                gap(points.last(), swipe.last()) > 1.3f) return@mapIndexedNotNull null
            val shape = resample(points)
            val miss = swipe.indices.sumOf { gap(swipe[it], shape[it]).toDouble() } / swipe.size
            word to miss - 0.25 * (1 - rank.toDouble() / words.size)
        }.filter { it.second < 1.6 }.sortedBy { it.second }.take(3).map { it.first }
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

## `.github/workflows/apk.yml`
```yaml
name: Build APK
on: [push, workflow_dispatch]
jobs:
  apk:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-java@v4
        with: { distribution: temurin, java-version: 17 }
      - uses: gradle/actions/setup-gradle@v4
        with: { gradle-version: "8.7" }
      - run: gradle assembleDebug
      - uses: actions/upload-artifact@v4
        with:
          name: code-writer-apk
          path: app/build/outputs/apk/debug/app-debug.apk
```

## After the build
1. In GitHub, open Actions, open the latest run and download `code-writer-apk`.
2. Unzip, install the APK, open Code Writer, then tap buttons 1 and 2.
3. Check: tap typing, swipe "hello", swipe left on backspace, drag on space, Tools, Dev, Move.
