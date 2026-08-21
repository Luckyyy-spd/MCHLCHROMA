# USB Print Flow - Detailed Documentation

## Overview
This document describes the complete flow when a user prints via USB connection, including QR code generation and display.

---

## Step-by-Step Flow

### 1. **User Clicks Print Button**
- **Location**: `PhotoPreviewActivity.kt` - `printButton.setOnClickListener`
- **Actions**:
  - Button is disabled (`printButton.isEnabled = false`)
  - Button text changes to "PRINTING..."
  - Transport preference is checked (`PREF_PRINT_TRANSPORT`)
  - If transport is "usb", USB flow begins

### 2. **Image Composition**
- **Location**: `PhotoPreviewActivity.kt` - Line 3947
- **Actions**:
  - `composeFinalFrameAfterEdit()` is called to create the final printable bitmap
  - This includes:
    - Applying any edits (mirror, brightness, etc.)
    - Adding header logo
    - Adding footer text and date
    - Final composited bitmap stored in `finalCompositedBitmap`

### 3. **Validation**
- **Location**: `PhotoPreviewActivity.kt` - Lines 3948-3954
- **Actions**:
  - Checks if `finalCompositedBitmap` is not null
  - If null, shows error toast and re-enables button
  - If valid, proceeds to printing

### 4. **USB Printing (Background Thread)**
- **Location**: `PhotoPreviewActivity.kt` - Line 3955-3956
- **Thread**: `Dispatchers.IO` (background thread)
- **Function**: `printViaUsb(bmp, copiesCount, true, true)`
- **Actions**:
  - Opens USB connection to selected printer
  - Converts bitmap to thermal monochrome format
  - Applies brightness/gamma/contrast adjustments if enabled
  - Sends ESC/POS commands to printer
  - Prints the specified number of copies
  - Cuts paper after printing (if `doCutAfter = true`)
  - Closes USB connection

### 5. **Post-Print Actions (Main Thread)**
- **Location**: `PhotoPreviewActivity.kt` - Lines 3960-3977
- **Thread**: `Dispatchers.Main` (UI thread)
- **Actions**:
  - Re-enables print button
  - Changes button text back to "PRINT"
  - Checks if QR code generation is enabled (`PREF_QR_CODE_ENABLED`)

### 6. **QR Code Generation Flow (If Enabled)**

#### 6a. **Setup Flags**
- **Location**: `PhotoPreviewActivity.kt` - Lines 3966-3967
- **Flags Set**:
  - `shouldAutoShowQRAfterUpload = true` - Auto-show QR when upload completes
  - `shouldReturnHomeAfterQR = false` - Don't return home (USB stays on preview screen)
  - `pendingQRDialog = true` - QR dialog is pending
  - `pendingQRDialogReturnHome = false` - Don't return home after QR

#### 6b. **Show Loading Dialog**
- **Location**: `PhotoPreviewActivity.kt` - Line 3972
- **Function**: `showUploadProgressDialog()`
- **Display**:
  - Dark, low-opacity full-screen overlay
  - Centered text: "Generating QR Code"
  - Animated jumping dots ("...", ".", "..", "...")
  - No modal background, fully transparent
  - Dialog is non-cancelable

#### 6c. **Start Upload Process**
- **Location**: `PhotoPreviewActivity.kt` - Line 3975
- **Function**: `uploadImageToFirebase(gallerySavedBitmap)`
- **Thread**: `Dispatchers.IO` (background thread)
- **Initialization**:
  - Sets `isUploading = true` to prevent multiple uploads
  - Creates timestamp-based filename: `photo_{timestamp}`

### 7. **Upload Process (Background Thread)**

#### 7a. **Image Processing**
- **Location**: `PhotoPreviewActivity.kt` - Lines 929-930
- **Actions**:
  - Creates black & white version using `convertToBlackAndWhite(bitmap)`
  - Gets header logo bitmap using `getHeaderBitmap()`

#### 7b. **Upload Logo (PNG)**
- **Location**: `PhotoPreviewActivity.kt` - Lines 936-942
- **Function**: `firebaseStorageHelper.uploadImage(logoBitmap, null, "${baseFileName}_logo.png")`
- **Format**: PNG (preserves transparency)
- **File**: `photo_{timestamp}_logo.png`

#### 7c. **Upload Colored Image (JPEG)**
- **Location**: `PhotoPreviewActivity.kt` - Lines 944-949
- **Function**: `firebaseStorageHelper.uploadImage(bitmap, null, "${baseFileName}_colored.jpg")`
- **Format**: JPEG, 100% quality
- **File**: `photo_{timestamp}_colored.jpg`

#### 7d. **Upload B&W Image (JPEG)**
- **Location**: `PhotoPreviewActivity.kt` - Lines 951-956
- **Function**: `firebaseStorageHelper.uploadImage(bwBitmap, null, "${baseFileName}_bw.jpg")`
- **Format**: JPEG, 100% quality
- **File**: `photo_{timestamp}_bw.jpg`

#### 7e. **Create HTML Download Page**
- **Location**: `PhotoPreviewActivity.kt` - Lines 958-960
- **Function**: `createDownloadPageHTML(coloredUrl, bwUrl, logoUrl)`
- **Content**:
  - Download links for colored, B&W, and logo images
  - Image previews for colored and B&W photos
  - Copyright notice: "Copyright © lancesamaniego.xyz"
  - Responsive design for mobile/desktop

