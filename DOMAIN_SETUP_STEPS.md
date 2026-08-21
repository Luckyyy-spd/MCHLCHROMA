# Step-by-Step: Setting Up media.thereceiptphotobooth.com

## Overview
Your app is already configured to use `media.thereceiptphotobooth.com`. Now you need to set up the domain to proxy requests to Firebase Storage.

## Quick Setup with Cloudflare Workers (Recommended)

### Step 1: Create Cloudflare Worker

1. Go to [Cloudflare Dashboard](https://dash.cloudflare.com/)
2. Sign in or create an account (free)
3. Click **Workers & Pages** in the left menu
4. Click **Create a Worker**
5. Name it (e.g., `photobooth-proxy`)
6. Replace the default code with this:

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

7. Click **Save and deploy**

### Step 2: Add Your Domain to Cloudflare

1. In Cloudflare Dashboard, go to your domain `lancesamaniego.xyz`
2. If your domain is not in Cloudflare yet:
   - Click **Add a site**
   - Enter `lancesamaniego.xyz`
   - Choose the **Free** plan
   - Follow DNS setup instructions (update nameservers at your domain registrar)

### Step 3: Connect Custom Domain to Worker

1. Go back to **Workers & Pages**
2. Click on your worker (`photobooth-proxy`)
3. Go to **Settings** tab
4. Scroll to **Triggers** section
5. Under **Custom Domains**, click **Add Custom Domain**
6. Enter: `media.thereceiptphotobooth.com`
7. Click **Add Custom Domain**

Cloudflare will automatically:
- Create DNS records
- Provision SSL certificate (takes 5-10 minutes)
- Route traffic to your worker

### Step 4: Verify DNS (if needed)

If Cloudflare didn't auto-create the DNS record:

1. Go to **DNS** → **Records** in Cloudflare
2. Check if `media` CNAME record exists
3. If not, click **Add record**:
   - Type: `CNAME`
   - Name: `media`
   - Target: `your-worker-name.workers.dev` (or leave blank if using custom domain)
   - Proxy status: Proxied (orange cloud)
   - Click **Save**

### Step 5: Test

1. Wait 5-10 minutes for SSL certificate
2. Test in browser: `https://media.thereceiptphotobooth.com/photobooth/images/test.jpg`
3. Should load the image from Firebase Storage

## Alternative: If You Don't Want to Use Cloudflare

### Option A: Use Firebase URLs Directly

Edit `FirebaseStorageHelper.kt` line 22:

```kotlin
private val customDomain: String? = null
```

This will use Firebase Storage URLs directly (no custom domain needed).

### Option B: Use Another Proxy Service

- **Nginx** (if you have a VPS)
- **Apache** (with mod_rewrite)
- Any other proxy/CDN service

## Troubleshooting

### Domain not working?
1. Check DNS propagation: [dnschecker.org](https://dnschecker.org)
2. Verify SSL certificate is active (should show green lock in browser)
3. Check Cloudflare Worker logs for errors

### App still using Firebase URLs?
1. Make sure `customDomain` in code is set to `"https://photobooth.lancesamaniego.xyz"`
2. Rebuild and reinstall the app
3. Check Logcat for URL transformation logs

### 404 errors?
1. Verify the file path in Firebase Storage
2. Check that the path encoding is correct
3. Test the Firebase URL directly first

## Summary

✅ **App code**: Already configured (line 22 in `FirebaseStorageHelper.kt`)  
✅ **Domain setup**: Use Cloudflare Workers (free, easy)  
✅ **DNS**: Cloudflare handles automatically  
✅ **SSL**: Cloudflare provisions automatically  

Once Cloudflare is set up, your app will automatically use `media.thereceiptphotobooth.com` for all image URLs!

