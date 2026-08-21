# HitPay Setup Guide for MCHLV2P Photobooth App

## Why HitPay?
- ✅ **No minimum transaction amount** (unlike PayMongo's PHP 100 minimum)
- ✅ Supports GCash, Maya, QR Ph, Cards
- ✅ 2.3% flat rate for GCash
- ✅ No monthly fees
- ✅ Perfect for amounts under PHP 100

## Step 1: Create HitPay Account

1. Go to https://hitpayapp.com/ph
2. Sign up for an account
3. Complete business verification (similar to PayMongo)
4. Get your API key from dashboard

## Step 2: Get API Key

1. Login to HitPay Dashboard
2. Go to **Settings** → **API Keys**
3. Copy your **API Key** (starts with something like `xxxxx...`)
4. This is your `X-BUSINESS-API-KEY`

## Step 3: Configure App

Edit `PaymentActivity.kt` and replace:
```kotlin
private const val HITPAY_API_KEY = "YOUR_API_KEY_HERE"
```

## Step 4: Test

1. Use HitPay sandbox for testing
2. Test with small amounts (PHP 10, 25, 50, etc.)
3. Verify QR code generation works
4. Test payment confirmation

## API Endpoints

- **Create Payment**: `POST https://api.hit-pay.com/v1/payment-requests`
- **Check Status**: `GET https://api.hit-pay.com/v1/payment-requests/{id}`
- **Webhook**: Configure in dashboard for payment notifications

## Pricing

- GCash: 2.3% flat rate
- Cards: 3% + ₱15 per transaction
- No setup or monthly fees

## Support

- Docs: https://docs.hitpayapp.com
- Support: support@hit-pay.com
