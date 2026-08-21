# Firebase Extension Setup - Auto Delete Files

## Overview
Firebase Extensions provide pre-built solutions for common tasks. We'll use an extension to automatically delete files older than 24 hours.

## ⚠️ Important Finding

After checking the [Firebase Extensions Hub](https://extensions.dev/extensions), **there is currently no extension that automatically deletes files from Firebase Storage based on age/time**.

The available Storage-related extensions are:
- **"Resize Images"** - Resizes uploaded images
- **"Delete User Data"** - Deletes data when user account is deleted (not time-based)
- **"Export User Data"** - Exports data to Cloud Storage
- **"Back up Firestore to Storage"** - Backs up Firestore to Storage

**None of these handle time-based auto-deletion.**

## Recommended Solution: Use Cloud Functions

Since no extension exists for this use case, **use the included Cloud Function** which is specifically designed for this:

### Quick Setup:
1. Go to `firebase-functions/` folder in this project
2. Follow instructions in `firebase-functions/README.md`
3. Deploy: `firebase deploy --only functions`
4. Files will auto-delete after 24 hours!

### Why Cloud Functions?
- ✅ Specifically designed for time-based deletion
- ✅ FREE (within Firebase free tier)
- ✅ Runs automatically every hour
- ✅ Easy to customize (change time, frequency, etc.)
- ✅ Full control over deletion logic

## Alternative: Manual Setup (If Extension Appears Later)

If a time-based deletion extension is added in the future, here's how you'd set it up:

### 1. Access Firebase Extensions
1. Go to [Firebase Console](https://console.firebase.google.com/)
2. Select your project
3. Click **"Extensions"** in the left sidebar
4. Click **"Browse all extensions"** or the **"+"** button

### 2. Search for Extension
Search for:
- "Delete files older than"
- "Storage cleanup"
- "Auto delete files"
- "Time-based deletion"

### 3. Install the Extension
1. Click on the extension you found
2. Click **"Install"** or **"Add extension"**
3. Follow the installation wizard

### 4. Configure the Extension
When configuring, set these values:

**Path to monitor:**
```
photobooth/
```

**Delete files older than:**
```
1 day
```
or
```
24 hours
```

**Other settings:**
- Keep default values for other settings
- Review the billing information (usually free or very cheap)

### 5. Complete Installation
1. Review the configuration
2. Click **"Install extension"** or **"Finish"**
3. Wait for installation to complete (usually 1-2 minutes)

### 6. Verify It's Working
1. Upload a test file to Firebase Storage → `photobooth/` folder
2. Wait 24+ hours
3. Check if the file is automatically deleted
4. Check Extension logs in Firebase Console

## Alternative Extensions to Try

If you can't find a storage cleanup extension, try these alternatives:

### Option A: Use Cloud Functions Extension
- Search for "Cloud Functions"
- Install a scheduled function extension
- Configure it to run cleanup tasks

### Option B: Use the Included Cloud Function
- See `firebase-functions/` folder
- Follow `firebase-functions/README.md`
- Deploy manually

## Monitoring

### Check Extension Status
1. Go to Firebase Console → Extensions
2. Click on your installed extension
3. View logs and execution history
4. Check for any errors

### Check Storage
1. Go to Firebase Console → Storage
2. Navigate to `photobooth/` folder
3. Verify old files are being deleted

## Troubleshooting

### Extension Not Found
- Extensions availability varies by region
- Some extensions may be in beta
- Try searching different keywords
- Check Firebase documentation for available extensions

### Extension Not Deleting Files
- Check extension logs for errors
- Verify path configuration matches your folder (`photobooth/`)
- Ensure extension has proper Storage permissions
- Check if extension is enabled and running

### Extension Costs
- Most extensions are free or very cheap
- Check extension details before installing
- Monitor usage in Firebase Console

## Benefits of Using Extensions

✅ **No code required** - Just install and configure  
✅ **Pre-built and tested** - Reliable solutions  
✅ **Easy to manage** - All in Firebase Console  
✅ **Automatic updates** - Extensions can be updated easily  
✅ **Monitoring built-in** - Logs and metrics included  

## Next Steps

1. Install the extension following steps above
2. Test with a few uploads
3. Monitor for 24+ hours to verify deletion
4. Adjust settings if needed

