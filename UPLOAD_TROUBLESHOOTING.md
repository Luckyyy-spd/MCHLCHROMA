# Upload Troubleshooting Guide

## Common Upload Failure Reasons

### 1. Firebase Storage Rules (Most Common)

**Problem:** Firebase Storage rules might be blocking unauthenticated uploads.

**Solution:** Check your Firebase Storage rules in Firebase Console:
1. Go to [Firebase Console](https://console.firebase.google.com/)
2. Select your project: `the-receipt-photobooth`
3. Go to **Storage** → **Rules**
4. Make sure you have rules that allow uploads:

```javascript
rules_version = '2';
service firebase.storage {
  match /b/{bucket}/o {
    match /photobooth/{allPaths=**} {
      allow read: if true;  // Public read
      allow write: if true;  // Allow unauthenticated uploads (for testing)
    }
  }
}
```

**For Production:** Use more secure rules:
```javascript
rules_version = '2';
service firebase.storage {
  match /b/{bucket}/o {
    match /photobooth/{allPaths=**} {
      allow read: if true;
      allow write: if request.resource.size < 5 * 1024 * 1024  // Max 5MB
                   && request.resource.contentType.matches('image/.*');
    }
  }
}
```

### 2. Check Logcat for Specific Errors

**How to check:**
1. Open Android Studio
2. Connect your device/emulator
3. Go to **Logcat** tab
4. Filter by tag: `FirebaseStorageHelper` or `PhotoPreviewActivity`
5. Look for error messages

**Common error messages:**
- `Permission denied` → Storage rules issue
- `Network error` → Internet connection issue
- `Bucket not found` → Firebase configuration issue
- `Unauthenticated` → Authentication required (but we're not using auth)

### 3. Verify Firebase Configuration

**Check these files:**
1. `app/google-services.json` - Should exist and have correct project ID
2. `app/build.gradle.kts` - Should have `com.google.gms.google-services` plugin
3. `AndroidManifest.xml` - Should have `INTERNET` permission

### 4. Test Network Connection

**Check if device has internet:**
- Try opening a browser on the device
- Check if other apps can access internet
- Try uploading on a different network (WiFi vs Mobile data)

### 5. Check Firebase Storage Bucket

**Verify bucket exists:**
1. Go to Firebase Console → Storage
2. Check if bucket `the-receipt-photobooth.firebasestorage.app` exists
3. Check if Storage is enabled for your project

### 6. Check File Size

**Current limits:**
- Images are resized to max 2000px
- Compression quality: 75%
- Typical file size: 500KB - 2MB

**If files are too large:**
- Check Logcat for size-related errors
- Reduce `maxDimension` in `FirebaseStorageHelper.kt`
- Reduce compression quality (currently 75%)

## Debugging Steps

1. **Enable detailed logging:**
   - Check Logcat for `FirebaseStorageHelper` logs
   - Look for "Starting upload...", "Upload task completed", etc.

2. **Test with a simple upload:**
   - Try uploading a small test image manually
   - Check Firebase Console → Storage to see if file appears

3. **Check error dialog:**
   - The app now shows error dialogs with specific error messages
   - Read the error message carefully

4. **Verify Firebase project:**
   - Make sure you're using the correct Firebase project
   - Check `google-services.json` matches your project

## Quick Fix Checklist

- [ ] Firebase Storage rules allow writes
- [ ] Internet connection is working
- [ ] `google-services.json` is in `app/` folder
- [ ] `INTERNET` permission in AndroidManifest.xml
- [ ] Firebase Storage is enabled in Firebase Console
- [ ] Check Logcat for specific error messages
- [ ] Try on a different network

## Still Not Working?

1. **Check Logcat output** - Copy the full error message
2. **Check Firebase Console** - Storage → Files (see if uploads are appearing)
3. **Test manually** - Try uploading a file manually in Firebase Console
4. **Check Firebase project settings** - Make sure Storage is enabled




