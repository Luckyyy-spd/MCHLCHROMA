package com.themchl.photoboothapp

import android.graphics.BitmapFactory
import android.os.Bundle
import android.widget.Button
import android.widget.ImageView
import androidx.appcompat.app.AppCompatActivity

class PhotoPreviewActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_photo_preview)

        val imageView = findViewById<ImageView>(R.id.capturedImageView)
        val retakeButton = findViewById<Button>(R.id.retakeButton)
//        val saveButton = findViewById<Button>(R.id.saveButton)

        val photoPath = intent.getStringExtra("photoPath")
        if (photoPath != null) {
            val bitmap = BitmapFactory.decodeFile(photoPath)
            imageView.setImageBitmap(bitmap)
        }

        retakeButton.setOnClickListener {
            finish() // Go back to camera
        }
//        saveButton.setOnClickListener {
//            // For now, just go back to home
//            finishAffinity()
//        }
    }
} 