# Cloud Functions Deployment Guide

## Quick Answer: Deploy Once, Use Forever

**Cloud Functions are independent of your app builds!**
- Deploy functions **once** when you first set up Firebase
- Functions keep running even when you rebuild/reinstall your app
- No need to redeploy functions every time you build the app

## One-Time Setup

### 1. Initial Deployment (Do This Once)
```bash
cd MCHLQR/firebase-functions
npm install
firebase login
firebase deploy --only functions
```

That's it! The function is now running on Firebase servers.

### 2. Building Your App (Do This Anytime)
```bash
# Just build your app normally
# Functions are already running, no need to redeploy them
./gradlew assembleRelease
```

## When Do You Need to Redeploy Functions?

**Only redeploy functions if:**
- ✅ You change the function code (deleteOldFiles.js)
- ✅ You want to change the schedule (e.g., every 30 minutes instead of 1 hour)
- ✅ You want to change the expiration time (e.g., 48 hours instead of 24)
- ✅ You're setting up a new Firebase project

**You DON'T need to redeploy if:**
- ❌ You rebuild your app
- ❌ You update app code
- ❌ You change app UI/features
- ❌ You reinstall the app on devices
- ❌ You create new app builds/APKs

## Managing Multiple App Versions

If you have multiple photobooth apps (MCHLQR, Drop Shot, etc.):

### Option A: Shared Firebase Project (Recommended)
- Use **one Firebase project** for all apps
- Deploy functions **once** for the entire project
- All apps share the same Storage bucket and cleanup function
- Functions clean up files from all apps automatically

**Setup:**
1. Use the same `google-services.json` in all apps (or different projects)
2. All apps upload to `photobooth/` folder
3. One function cleans up all files

### Option B: Separate Firebase Projects
- Each app has its own Firebase project
- Deploy functions **once per project**
- Each project has its own cleanup function

**Setup:**
1. Each app has its own `google-services.json`
2. Deploy functions to each Firebase project once
3. Each project manages its own files

## Checking Function Status

### Verify Functions Are Running
1. Go to [Firebase Console](https://console.firebase.google.com/)
2. Select your project
3. Click **"Functions"** in left sidebar
4. You should see `deleteOldFiles` function
5. Check **"Logs"** tab to see execution history

### Test Function
1. Upload a test file to Storage → `photobooth/` folder
2. Wait 24+ hours
3. Check if file is deleted
4. Check Functions → Logs to see deletion activity

## Troubleshooting

### Function Not Running
- Check Firebase Console → Functions → Logs for errors
- Verify function is deployed: `firebase functions:list`
- Check billing is enabled (required for Functions)

### Function Deleted Accidentally
- Just redeploy: `firebase deploy --only functions`
- Function will start working again immediately

### Want to Update Function
1. Edit `firebase-functions/deleteOldFiles.js`
2. Redeploy: `firebase deploy --only functions`
3. New version replaces old one automatically

## Summary

**TL;DR:**
- ✅ Deploy functions **once** when setting up Firebase
- ✅ Functions run independently of your app
- ✅ Rebuild your app as many times as you want
- ✅ Functions keep working automatically
- ✅ Only redeploy if you change function code

**Think of it like this:**
- Functions = Server-side automation (runs on Firebase)
- Your App = Client-side code (runs on devices)
- They work together but are deployed separately!

