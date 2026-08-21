# Firebase Storage Setup Instructions

## Overview
This app uses Firebase Storage for uploading photos and generating QR codes for download links. Firebase offers a generous free tier perfect for photobooth apps!

## Setup Steps

### 1. Create a Firebase Project
1. Go to https://console.firebase.google.com/
2. Click "Add project" or select an existing project
3. Follow the setup wizard:
   - Enter project name (e.g., "Photobooth App")
   - Enable/disable Google Analytics (optional)
   - Click "Create project"

### 2. Add Android App to Firebase
1. In Firebase Console, click the Android icon (or "Add app")
2. Enter your package name: `com.photobooth.app`
3. Enter app nickname (optional): "Photobooth"
4. Click "Register app"

### 3. Download google-services.json
1. Download the `google-services.json` file
2. Place it in: `MCHLQR/app/` directory (same level as `build.gradle.kts`)
3. **Important**: Make sure the file is named exactly `google-services.json`

### 4. Enable Firebase Storage
1. In Firebase Console, go to "Storage" in the left menu
2. Click "Get started"
3. Choose "Start in test mode" (for development) or "Start in production mode" (for production)
4. Select a Cloud Storage location (choose closest to your users)
5. Click "Done"

### 5. Configure Storage Rules (Important!)
1. Go to Storage → Rules
2. For **development/testing**, use:
```javascript
rules_version = '2';
service firebase.storage {
  match /b/{bucket}/o {
    match /photobooth/{allPaths=**} {
      allow read: if true;
      allow write: if request.auth == null; // Allow unauthenticated uploads for testing
    }
  }
}
```

3. For **production**, use more secure rules:
```javascript
rules_version = '2';
service firebase.storage {
  match /b/{bucket}/o {
    match /photobooth/{allPaths=**} {
      allow read: if true; // Public read access
      allow write: if false; // Only allow writes from your app (server-side)
    }
  }
}
```

### 6. Set Up Automatic Deletion (Required!)

Firebase Storage doesn't have built-in expiration. After checking the [Firebase Extensions Hub](https://extensions.dev/extensions), **there is currently no extension available for time-based file deletion**.

**✅ Use the Included Cloud Function (Recommended)**
1. See `firebase-functions/` folder in this project
2. Follow instructions in `firebase-functions/README.md`
3. Deploy: `firebase deploy --only functions`
4. Files will auto-delete after 24 hours automatically!

**The Cloud Function:**
- Runs every hour automatically
- Deletes files older than 24 hours
- **FREE** (within Firebase free tier: 2M invocations/month)
- Easy to customize (change time, frequency, etc.)
- No code changes needed in your app

**Alternative: Manual Cleanup**
- Periodically clean up old files from Firebase Console
- Or use a scheduled script

### 7. Test the Integration
1. Build and run the app
2. Take a photo
3. Check Firebase Console → Storage to see if the image uploaded
4. Print the photo
5. QR code dialog should appear after print
6. Scan QR code to test download

## Firebase Free Tier Limits
- **Storage**: 5GB free
- **Downloads**: 1GB/day free
- **Uploads**: 20,000/day free
- **Operations**: 50,000/day free

For a photobooth app:
- Each photo ~2-5MB
- 5GB = ~1,000-2,500 photos
- 1GB/day = ~200-500 downloads/day

**This should be plenty for most small to medium photobooth operations!**

## Pricing After Free Tier
- Storage: $0.026/GB/month
- Downloads: $0.12/GB
- Very affordable even if you exceed free tier!

## Troubleshooting

### Upload Fails
- Check internet connection
- Verify `google-services.json` is in correct location
- Check Firebase Console → Storage → Rules (make sure writes are allowed)
- Check Logcat for error messages (filter by "FirebaseStorageHelper")

### QR Code Not Showing
- Ensure upload completed (check Firebase Console → Storage)
- Wait a few seconds after taking photo before printing
- Check that ZXing library is properly included

### google-services.json Not Found
- Make sure file is in `MCHLQR/app/google-services.json`
- File name must be exactly `google-services.json`
- Sync project after adding the file

### Permission Denied Errors
- Check Storage Rules in Firebase Console
- Make sure write permissions are enabled for your path (`photobooth/*`)

## Security Best Practices
1. **Never commit `google-services.json` with sensitive data** (though it's generally safe)
2. **Use production Storage Rules** in production
3. **Consider using Firebase App Check** to prevent abuse
4. **Monitor usage** in Firebase Console to avoid unexpected charges

## Next Steps
1. Complete the setup steps above
2. Test with a few photos
3. Monitor Firebase Console for usage
4. Set up Cloud Functions for automatic cleanup (optional)

