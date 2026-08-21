# MCHLV2P - Preview Performance Fix

## Issue
"Preparing preview took too long" - ANR (Application Not Responding) dialog appears because bitmap decoding happens on the main thread in `onCreate`.

## Root Cause
In `PhotoPreviewActivity.onCreate()` (around line 7505-8176), multiple calls to `decodeBitmapWithExifOrientation()` are made synchronously on the main thread:

- Line 7505: First photo decode
- Line 7538: 2x2 grid decodes (4 images)
- Line 7575-7576: Duo layout (2 images)
- Line 7599-7601: Trio layout (3 images)
- Line 7636: 4x2 layout (4 images)

These are **blocking the main thread**, causing Android to show "App Isn't Responding" dialog.

## Partial Fix Applied
Started wrapping the bitmap loading in `GlobalScope.launch(Dispatchers.IO)` at line 7507, but the block is very large (~700 lines) and contains both background work and UI updates mixed together.

## Recommended Complete Fix

### Option 1: Use lifecycleScope with proper threading (Recommended)
```kotlin
// In onCreate, around line 7500
lifecycleScope.launch {
    // Decode bitmaps in background
    val displayBitmap = withContext(Dispatchers.IO) {
        firstPath?.let { decodeBitmapWithExifOrientation(it, mirrorHorizontally = true) }
    }
    
    if (displayBitmap != null) {
        // Process bitmap in background
        val previewBitmap = withContext(Dispatchers.IO) {
            // All the bitmap composition work here
            createPreviewForLayout(displayBitmap, layoutMode, photoPaths)
        }
        
        // Update UI on main thread (automatically happens in lifecycleScope.launch)
        imageView.setImageBitmap(previewBitmap)
        updatePreviewViews()
        refreshFooterPreviewUI()
    }
}
```

### Option 2: Show loading dialog while preparing
```kotlin
// Show loading immediately
val loadingDialog = ProgressDialog(this).apply {
    setMessage("Preparing preview...")
    setCancelable(false)
    show()
}

lifecycleScope.launch {
    try {
        // Bitmap work in background
        val result = withContext(Dispatchers.IO) {
            preparePreviews()
        }
        
        // Update UI
        displayPreviews(result)
    } finally {
        loadingDialog.dismiss()
    }
}
```

### Option 3: Reuse already-loaded bitmaps
If the bitmaps are already loaded in `PhotoBoothActivity`, pass them as Parcelable or save to temp files and reuse them instead of decoding again.

## Quick Workaround (Already Applied)
Wrapped the entire block in `GlobalScope.launch(Dispatchers.IO)` starting at line 7507. However, this approach has issues:
- Mixed background/UI work makes it fragile
- `GlobalScope` is deprecated (use `lifecycleScope` instead)
- Some UI operations might still run on background thread

## Testing
After applying fixes, test by:
1. Taking multiple photos (especially 2x2 or 4x2 layouts)
2. Watch Logcat for timing: `PhotoPreviewActivity: Preview prepared in XXXms`
3. Should complete in < 2000ms to avoid ANR

## Files Modified
- `app/src/main/java/com/photobooth/app/PhotoPreviewActivity.kt` - Line 7507

## Next Steps
1. Replace `GlobalScope` with `lifecycleScope`
2. Properly separate IO and UI operations
3. Add loading indicator for better UX
4. Consider caching decoded bitmaps
