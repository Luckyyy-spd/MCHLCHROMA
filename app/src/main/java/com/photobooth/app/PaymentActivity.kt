package com.photobooth.app

import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.FormBody
import org.json.JSONObject
import java.io.IOException
import java.util.Hashtable
import java.util.concurrent.TimeUnit

class PaymentActivity : AppCompatActivity() {
    
    companion object {
        // HitPay API Configuration
        // TODO: Replace with your HitPay API Key from dashboard
        private val HITPAY_API_KEY = BuildConfig.HITPAY_API_KEY
        private const val HITPAY_API_URL = "https://api.hit-pay.com/v1"
        
        // Use HitPay instead of PayMongo (allows amounts under PHP 100)
        private const val USE_HITPAY = true // Set to false to use PayMongo
        
        // PayMongo payments are now handled via Firebase Cloud Functions (server-side proxy).
        // The secret key is stored in Firebase Functions config, NOT in the app.
        // To set it up: firebase functions:config:set paymongo.secret_key="sk_live_YOUR_KEY"
        
        // TODO: Replace with your deployed Cloud Function URLs after running:
        //       firebase deploy --only functions
        // The URLs will look like: https://us-central1-YOUR-PROJECT.cloudfunctions.net/createPayment
        private const val CLOUD_FUNCTION_CREATE_PAYMENT = "https://us-central1-the-receipt-photobooth.cloudfunctions.net/createPayment"
        private const val CLOUD_FUNCTION_CHECK_PAYMENT = "https://us-central1-the-receipt-photobooth.cloudfunctions.net/checkPayment"
        
        // Pricing in centavos (PHP × 100)
        // ✅ HitPay allows ANY amount (no minimum like PayMongo)
        // You can set any price you want!
        private const val PRICE_SOLO = 5000      // PHP 50.00 ✅ Works with HitPay
        private const val PRICE_CLASSIC4 = 10000 // PHP 100.00
        private const val PRICE_TRIO = 7500      // PHP 75.00 ✅ Works with HitPay
        private const val PRICE_TWINSTRIP = 10000 // PHP 100.00
        
        // Examples - all work with HitPay:
        // private const val PRICE_SOLO = 3000      // PHP 30.00 ✅
        // private const val PRICE_SOLO = 2500      // PHP 25.00 ✅
        // private const val PRICE_SOLO = 1000      // PHP 10.00 ✅
        
        const val EXTRA_PHOTO_MODE = "photo_mode"
        const val EXTRA_LAYOUT_MODE = "layout_mode"
    }
    
