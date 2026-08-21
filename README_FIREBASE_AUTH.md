# Firebase Authentication Setup

## Quick Setup Using Service Account

### Option 1: Use the Batch Script (Easiest)

1. **Get your service account key:**
   - Go to [Firebase Console](https://console.firebase.google.com/)
   - Select your project
   - Go to Project Settings → Service Accounts
   - Click "Generate new private key"
   - Save the JSON file (e.g., to `MCHLQR/` folder)

2. **Update the script:**
   - Open `setup-firebase-auth.bat`
   - Find this line:
     ```bat
     set GOOGLE_APPLICATION_CREDENTIALS=C:\Users\Lance\OneDrive\Documents\GitHub\havenly\havenlywebapp-firebase-adminsdk-fbsvc-5db2fa2fa3.json
     ```
   - Replace with your actual service account JSON file path

3. **Run the script:**
   ```bash
   setup-firebase-auth.bat
   ```

### Option 2: Use PowerShell Script

1. **Get your service account key** (same as above)

2. **Update the script:**
   - Open `setup-firebase-auth.ps1`
   - Update the `$serviceAccountPath` variable with your file path

3. **Run the script:**
   ```powershell
   .\setup-firebase-auth.ps1
   ```

### Option 3: Manual Setup

Run these commands in your terminal:

```bash
# Clear existing auth
firebase logout
set FIREBASE_TOKEN=
set GOOGLE_APPLICATION_CREDENTIALS=

# Set your service account path
set GOOGLE_APPLICATION_CREDENTIALS=C:\path\to\your-service-account-key.json

# Verify it works
firebase projects:list
```

## After Authentication is Set Up

Once authentication works, you can:

```bash
cd firebase-functions
npm install
firebase init functions
firebase deploy --only functions
```

## Getting Service Account Key

1. Go to [Firebase Console](https://console.firebase.google.com/)
2. Select your project
3. Click the gear icon → Project Settings
4. Go to "Service Accounts" tab
5. Click "Generate new private key"
6. Save the JSON file securely
7. **Never commit this file to Git!** (it's already in .gitignore)

## Security Notes

⚠️ **Important:**
- Service account keys have full access to your Firebase project
- Keep the JSON file secure and private
- Don't share it or commit it to version control
- If compromised, delete it and generate a new one

## Troubleshooting

### "File not found" error
- Check the file path is correct
- Use absolute path (full path from C:\)
- Make sure the file exists

### "Authentication failed" error
- Verify the service account key is valid
- Check you're using the correct Firebase project
- Make sure the service account has proper permissions

### Still having issues?
- Try `firebase logout` then `firebase login` (browser-based auth)
- Check `firebase-debug.log` for detailed errors
- See `FIREBASE_TROUBLESHOOTING.md` for more help

