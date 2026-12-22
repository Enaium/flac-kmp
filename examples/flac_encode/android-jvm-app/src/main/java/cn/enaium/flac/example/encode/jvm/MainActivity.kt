package cn.enaium.flac.example.encode.jvm

import android.app.Activity
import android.os.Bundle
import android.widget.ScrollView
import android.widget.TextView
import cn.enaium.flac.example.encode.runEncodeExample

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val output = try {
            runEncodeExample()
        } catch (t: Throwable) {
            "ERROR: $t"
        }
        val view = TextView(this).apply {
            textSize = 12f
            setPadding(32, 32, 32, 32)
            setTextIsSelectable(true)
            text = output
        }
        setContentView(ScrollView(this).apply { addView(view) })
    }
}
