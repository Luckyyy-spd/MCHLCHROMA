# Deploy Firebase Storage Rules

## Quick Deploy

Run this command from the `MCHLQR` directory:

```bash
firebase deploy --only storage
```

## Manual Update in Firebase Console

If you prefer to update manually:

1. Go to [Firebase Console](https://console.firebase.google.com/)
2. Select your project: `the-receipt-photobooth`
3. Go to **Storage** → **Rules**
4. Copy and paste this:

```javascript
rules_version = '2';

service firebase.storage {
  match /b/{bucket}/o {
    // Allow public read access to photobooth images
    // Allow unauthenticated writes to photobooth folder (for photobooth app)
    match /photobooth/{allPaths=**} {
      allow read: if true;
      allow write: if true;
    }
    
    // Deny all other access
    match /{allPaths=**} {
      allow read, write: if false;
    }
  }
}
```

5. Click **Publish**

## What These Rules Do

- ✅ **Allow reads** from `photobooth/` folder (anyone can download images)
- ✅ **Allow writes** to `photobooth/` folder (app can upload images)
- ❌ **Deny all other access** (secure by default)

## For Production (More Secure)

If you want to add file size limits and content type checks:

```javascript
rules_version = '2';

service firebase.storage {
  match /b/{bucket}/o {
    match /photobooth/{allPaths=**} {
      allow read: if true;
      allow write: if request.resource.size < 5 * 1024 * 1024  // Max 5MB
                   && request.resource.contentType.matches('image/.*');
    }
    
    match /{allPaths=**} {
      allow read, write: if false;
    }
  }
}
```




