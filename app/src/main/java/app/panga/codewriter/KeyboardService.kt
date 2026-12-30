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
