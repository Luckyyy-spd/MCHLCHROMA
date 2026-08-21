# Quick Start - Firebase Functions Setup

## You're Almost Done! 🎉

You have your service account file ready. Here's what to do next:

## Step 1: Run the Setup Script

### Option A: Windows Batch (Easiest)
```bash
setup-firebase-auth.bat
```

### Option B: PowerShell
```powershell
.\setup-firebase-auth.ps1
```

This will:
- ✅ Clear old authentication
- ✅ Set up your service account
- ✅ Verify it works

## Step 2: Initialize Firebase Functions

After the script succeeds, run:

```bash
cd firebase-functions
npm install
firebase init functions
```

When prompted:
- **Select existing project**: Choose "the-receipt-photobooth"
- **Language**: JavaScript
- **Install dependencies**: Yes

## Step 3: Deploy the Function

```bash
firebase deploy --only functions
```

This will deploy the `deleteOldFiles` function that automatically deletes photos older than 24 hours.

## Step 4: Verify It's Working

1. Go to [Firebase Console](https://console.firebase.google.com/)
2. Select "the-receipt-photobooth" project
3. Click **"Functions"** in left sidebar
4. You should see `deleteOldFiles` function
5. Check **"Logs"** tab - it will run every hour automatically

## That's It! 🎊

- ✅ Functions are deployed once
- ✅ They run automatically every hour
- ✅ Delete files older than 24 hours
- ✅ You can rebuild your app anytime - functions keep working!

## Next Time You Rebuild Your App

**You don't need to redeploy functions!**
- Just build your app normally
- Functions are already running on Firebase servers
- They work independently of your app builds

## Troubleshooting

If `setup-firebase-auth.bat` shows errors:
- Make sure the JSON file is in the `MCHLQR/` folder
- Check the file name matches exactly
- Try running as Administrator

If `firebase init functions` fails:
- Make sure you ran the setup script first
- Check `firebase projects:list` works
- Verify you can see your project in Firebase Console




