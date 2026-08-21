# PayMongo Quick Start Guide for MCHLV2P

## ✅ What's Already Done

1. ✅ PaymentActivity created
2. ✅ Dependencies added (OkHttp, Gson)
3. ✅ Navigation updated (PhotoModeSelection → Payment → Camera)
4. ✅ Payment layout created
5. ✅ AndroidManifest updated

## 🚀 Setup Steps

### Step 1: Get PayMongo API Key

1. Go to https://paymongo.com and sign up
2. Login to dashboard: https://dashboard.paymongo.com
3. Go to **Settings** → **API Keys**
4. Copy your **Public Key** (starts with `pk_test_` for testing)

### Step 2: Configure API Key

Open `PaymentActivity.kt` and replace:

```kotlin
private const val PAYMONGO_PUBLIC_KEY = "pk_test_YOUR_PUBLIC_KEY_HERE"
```

With your actual public key:

```kotlin
private const val PAYMONGO_PUBLIC_KEY = "pk_test_abc123xyz..." // Your actual key
```

### Step 3: Set Your Prices

Edit the prices in `PaymentActivity.kt`:

```kotlin
private const val PRICE_SOLO = 5000      // PHP 50.00 (in centavos)
private const val PRICE_CLASSIC4 = 10000 // PHP 100.00
private const val PRICE_TRIO = 7500      // PHP 75.00
private const val PRICE_TWINSTRIP = 10000 // PHP 100.00
```

### Step 4: Test Payment

1. Build and run the app
2. Select a photo layout
3. Payment screen appears
4. For testing, use PayMongo test cards: https://developers.paymongo.com/docs/testing

## 📱 How It Works

1. **User selects layout** → PhotoModeSelectionActivity
2. **Payment screen** → PaymentActivity creates Payment Intent
3. **Payment processing** → Checks status every 3 seconds
4. **Payment confirmed** → "Proceed to Camera" button enabled
5. **Camera opens** → PhotoBoothActivity (payment verified)

## 🔧 For Production

### Before Going Live:

1. **Complete Business Verification** on PayMongo
2. **Switch to Live Keys**:
   ```kotlin
   private const val PAYMONGO_PUBLIC_KEY = "pk_live_YOUR_LIVE_KEY"
   ```
3. **Test thoroughly** with real payments
4. **Consider backend server** for better security (optional)

### Recommended: Add Backend Server

For better security, create a simple backend that:
- Stores Secret Key securely
- Creates Payment Intents
- Verifies webhooks
- Returns payment status to app

## 🎯 Current Implementation

- ✅ Direct API calls from Android (works for retail/kiosk)
- ✅ Payment status polling (checks every 3 seconds)
- ✅ Supports GCash, Maya, Cards
- ⚠️ Public Key in app (acceptable for retail, but backend is better)

## 📞 Support

- PayMongo Docs: https://developers.paymongo.com
- Test Cards: https://developers.paymongo.com/docs/testing
- Support: support@paymongo.com

## 🐛 Troubleshooting

**Payment not working?**
- Check API key is correct
- Verify internet connection
- Check PayMongo dashboard for errors
- Ensure amount is in centavos (PHP × 100)

**Payment stuck?**
- Check payment status in PayMongo dashboard
- Verify payment method was completed
- Try canceling and starting new payment
