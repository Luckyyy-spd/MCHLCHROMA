# Firebase CLI Troubleshooting

## Error: "Failed to list Firebase projects"

This usually means Firebase CLI isn't properly authenticated. Here's how to fix it:

## Solution 1: Re-authenticate (Recommended)

### Clear existing authentication:
```bash
firebase logout
```

### Login again:
```bash
firebase login
```
- This will open your browser
- Sign in with the Google account that has access to your Firebase project
- Grant permissions when prompted

### Try again:
```bash
firebase init functions
```

## Solution 2: Check Your Google Account

Make sure you're logged into the correct Google account:
1. Go to [Firebase Console](https://console.firebase.google.com/)
2. Verify you can see your project
3. Make sure you're using the same Google account in the browser that you use for `firebase login`

## Solution 3: Use Service Account (Advanced)

If you keep having issues, you can use a service account:

1. Go to Firebase Console → Project Settings → Service Accounts
2. Click "Generate new private key"
3. Save the JSON file securely
4. Set environment variable:
   ```bash
   # Windows PowerShell
   $env:GOOGLE_APPLICATION_CREDENTIALS="C:\path\to\service-account-key.json"
   
   # Windows CMD
   set GOOGLE_APPLICATION_CREDENTIALS=C:\path\to\service-account-key.json
   
   # Mac/Linux
   export GOOGLE_APPLICATION_CREDENTIALS="/path/to/service-account-key.json"
   ```

## Solution 4: Check firebase-debug.log

The error message mentions `firebase-debug.log`. Check this file for more details:

```bash
# Windows
type firebase-debug.log

# Mac/Linux
cat firebase-debug.log
```

Look for specific error messages that might indicate:
- Network issues
- Permission problems
- Invalid credentials

## Solution 5: Skip Project Selection

If you know your project ID, you can skip the project selection:

```bash
firebase use --add
# Enter your project ID when prompted
# Or use:
firebase use your-project-id
```

Then try:
```bash
firebase init functions
```

## Quick Fix Checklist

- [ ] Run `firebase logout`
- [ ] Run `firebase login` (use browser to authenticate)
- [ ] Verify you can see your project at https://console.firebase.google.com/
- [ ] Try `firebase projects:list` to see if authentication works
- [ ] If still failing, check `firebase-debug.log` for details

## Alternative: Manual Function Setup

If Firebase CLI continues to have issues, you can set up the function manually through Firebase Console:

1. Go to Firebase Console → Functions
2. Click "Get started" or "Add function"
3. Use the code from `firebase-functions/deleteOldFiles.js`
4. Set up a scheduled trigger manually

