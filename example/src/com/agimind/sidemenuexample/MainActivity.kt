package com.agimind.sidemenuexample

import android.app.Activity
import android.os.Bundle
import android.view.View
import com.agimind.widget.SlideHolder

class MainActivity : Activity() {

    private lateinit var slideHolder: SlideHolder

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        slideHolder = findViewById<SlideHolder>(R.id.slideHolder)

        val toggleView: View = findViewById(R.id.textView)
        slideHolder.setOnSlideListener { opened ->
            toggleView.isActivated = opened
        }
        toggleView.setOnClickListener {
            slideHolder.toggle()
        }
    }
}