#### 7f. **Upload HTML Page**
- **Location**: `PhotoPreviewActivity.kt` - Lines 961-966
- **Function**: `firebaseStorageHelper.uploadHTML(htmlContent, "${baseFileName}_downloads.html")`
- **File**: `photo_{timestamp}_downloads.html`
- **Returns**: Public URL to the HTML page

### 8. **QR Code Generation**
- **Location**: `PhotoPreviewActivity.kt` - Lines 968-971
- **Actions**:
  - Stores HTML URL in `downloadUrl`
  - Generates QR code bitmap using `QRCodeGenerator.generateQRCode(htmlUrl, 512)`
  - Stores QR bitmap in `qrCodeBitmap`
  - Logs success message

### 9. **Show QR Code Dialog (Main Thread)**
- **Location**: `PhotoPreviewActivity.kt` - Lines 975-997
- **Thread**: `Dispatchers.Main` (UI thread)
- **Actions**:
  - Stops animated dots animation
  - Checks if QR dialog should be shown (`pendingQRDialog || shouldAutoShowQRAfterUpload`)
  - Resets all flags:
    - `pendingQRDialog = false`
    - `pendingQRDialogReturnHome = false`
    - `shouldAutoShowQRAfterUpload = false`
    - `shouldReturnHomeAfterQR = false`
  - Dismisses loading dialog
  - Calls `showQRCodeDialogInternalNow(returnHome = false)`

### 10. **Display QR Code Dialog**
- **Location**: `PhotoPreviewActivity.kt` - Lines 1388-1445
- **Function**: `showQRCodeDialogInternalNow(returnToHome = false)`
- **Display**:
  - QR code image (400dp × 400dp)
  - Instruction text: "Scan to download your photos."
  - "Close" button
  - **Note**: For USB, `returnToHome = false`, so closing dialog does NOT return to home screen
  - User stays on preview screen after closing

### 11. **Error Handling**

#### 11a. **Upload Failure**
- **Location**: `PhotoPreviewActivity.kt` - Lines 1001-1023
- **Actions**:
  - Stops animation
  - Shows error dialog with specific failure message
  - User can dismiss and retry

#### 11b. **Exception Handling**
- **Location**: `PhotoPreviewActivity.kt` - Lines 1025-1037
- **Actions**:
  - Logs error to Logcat
  - Shows error dialog with exception message
  - User can dismiss

#### 11c. **Finally Block**
- **Location**: `PhotoPreviewActivity.kt` - Lines 1034-1036
- **Actions**:
  - Sets `isUploading = false` to allow future uploads

---

## Key Variables and Flags

| Variable | Type | Purpose |
|----------|------|---------|
| `isUploading` | Boolean | Prevents multiple simultaneous uploads |
| `pendingQRDialog` | Boolean | Indicates QR dialog should be shown when upload completes |
| `pendingQRDialogReturnHome` | Boolean | Whether to return home after QR dialog (USB = false) |
| `shouldAutoShowQRAfterUpload` | Boolean | Auto-show QR after upload completes |
| `shouldReturnHomeAfterQR` | Boolean | Whether to return home after showing QR (USB = false) |
| `qrCodeBitmap` | Bitmap? | Generated QR code image |
| `downloadUrl` | String? | URL to the HTML download page |
| `gallerySavedBitmap` | Bitmap? | The bitmap saved to gallery (used for upload) |
| `finalCompositedBitmap` | Bitmap? | Final printable bitmap with all edits |

---

## Threading Model

1. **UI Thread (Main)**: Button clicks, dialog display, UI updates
2. **IO Thread (Background)**: USB printing, image processing, Firebase uploads

**Key Points**:
- USB printing happens on IO thread (doesn't block UI)
- Upload happens on IO thread (doesn't block UI)
- All UI updates (dialogs, button states) happen on Main thread
- Coroutines (`GlobalScope.launch`) are used for async operations

---

## State Transitions

```
[User on Preview Screen]
    ↓
[Click Print Button]
    ↓
[Button Disabled, Text = "PRINTING..."]
    ↓
[Compose Final Frame]
    ↓
[Print via USB (Background)]
    ↓
[Print Complete]
    ↓
[Button Enabled, Text = "PRINT"]
    ↓
[If QR Enabled]
    ↓
[Show "Generating QR Code" Dialog]
    ↓
[Start Upload (Background)]
    ↓
[Upload: Logo → Colored → B&W → HTML]
    ↓
[Generate QR Code]
    ↓
[Upload Complete]
    ↓
[Dismiss Loading Dialog]
    ↓
[Show QR Code Dialog]
    ↓
[User Closes QR Dialog]
    ↓
[Stay on Preview Screen] ← USB does NOT return home
```

---

## Differences from Bluetooth Flow

| Aspect | USB | Bluetooth |
|--------|-----|-----------|
| Return Home | ❌ No | ✅ Yes |
| `shouldReturnHomeAfterQR` | `false` | `true` |
| `pendingQRDialogReturnHome` | `false` | `true` |
| After QR Dialog | Stays on preview | Returns to home screen |

---

## Notes

1. **QR Code Disabled**: If `PREF_QR_CODE_ENABLED = false`, steps 6-10 are skipped entirely
2. **Upload Failure**: If upload fails, user sees error dialog but can still use the app normally
3. **No Internet**: If there's no internet, upload will fail and error dialog will be shown
4. **Multiple Prints**: Each print triggers a new upload with a unique timestamp-based filename
5. **Gallery Bitmap**: The upload uses `gallerySavedBitmap` (the original saved image), not `finalCompositedBitmap` (which includes print-specific formatting)



