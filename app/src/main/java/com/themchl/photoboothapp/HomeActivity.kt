package com.themchl.photoboothapp

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.ImageView
import androidx.appcompat.app.AppCompatActivity

class HomeActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_home)

        val tapOverlay = findViewById<View>(R.id.tapOverlay)
        tapOverlay.setOnClickListener {
            startActivity(Intent(this, PhotoModeSelectionActivity::class.java))
        }
    }
} 