    private lateinit var paymentStatusText: TextView
    private lateinit var proceedButton: Button
    private lateinit var qrCodeImageView: ImageView
    private var photoMode: Int = 1
    private var layoutMode: String = "single"
    private var paymentAmount: Int = 0
    private var paymentIntentId: String? = null
    private var isPaymentConfirmed: Boolean = false
    private var paymentLinkUrl: String? = null
    
    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()
    
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_payment)
        
        // Get photo mode and layout from intent
        photoMode = intent.getIntExtra(EXTRA_PHOTO_MODE, 1)
        layoutMode = intent.getStringExtra(EXTRA_LAYOUT_MODE) ?: "single"
        
        // Set payment amount based on layout
        paymentAmount = when (layoutMode) {
            "single" -> PRICE_SOLO
            "2x2" -> PRICE_CLASSIC4
            "trio" -> PRICE_TRIO
            "4x2" -> PRICE_TWINSTRIP
            else -> PRICE_SOLO
        }
        
        paymentStatusText = findViewById(R.id.paymentStatusText)
        proceedButton = findViewById(R.id.proceedButton)
        qrCodeImageView = findViewById(R.id.qrCodeImageView)
        
        val amountText = findViewById<TextView>(R.id.amountText)
        amountText.text = "Amount: ₱${String.format("%.2f", paymentAmount / 100.0)}"
        
        val layoutText = findViewById<TextView>(R.id.layoutText)
        layoutText.text = "Layout: ${getLayoutName(layoutMode)}"
        
        proceedButton.isEnabled = false
        proceedButton.setOnClickListener {
            if (isPaymentConfirmed) {
                proceedToCamera()
            } else {
                Toast.makeText(this, "Please complete payment first", Toast.LENGTH_SHORT).show()
            }
        }
        
        // Start payment process
        createPaymentIntent()
    }
    
    private fun getLayoutName(layout: String): String {
        return when (layout) {
            "single" -> "Solo Frame"
            "2x2" -> "Classic 4"
            "trio" -> "Trio Shot"
            "4x2" -> "Twin Strip"
            else -> layout
        }
    }
    
    private fun createPaymentIntent() {
        paymentStatusText.text = "Creating payment..."
        proceedButton.isEnabled = false
        
        if (USE_HITPAY) {
            createHitPayPayment()
        } else {
            createPayMongoPayment()
        }
    }
    
    private fun createHitPayPayment() {
        CoroutineScope(Dispatchers.IO).launch {
            try {
                // HitPay API - Create Payment Request
                val formBody = FormBody.Builder()
                    .add("amount", (paymentAmount / 100.0).toString())
                    .add("currency", "PHP")
                    .add("name", "Photobooth: ${getLayoutName(layoutMode)}")
                    .add("redirect_url", "hitpay://payment") // Custom scheme for app
                    .add("webhook", "https://your-webhook-url.com/payment") // Optional: for server-side verification
                    .add("payment_methods[]", "gcash_qr")
                    .add("payment_methods[]", "qrph_netbank")
                    .add("payment_methods[]", "card")
                    .build()
                
                val request = Request.Builder()
                    .url("$HITPAY_API_URL/payment-requests")
                    .post(formBody)
                    .addHeader("X-BUSINESS-API-KEY", HITPAY_API_KEY)
                    .addHeader("Content-Type", "application/x-www-form-urlencoded")
                    .build()
                
                val response = client.newCall(request).execute()
                val responseBody = response.body?.string()
                
                withContext(Dispatchers.Main) {
                    if (response.isSuccessful && responseBody != null) {
                        val jsonResponse = JSONObject(responseBody)
                        paymentIntentId = jsonResponse.getString("id")
                        val paymentUrl = jsonResponse.getString("url")
                        paymentLinkUrl = paymentUrl
                        
                        // Generate and display QR code
                        generateAndDisplayQRCode(paymentUrl)
                        openPaymentCheckout(paymentUrl)
                    } else {
                        val errorMsg = responseBody ?: response.message
                        paymentStatusText.text = "Payment setup failed.\n\nError: $errorMsg\n\nPlease check your HitPay API key."
                        Toast.makeText(this@PaymentActivity, "Error: ${response.message}", Toast.LENGTH_LONG).show()
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    paymentStatusText.text = "Error: ${e.message}\n\nPlease check your internet connection."
                    Toast.makeText(this@PaymentActivity, "Error: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }
    
    /**
     * Creates a PayMongo payment via Firebase Cloud Functions proxy.
     * The PayMongo secret key lives on the server, NOT in this app.
     */
    private fun createPayMongoPayment() {
        CoroutineScope(Dispatchers.IO).launch {
            try {
                // Call our Cloud Function proxy instead of PayMongo directly
                val json = JSONObject().apply {
                    put("amount", paymentAmount)
                    put("currency", "PHP")
                    put("description", "Photobooth: ${getLayoutName(layoutMode)}")
                }
                
                val requestBody = json.toString().toRequestBody("application/json".toMediaType())
                val request = Request.Builder()
                    .url(CLOUD_FUNCTION_CREATE_PAYMENT)
                    .post(requestBody)
                    .addHeader("Content-Type", "application/json")
                    .build()
                
                val response = client.newCall(request).execute()
                val responseBody = response.body?.string()
                
                withContext(Dispatchers.Main) {
                    if (response.isSuccessful && responseBody != null) {
                        val jsonResponse = JSONObject(responseBody)
                        paymentIntentId = jsonResponse.getString("id")
                        val checkoutUrl = jsonResponse.getString("checkoutUrl")
                        paymentLinkUrl = checkoutUrl
                        
                        generateAndDisplayQRCode(checkoutUrl)
                        openPaymentCheckout(checkoutUrl)
                    } else {
                        val errorMsg = responseBody ?: response.message
                        paymentStatusText.text = "Payment setup failed.\n\nError: $errorMsg\n\nPlease check your Cloud Functions deployment."
                        Toast.makeText(this@PaymentActivity, "Error: ${response.message}", Toast.LENGTH_LONG).show()
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    paymentStatusText.text = "Error: ${e.message}\n\nPlease check your internet connection."
                    Toast.makeText(this@PaymentActivity, "Error: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }
    
    private fun generateAndDisplayQRCode(url: String) {
        try {
            val qrCodeBitmap = generateQRCode(url, 600, 600)
            qrCodeImageView.setImageBitmap(qrCodeBitmap)
            qrCodeImageView.visibility = android.view.View.VISIBLE
        } catch (e: Exception) {
            e.printStackTrace()
            Toast.makeText(this, "Error generating QR code: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }
    
    private fun generateQRCode(text: String, width: Int, height: Int): Bitmap {
        val hints = Hashtable<EncodeHintType, Any>()
        hints[EncodeHintType.CHARACTER_SET] = "UTF-8"
        hints[EncodeHintType.ERROR_CORRECTION] = ErrorCorrectionLevel.H
        hints[EncodeHintType.MARGIN] = 1
        
        val writer = QRCodeWriter()
        val bitMatrix = writer.encode(text, BarcodeFormat.QR_CODE, width, height, hints)
        
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.RGB_565)
        for (x in 0 until width) {
            for (y in 0 until height) {
                bitmap.setPixel(x, y, if (bitMatrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
            }
        }
        
        return bitmap
    }
    
    private fun openPaymentCheckout(checkoutUrl: String) {
        paymentStatusText.text = "Scan QR code to pay\n\nAccepted: GCash • Maya • Credit/Debit Cards"
        
        // Start checking payment status
        checkPaymentStatus()
    }
    
    private fun showPaymentInstructions(checkoutUrl: String) {
        // Optional: Show instructions dialog
        // For retail/kiosk, QR code is displayed, so dialog may not be needed
    }
    
    private fun checkPaymentStatus() {
        if (paymentIntentId == null) return
        
        if (USE_HITPAY) {
            checkHitPayStatus()
        } else {
            checkPayMongoStatus()
        }
    }
    
    private fun checkHitPayStatus() {
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val request = Request.Builder()
                    .url("$HITPAY_API_URL/payment-requests/$paymentIntentId")
                    .get()
                    .addHeader("X-BUSINESS-API-KEY", HITPAY_API_KEY)
                    .build()
                
                val response = client.newCall(request).execute()
                val responseBody = response.body?.string()
                
                withContext(Dispatchers.Main) {
                    if (response.isSuccessful && responseBody != null) {
                        val jsonResponse = JSONObject(responseBody)
                        val status = jsonResponse.getString("status")
                        
                        when (status) {
                            "completed" -> {
                                isPaymentConfirmed = true
                                paymentStatusText.text = "Payment successful! ✓\n\nYou can now proceed to take photos."
                                proceedButton.isEnabled = true
                                proceedButton.text = "Proceed to Camera"
                            }
                            "pending" -> {
                                paymentStatusText.text = "Scan QR code to pay\n\nChecking payment status..."
                                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                                    checkPaymentStatus()
                                }, 3000)
                            }
                            "failed", "cancelled" -> {
                                paymentStatusText.text = "Payment $status. Please try again."
                                proceedButton.isEnabled = false
                            }
                            else -> {
                                paymentStatusText.text = "Status: $status\n\nChecking..."
                                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                                    checkPaymentStatus()
                                }, 3000)
                            }
                        }
                    } else {
                        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                            checkPaymentStatus()
                        }, 5000)
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                        checkPaymentStatus()
                    }, 5000)
                }
            }
        }
    }
    
    /**
     * Checks PayMongo payment status via Firebase Cloud Functions proxy.
     * The PayMongo secret key lives on the server, NOT in this app.
     */
    private fun checkPayMongoStatus() {
        CoroutineScope(Dispatchers.IO).launch {
            try {
                // Call our Cloud Function proxy instead of PayMongo directly
                val json = JSONObject().apply {
                    put("paymentId", paymentIntentId)
                }
                
                val requestBody = json.toString().toRequestBody("application/json".toMediaType())
                val request = Request.Builder()
                    .url(CLOUD_FUNCTION_CHECK_PAYMENT)
                    .post(requestBody)
                    .addHeader("Content-Type", "application/json")
                    .build()
                
                val response = client.newCall(request).execute()
                val responseBody = response.body?.string()
                
                withContext(Dispatchers.Main) {
                    if (response.isSuccessful && responseBody != null) {
                        val jsonResponse = JSONObject(responseBody)
                        val status = jsonResponse.getString("status")
                        
                        when (status) {
                            "paid" -> {
                                isPaymentConfirmed = true
                                paymentStatusText.text = "Payment successful! ✓\n\nYou can now proceed to take photos."
                                proceedButton.isEnabled = true
                                proceedButton.text = "Proceed to Camera"
                            }
                            "unpaid" -> {
                                paymentStatusText.text = "Scan QR code to pay\n\nChecking payment status..."
                                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                                    checkPaymentStatus()
                                }, 3000)
                            }
                            "archived" -> {
                                paymentStatusText.text = "Payment link expired. Please try again."
                                proceedButton.isEnabled = false
                            }
                            else -> {
                                paymentStatusText.text = "Status: $status\n\nChecking..."
                                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                                    checkPaymentStatus()
                                }, 3000)
                            }
                        }
                    } else {
                        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                            checkPaymentStatus()
                        }, 5000)
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                        checkPaymentStatus()
                    }, 5000)
                }
            }
        }
    }
    
    private fun proceedToCamera() {
        val intent = Intent(this, PhotoBoothActivity::class.java)
        intent.putExtra("photoMode", photoMode)
        intent.putExtra("layoutMode", layoutMode)
        intent.putExtra("paymentConfirmed", true)
        startActivity(intent)
        finish()
    }
    
    override fun onBackPressed() {
        // Prevent going back without payment
        Toast.makeText(this, "Please complete payment to continue", Toast.LENGTH_SHORT).show()
    }
}
