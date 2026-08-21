# Custom Domain Setup Guide

## Important: Firebase Storage doesn't support custom domains directly

Firebase Storage URLs are fixed and cannot be changed. However, you can:
1. **Change the domain in your app code** (easiest)
2. **Set up a proxy service** to mask Firebase URLs

## Step 1: Change Domain in Code

To change your custom domain, edit `FirebaseStorageHelper.kt` line 22:

```kotlin
private val customDomain: String? = "https://media.thereceiptphotobooth.com"
```

**To use Firebase URLs directly (no custom domain):**
```kotlin
private val customDomain: String? = null
```

**To use a different domain:**
```kotlin
private val customDomain: String? = "https://your-custom-domain.com"
```

## Step 2: Set Up Your Custom Domain Proxy

Since Firebase Storage doesn't support custom domains natively, you need a proxy service:

### Option 1: Cloudflare Workers (Recommended - Free & Easy)

1. **Create a Cloudflare Worker:**
   - Go to [Cloudflare Dashboard](https://dash.cloudflare.com/) → Workers & Pages
   - Click **Create a Worker**
   - Paste this code:
   
   ```javascript
   addEventListener('fetch', event => {
     event.respondWith(handleRequest(event.request))
   })

   async function handleRequest(request) {
     const url = new URL(request.url)
     const path = url.pathname.substring(1) // Remove leading slash
     
     if (!path) {
       return new Response('Path required', { status: 400 })
     }
     
     // URL encode each path segment (Firebase Storage requires this)
     const encodedPath = path
       .split('/')
       .map(segment => encodeURIComponent(segment))
       .join('%2F')
     
     // Build the Firebase Storage URL
     const firebaseUrl = `https://firebasestorage.googleapis.com/v0/b/the-receipt-photobooth.firebasestorage.app/o/${encodedPath}?alt=media`
     
     // Fetch from Firebase Storage
     const response = await fetch(firebaseUrl, {
       headers: {
         'User-Agent': request.headers.get('user-agent') || 'Cloudflare-Proxy',
       },
     })
     
     if (!response.ok) {
       return new Response('File not found', { status: response.status })
     }
     
     // Return response with proper headers
     return new Response(response.body, {
       status: response.status,
       headers: {
         'Content-Type': response.headers.get('content-type') || 'application/octet-stream',
         'Cache-Control': 'public, max-age=31536000, immutable',
       },
     })
   }
   ```

2. **Deploy the Worker:**
   - Click **Save and deploy**
   - The worker will be available at `your-worker-name.workers.dev`

3. **Add your custom domain:**
   - In Worker settings → Triggers → Custom Domains
   - Add `photobooth.lancesamaniego.xyz`
   - Update your DNS:
     - Add a CNAME record: `photobooth` → `your-worker-name.workers.dev`
     - Or use Cloudflare's nameservers

4. **Done!** Your domain will now proxy Firebase Storage files.

### Option 2: Use Firebase URLs Directly (Simplest)

If you don't need a custom domain, simply set `customDomain` to `null` in `FirebaseStorageHelper.kt`:

```kotlin
private val customDomain: String? = null
```

The app will use Firebase Storage URLs directly (e.g., `https://firebasestorage.googleapis.com/...`).

### Option 3: Other Proxy Services

You can use any proxy service that supports URL rewriting:
- **Nginx** (if you have a VPS)
- **Apache** (with mod_rewrite)
- **Any CDN** with URL rewriting capabilities

The key is to:
1. Accept requests at your custom domain
2. URL-encode the path segments
3. Proxy to: `https://firebasestorage.googleapis.com/v0/b/the-receipt-photobooth.firebasestorage.app/o/{encoded-path}?alt=media`

### Option 4: Nginx Reverse Proxy Example

If you have a VPS/server:

```nginx
server {
    listen 80;
    server_name photobooth.lancesamaniego.xyz;

    location / {
        proxy_pass https://firebasestorage.googleapis.com/v0/b/YOUR-BUCKET/o/;
        proxy_set_header Host firebasestorage.googleapis.com;
    }
}
```

## Step 3: Test

After setting up:
1. Upload a photo in the app
2. Check the QR code URL
3. Verify it uses your custom domain instead of `firebasestorage.googleapis.com`

## Configuration

The domain is already configured in `FirebaseStorageHelper.kt`:

```kotlin
private val customDomain: String? = "https://media.thereceiptphotobooth.com"
```

**Important Notes:**
- The custom domain must serve files from the same Firebase Storage bucket
- Make sure CORS is properly configured if needed
- The file paths will be preserved (e.g., `photobooth/photo_123.jpg`)
- If `customDomain` is `null`, Firebase Storage URLs will be used directly

## Testing

After setting up, test by:
1. Uploading a photo
2. Checking the QR code URL
3. Verifying the URL uses your custom domain instead of `firebasestorage.googleapis.com`


