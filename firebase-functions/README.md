# Firebase Cloud Functions - Auto Delete Old Files

**Note:** If you prefer, you can use Firebase Extensions instead (easier, no code). See `FIREBASE_EXTENSION_SETUP.md` for instructions.

This Cloud Function automatically deletes photos from Firebase Storage that are older than 24 hours.

**Use this if:**
- No suitable Firebase Extension is available
- You want more control over the deletion logic
- You prefer managing code yourself

## ⚠️ Important: Functions vs App Builds

**Cloud Functions are independent of your app builds!**
- Deploy functions **once** when you first set up Firebase
- Functions keep running even when you rebuild/reinstall your app
- **You don't need to redeploy functions every time you build the app**
- Functions run on Firebase servers, not in your app

See `FUNCTIONS_DEPLOYMENT_GUIDE.md` for detailed information about managing functions with app rebuilds.

## Setup Instructions

### 1. Install Firebase CLI
```bash
npm install -g firebase-tools
```

### 2. Login to Firebase
```bash
firebase login
```

### 3. Initialize Functions (if not already done)
```bash
cd firebase-functions
firebase init functions
```
- Select JavaScript
- Install dependencies: Yes

### 4. Deploy the Function
```bash
firebase deploy --only functions
```

### 5. Verify
- Go to Firebase Console → Functions
- You should see `deleteOldFiles` function
- It will run every hour automatically

## How It Works

1. Function runs every hour (configurable)
2. Scans all files in `photobooth/` folder
3. Checks file creation time
4. Deletes files older than 24 hours
5. Logs deletion activity

## Cost

- **Free tier**: 2 million invocations/month
- **After free tier**: $0.40 per million invocations
- Running every hour = ~730 invocations/month = **FREE!**

## Customization

### Change schedule frequency:
Edit `firebase-functions/deleteOldFiles.js`:
```javascript
.schedule('every 1 hours')  // Change to 'every 30 minutes' or 'every 6 hours'
```

### Change expiration time:
Edit the `twentyFourHours` variable:
```javascript
const twentyFourHours = 24 * 60 * 60 * 1000; // Change 24 to your desired hours
```

## Monitoring

- Check Firebase Console → Functions → Logs
- See deletion activity in real-time
- Monitor function execution time and errors

