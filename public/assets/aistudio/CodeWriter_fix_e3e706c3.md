# Fix: button 1 is hidden behind the title bar

## STRICT RULES for Google AI Studio
Make only the two changes below. Do not add, remove, restyle or "improve" anything else. Do not touch the keyboard files or Gradle files. If the build fails, quote the error and ask.

## Change 1: `app/src/main/AndroidManifest.xml`
Replace
```xml
android:theme="@android:style/Theme.DeviceDefault"
```
with
```xml
android:theme="@android:style/Theme.DeviceDefault.NoActionBar"
```

## Change 2: replace all of `app/src/main/java/app/panga/codewriter/MainActivity.kt`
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
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(48, 48, 48, 48) }
        fun button(text: String, run: () -> Unit) =
            box.addView(Button(this).apply { this.text = text; setOnClickListener { run() } })
        button("1. Turn on Code Writer") { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
        button("2. Choose Code Writer") {
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
        }
        box.addView(EditText(this).apply { hint = "Try typing here"; minLines = 4 })

        val scroll = ScrollView(this).apply {
            clipToPadding = true
            addView(box)
            setOnApplyWindowInsetsListener { view, insets ->
                view.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
                insets
            }
        }
        setContentView(scroll)
    }
}
```
