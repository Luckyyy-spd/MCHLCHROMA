# Solutions for Payments Under PHP 100

## Problem
PayMongo has a **PHP 100.00 minimum transaction amount**. You cannot charge less than PHP 100 per transaction.

## Solutions

### Option 1: Adjust Prices to PHP 100 Minimum (Easiest)
- Set all prices to PHP 100.00 minimum
- Or combine multiple photos into one payment

### Option 2: Switch to HitPay (Recommended for Small Amounts)
- **No minimum transaction amount**
- GCash: 2.3% flat rate
- Cards: 3% + ₱15
- No monthly fees
- Website: https://hitpayapp.com

### Option 3: Use Maya Business Direct
- Check if Maya Business allows lower minimums
- May require different integration

### Option 4: Manual Payment (For Retail/Kiosk)
- Accept cash payments
- Or use GCash/Maya QR codes directly (not through gateway)
- Manual verification before allowing camera access

## Quick Fix: Update Prices

Edit `PaymentActivity.kt`:

```kotlin
// Minimum PHP 100.00 for PayMongo
private const val PRICE_SOLO = 10000      // PHP 100.00 (minimum)
private const val PRICE_CLASSIC4 = 10000 // PHP 100.00
private const val PRICE_TRIO = 10000     // PHP 100.00 (minimum)
private const val PRICE_TWINSTRIP = 10000 // PHP 100.00
```

## Recommendation

For retail photobooth with amounts under PHP 100:
1. **Short term**: Increase prices to PHP 100 minimum
2. **Long term**: Consider switching to HitPay or manual payment verification
