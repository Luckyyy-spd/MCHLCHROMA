# PayMongo Setup Guide for MCHLV2P Photobooth App

## Step 1: Create PayMongo Account

1. Go to https://paymongo.com
2. Sign up for an account
3. Complete business verification (required for production)
4. Get your API keys:
   - **Secret Key** (starts with `sk_`) - Keep this secure, use on backend only
   - **Public Key** (starts with `pk_`) - Safe to use in mobile app

## Step 2: Get API Keys

1. Login to PayMongo Dashboard
2. Go to **Settings** → **API Keys**
3. Copy your **Public Key** (pk_test_... for testing, pk_live_... for production)
4. Copy your **Secret Key** (sk_test_... for testing, sk_live_... for production)

## Step 3: Configure App

### For Testing (Development):
- Use `pk_test_...` public key
- Payment amounts are in **centavos** (PHP × 100)
- Example: PHP 50.00 = 5000 centavos

### For Production:
- Use `pk_live_...` public key
- Complete business verification first
- Test thoroughly before going live

## Step 4: Payment Flow

```
User selects photo mode → PaymentActivity → PayMongo checkout → 
Payment confirmed → PhotoBoothActivity (camera enabled)
```

## Step 5: Pricing Configuration

Edit `PaymentActivity.kt` to set your prices:
- Solo: PHP 50.00 = 5000 centavos
- Classic 4: PHP 100.00 = 10000 centavos
- Trio: PHP 75.00 = 7500 centavos
- Twin Strip: PHP 100.00 = 10000 centavos

## Security Notes

⚠️ **IMPORTANT**: 
- Never put Secret Key in the Android app
- Public Key is safe to use in app
- For production, consider using a backend server to create payment intents
- Current implementation uses Public Key directly (works for retail/kiosk use)

## Testing

1. Use PayMongo test cards: https://developers.paymongo.com/docs/testing
2. Test GCash/Maya with test accounts
3. Verify payment confirmation works
4. Test payment failure scenarios

## Support

- PayMongo Docs: https://developers.paymongo.com
- API Reference: https://developers.paymongo.com/reference
- Support: support@paymongo.com
